# AGENTS.md

AI エージェント向けの説明です。人向けの説明は `README.md` にあります。

## このアプリについて

Android 向けの「生活を共にするマスコット」アプリです。ほかのアプリの上（`TYPE_APPLICATION_OVERLAY`）にミニキャラを出し、音楽に合わせて口パク・揺れ・音符を出すほか、通知・時間・電池・休憩のことを吹き出しで知らせます。
デスクトップ版（Electron、`s-lifecore/desktop-mascot`）の `renderer.js` の立ち絵の部分を Kotlin に移したもので、動きの数値はデスクトップ版にそろえています。

- 言語は Kotlin、画面は View（Compose は使っていない）。依存は `androidx.core`・`appcompat` と、いっしょに撮る（カメラ）のための CameraX（`camera-core`・`camera-camera2`・`camera-lifecycle`・`camera-view`）だけ
- minSdk 26 / targetSdk 35

## ファイル構成

| ファイル | 役割 |
| --- | --- |
| `MainActivity.kt` | 設定画面（コードで組み立てている。レイアウト XML はない） |
| `Ui.kt` | 設定画面の見た目の部品（色・まるいボタン・カード・チップ） |
| `MascotService.kt` | 常駐サービス。オーバーレイのウィンドウ、通知、一緒に聴くモード、自分の曲の再生 |
| `MascotView.kt` | キャラの描画と動き（まばたき・口パク・表情・揺れ・音符・吹き出し・タッチ） |
| `Audio.kt` | `MusicState`（サービス → View の受け渡し）、`AudioMeter`（拍・歌声の検出）、`Analyzer`（Visualizer） |
| `Characters.kt` | キャラ一覧の読み込み・並び順・小さな画像と「今日の子」の選び方 |
| `CharacterImagePicker.kt` | キャラを画像の一覧から選ぶダイアログ |
| `CustomCharacters.kt` | 自分で追加したキャラ（マイキャラ）。1 枚の画像・表情の差分の画像・動く画像（GIF・WebP）の取り込み（背景を透明にする・まわりを切る・縮める）と、`filesDir/custom/` への保存 |
| `CameraActivity.kt` | キャラといっしょに写真を撮る画面（CameraX）。写る範囲は 3:4、見えているとおりにキャラを重ねて「フォト」の「スマホマスコット」に保存。開いているあいだ、常駐のキャラは `ACTION_TEMP_HIDE` で引っこめる |
| `FaceMarkDialog.kt` | 自分のキャラの目と口の位置を、画像をタップして教えてもらうダイアログ |
| `Prefs.kt` | 設定の保存 |
| `Gestures.kt` | ダブルタップ・長押しの種類と、割り当てられる動きの一覧（`GestureAction`） |
| `Life.kt` | 暮らしの動き（時間に合わせたあいさつ・眠い／寝る、電池、休憩、通知を知らせる）と吹き出しの順番待ち |
| `MediaListener.kt` | 通知へのアクセス。MediaSessionManager に必要なのと、通知を知らせるモードで届いた通知を `Life` に渡す |
| `ApkUpdater.kt` | アプリの中で新しい版をダウンロードして、インストールの画面を出す。APK は `filesDir/updates` に 1 つだけ置き、新しい版で開いたら消す（消したことは画面で知らせる） |
| `Housekeeping.kt` | おそうじ。キャッシュ・知らないファイル・使い終わった APK・外した曲の読み取りの許可を片づける（アプリを開いたとき・0・4・8・12・16・20 時ごろの見回り） |
| `UpdatedReceiver.kt` | アップデートのあと、前にキャラを出していたら同じ様子で出しなおす（`MY_PACKAGE_REPLACED`） |
| `RestoreJobService.kt` | 「最近使ったアプリ」から消されたあと、キャラを出しなおす（`MascotService.onTaskRemoved` から予約） |
| `UpdateJobService.kt` | アプリを閉じていても、毎日 0・4・8・12・16・20 時ごろに新しい版を確かめて通知する（時刻は AlarmManager、確認は JobScheduler）。夜中（0〜8 時）に見つかった分は 8 時に知らせる。キャラが出ているあいだは、これとは別に毎時 00 分にも確かめる（`MascotService.maybeCheckUpdate`） |
| `UpdateAlarmReceiver.kt` | 確認の時刻になったとき・再起動のあとに呼ばれ、確認の予約と次の目覚ましを入れる |
| `MascotTileService.kt` | クイック設定のタイル |
| `UpdateChecker.kt` | GitHub Releases の新しい版の確認と、更新をすすめる通知・モーダル（キャラの右上の「！」は `MascotView.drawBadge`） |
| `assets/characters/` | キャラ画像と `characters.json`（デスクトップ版からコピー） |
| `res/raw/test_humming.wav` | テスト用ハミング（自作の合成音） |

## 設計上の約束

- **キャラの選び方（`dailyPick`）はデスクトップ版と同じ計算にしておく。** `characters.json` の順番を変えると、PC と違う子になります。日替わりは組み込みのキャラ（`Characters.builtIns`）だけから選ぶ（自分で追加したキャラは入れない。デスクトップ版も同じ）
- 自分で追加したキャラは、画像を `filesDir/custom/<key>.png`（高さ 560px まで）、設定を `filesDir/custom/characters.json`（組み込みと同じ形）に置く。グループは「マイキャラ」。選ぶと固定にする
- マイキャラの種類（`kind`）：`image`（1 枚の画像。まぶたと口を描き足す）・`diff`（表情の差分の画像。`file`＝ふつう、`fileClosed`＝目を閉じた、`fileMouth`＝口を開けた。3 枚とも同じ範囲で切り出して同じ大きさにする。口が開いているときは `fileMouth`、目を閉じているときは `fileClosed` に切り替える）・`anim`（動く画像。GIF・WebP をそのまま保存し、`AnimatedImageDrawable` で動かす。Android 9 以降、8MB まで、背景は抜かない）。Live2D と 3D（VRM など）は、ボタンだけ出して「準備中」
- `characters.json` と画像はデスクトップ版と同じものを使います。キャラを足すときは両方にそろえて足してください
- 一覧の名前は「（雰囲気）な女の子（番号）」「（雰囲気）な男の子（番号）」の形（例：元気な女の子3）。雰囲気は おっとりした・元気な・おしとやかな・おしゃれな・クールな・スポーティな・知的な・ねこみみの・まじめな（男の子の制服の子）・音楽好きな（ヘッドホンの子。`assets/characters/music/`）。番号は雰囲気ごとに `characters.json` の順で振る
- グループは「女の子」「男の子」「どうぶつ」。男の子の画像は `assets/characters/boys/`
- `characters.json` の目の設定：`eyes`（左右の目の中心）・`eyeRx`/`eyeRy`（目の大きさ）・`mouth`・`lash`（まぶたの線の色）。必要なら `skin`（まぶたの色。書かなければ両目のあいだの色）、`blink: false`（もとから目を閉じている子）。デスクトップ版は知らない項目を読み飛ばす
- 動きの計算（バネ）は 1 秒 60 回の固定ステップです（`MascotView.physics`）。画面のリフレッシュレートで動きの速さが変わらないようにしています
- Visualizer が使えない端末・権限がないときも、「それらしいリズム」で動くようにしておく（`MusicState.live == false` のとき）
- 常駐（フォアグラウンドサービス）は、設定画面など**アプリが前にいるとき**に始めます。Android 14 以降はマイクの種類を付けるのに必要で、Android 15 以降は裏から始められないためです。タイルからは設定画面を一瞬開いて始めています
- ダブルタップ・長押しの動きは `GestureAction` に足していく。`key` は設定の保存に使うので変えない。音楽の操作は、通知へのアクセスがあれば `MediaController`、なければメディアキー（`AudioManager.dispatchMediaKeyEvent`）で送る
- 「出しておきたいか」（`Prefs.wantShown`）は「キャラを出す」で true、「しまう」で false にする。アプリが入れ替わった・止められたときは変えない（あとで出しなおすため）
- 常駐は `START_STICKY`（止められても Android が再開する）。再開したとき（intent が null）は、`wantShown` なら前と同じ様子で出し、そうでなければすぐ止める。常駐を始める前にキャラのウィンドウを出す（Android 15 以降は、見えているウィンドウがないと裏から常駐を始められないため）
- 動画アプリ（U-NEXT など）は、再生中にほかのアプリの重ね表示を隠すことがあり、ホームボタンで抜けたあとも Android が隠したまま戻さない端末がある。アプリからは隠されたことを知る方法がないので、ホームボタン（`ACTION_CLOSE_SYSTEM_DIALOGS`）・画面の向きの変化・画面がついた／ロックを外したときに、ウィンドウを置きなおしている（`MascotService.scheduleReattach`）
- 「いっしょに過ごす」のモードは「音楽を一緒に聴く」「通知を知らせる」「どちらも」から 1 つ（`Prefs.mode`）。「どちらも」は、ふだんは音楽にノり、通知が来たら曲名の吹き出しのところに通知を出す。通知の吹き出しは、収まらない長さなら 2 周流してから、収まるなら 5 秒で消える（`say(loops = 2)`）。暮らしの動き（時間・電池・休憩）はそれぞれオン／オフ
- 通知を知らせるときは、アプリ名と件名（`EXTRA_TITLE`）だけを出し、本文は使わない。ロック画面で内容を隠す通知（`VISIBILITY_SECRET`）はアプリ名だけ。音の鳴らない通知・おやすみモードで止められている通知・消せない通知は知らせない。ただしメッセージアプリ（`MediaListener.isMessenger`：種類がメッセージ・MessagingStyle・`MESSENGERS` の一覧）は、音の鳴らない通知と着信も知らせ、同じトークの通知でも新しいメッセージ（`Notification.when` が変わった）なら知らせなおす。おやすみモードはメッセージアプリでも守る
- キャラのことばは `MascotView.say()`（あたたかい色の吹き出し）。曲名の吹き出しより前に出る。いくつも重なったら `Life` が順番に出す
- 隠すときはウィンドウを外します（見えないウィンドウが残ると、下のアプリをタップできなくなる）

## 容量をためない

- ファイルを置くのは `filesDir/updates`（アップデート用の APK、1 つだけ）と `filesDir/custom`（自分のキャラ。一覧にない画像はおそうじで消す）だけ。キャッシュ（`cacheDir`）は使わない。新しくファイルを置くときは `Housekeeping.known()` に足す（足さないと、おそうじで消える）
- 外した曲の読み取りの許可（`takePersistableUriPermission`）は返す。メモリの中の記録（通知の重複よけ・吹き出しの順番待ちなど）は上限を決める

## 見た目

- 設定画面は、クリーム色の地にやわらかいピンクの「和やか」な雰囲気。色は `res/values/colors.xml`（明るいとき）と `res/values-night/colors.xml`（ダークモード）に同じ名前で置き、コードでは `Ui` から読む。色をコードに直接書かない
- ダークモードはスマホの設定に合わせて自動で切り替わる（`Theme.AppCompat.DayNight`）

## 守ること

- 既存の作品のキャラクターの画像を入れない。組み込みキャラはオリジナルだけ
- 画像に実在のブランドのロゴ（リンゴのマークなど）が入っていたら、消してから入れる（`music_05` のノートパソコンは消してある）
- 権利のある曲をリポジトリに入れない
- 署名の鍵（`.jks`）やパスワードをリポジトリに入れない。鍵は GitHub の Secrets（`KEYSTORE_BASE64`・`KEYSTORE_PASSWORD`・`KEY_ALIAS`・`KEY_PASSWORD`）に置く
- 文言は日本語。ユーザー向けの言葉はやさしく短く
- 版を出すときは `versionCode` を 1 増やし、`versionName` とタグ（`v0.1.1` など）をそろえる
- commit の1行目は、リリースの説明を通してアプリの更新のお知らせに出る。ユーザーに伝わる日本語で書く

## ビルドと確認

```bash
./gradlew assembleDebug
```

テストの仕組みはまだありません。実機かエミュレーターで動きを確認してください。push すると GitHub Actions（`.github/workflows/android.yml`）が APK を作ります。
