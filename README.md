# スマホマスコット（Android版）

スマホの画面にミニキャラが立っていて、毎日をいっしょに過ごしてくれるアプリです。音楽を流すと一緒にノり、通知や時間・電池・休憩のことを吹き出しで知らせてくれます。
[デスクトップマスコット](https://github.com/s-lifecore/desktop-mascot) の Android 版です。キャラは女の子72人・男の子49人・どうぶつ3匹で、動きはデスクトップ版と同じです。

## できること

- **いっしょに過ごすモード**（1つ選びます）
  - 🎧 音楽を一緒に聴く：どのアプリで流した曲にも、拍に合わせて揺れて口ずさみます
  - 📩 通知を知らせる：通知が届くと跳ねて、吹き出しで「アプリ名：件名」を知らせます（本文は出しません）。吹き出しが出ているあいだにタップすると、その通知を開きます
  - 🎧📩 どちらも：ふだんは音楽にノって、通知が来たら曲名のところに「アプリ名：件名」を出します（長いときは2周流して、短いときは5秒で曲名に戻ります）
- **暮らしの動き**（それぞれオン／オフできます）
  - 🕰 時間に合わせて過ごす：朝・昼・夕方のあいさつ。夜は眠そうにして、深夜にしばらくさわらないと寝ます（タップで起きます）
  - 🔋 電池に合わせて様子が変わる：充電を始めると喜び、電池が少ないと疲れた様子で「充電してね」
  - ☕ 休憩をすすめる：画面をつけたまま使い続けると「ちょっと休憩しよう？」（30〜120分から選べます）
- ほかのアプリの上に、キャラだけが表示されます（背景は透明）
- まばたき（ときどき2回続けて）、呼吸、ゆらゆら、ときどき体を傾けるくせ。待機中はにっこり・ウインク・鼻歌・あくび
- **一緒に聴くモード**：Spotify・YouTube・Apple Music など、どのアプリで流した曲にも反応します。低音から拍を見つけて左右に揺れ、歌声に合わせて口ずさみます。頭の上に曲名が出ます
- **歌わせる**：スマホに入っている曲を選ぶと、腕を振って口をはっきり動かして歌います
- 歌っている・聴いているときは、頭の上に音符がふわふわ浮かびます
- タップでぴょんと跳ねる、ドラッグで好きな場所に移動。ダブルタップと長押しには、好きな動き（設定画面を開く・音楽の再生／一時停止・次の曲へ・前の曲へ・流れている音楽のアプリを開く・キャラをランダムで替える・隠す）を割り当てられます（はじめは、ダブルタップで再生／一時停止、長押しで設定画面）
- 🎨 自分のキャラを出せます（画像から。目と口の位置をタップすると、まばたきと口パクもします。2D・3D は準備中）
- キャラは画像の一覧か名前から選べます。ふだんは日替わりの「今日の子」。デスクトップ版と同じ決め方なので、PC と同じ日には同じ子が出てきます
- 通知から「隠す／出す」「しまう」、クイック設定のタイルから「出す／しまう」
- 新しい版が出ると、アプリを閉じていても通知でお知らせします（4時間に1回ほど確かめます）。キャラの右上にも「！」が出ます（タップするとお知らせが開きます）。通知と、アプリを開いたときのお知らせ（「あとで」を押すと1日は出ません）でアップデートをすすめます

## インストール

1. [Releases](https://github.com/s-lifecore/android-mascot/releases) から `AndroidMascot-〇〇.apk` をスマホでダウンロードして開きます
2. 「この提供元のアプリを許可」を聞かれたら、許可してインストールします
3. アプリを開いて、「準備」の項目を上から許可し、「キャラを出す」を押します

更新するときは、アプリのお知らせの「アップデートする」を押すと、ダウンロードしてインストールの画面が出ます（設定はそのまま残ります）。
ダウンロードしたファイルはアプリの中に1つだけ置き、新しい版を入れたあとにアプリを開くと自動で消します（消したときはそう表示します）。「ダウンロード」フォルダにはたまりません。
0.1.12 までにブラウザでダウンロードした `AndroidMascot-〇〇.apk` は、「Files」アプリの「ダウンロード」フォルダから手で消してください。

## 許可してもらうもの

| 項目 | 何に使うか | なくても動く？ |
| --- | --- | --- |
| ほかのアプリの上に表示 | キャラを画面に出す | 必須 |
| マイク | 流れている音の大きさと拍を調べて、口パクと揺れを合わせる。**録音・保存はしません** | 動きます（それらしいリズムで揺れます） |
| 通知へのアクセス | 再生中の曲名と再生状態・届いた通知のアプリ名と件名を知る（本文は使いません） | 動きます（曲名が出ず、通知も知らせられません） |
| 通知 | アップデートのお知らせと、「隠す」「しまう」のボタンを出す | 動きます（お知らせは設定画面を開いたときだけ出ます） |

### 「通知へのアクセス」が許可できないとき

Android 13 以降では、ストア以外から入れたアプリは「制限付き設定」になっていて、そのままでは許可できません。
設定画面の「アプリ情報を開く」→ 右上の︙ →「制限付き設定を許可」を押してから、もう一度「設定を開く」で許可してください。

## しくみ（ほかのアプリの音に反応するまで）

- 音楽が流れているかは、`AudioManager.isMusicActive()` と、再生中のメディア（`MediaSessionManager`）で見ています
- 音の中身は `Visualizer`（端末全体の出力、session 0）で調べ、デスクトップ版と同じ方法で拍と歌声を見つけています
- 端末によっては `Visualizer` が使えない・無音しか返さないことがあります。そのときは、1分に112拍くらいのリズムで揺れて口ずさみます

## 開発

Android Studio で開くか、次のコマンドで APK を作れます（JDK 17 が必要です）。

```bash
./gradlew assembleDebug     # app/build/outputs/apk/debug/ にできる
./gradlew installDebug      # USB でつないだスマホに入れる
```

デバッグ版は `com.slifecore.mascot.debug` という別のアプリとして入るので、配布版と並べて試せます。

### 新しい版を出す

1. `app/build.gradle.kts` の `versionCode` を 1 増やし、`versionName` を上げます（例：`0.1.0` → `0.1.1`）
2. commit して push し、同じ番号のタグを push します
   ```bash
   git tag v0.1.1
   git push origin v0.1.1
   ```
3. GitHub Actions が APK を作り、Releases に公開します（先に「署名の鍵を用意する」が必要です）。前のタグからの commit の1行目が、そのまま「変わったところ」としてアプリのお知らせに出ます

### 署名の鍵を用意する（最初の1回だけ）

配布用の APK は、自分だけが持つ鍵で署名します。鍵はリポジトリには入れず、GitHub の Secrets に置きます。
鍵がないあいだは、push するたびに動作確認用のデバッグ版（`AndroidMascot-〇〇-debug.apk`）が Actions の成果物にできます。

1. 鍵を作ります（PowerShell。JDK か Android Studio に入っている `keytool` を使います）
   ```powershell
   keytool -genkeypair -v -keystore mascot-release.jks -alias mascot -keyalg RSA -keysize 2048 -validity 10000
   ```
   パスワードを2回と、名前などを聞かれます（名前などは空のままでも大丈夫です）
2. GitHub の Secrets に登録します。パスワードは、値を付けずに実行すると入力を聞かれるので、そこで打ちます（コマンドの後ろには書きません）

   PowerShell の場合
   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("mascot-release.jks")) | gh secret set KEYSTORE_BASE64 -R s-lifecore/android-mascot
   gh secret set KEYSTORE_PASSWORD -R s-lifecore/android-mascot
   gh secret set KEY_ALIAS -R s-lifecore/android-mascot -b mascot
   gh secret set KEY_PASSWORD -R s-lifecore/android-mascot
   ```

   WSL・Git Bash（bash）の場合
   ```bash
   base64 -w0 mascot-release.jks | gh secret set KEYSTORE_BASE64 -R s-lifecore/android-mascot
   gh secret set KEYSTORE_PASSWORD -R s-lifecore/android-mascot
   gh secret set KEY_ALIAS -R s-lifecore/android-mascot -b mascot
   gh secret set KEY_PASSWORD -R s-lifecore/android-mascot
   ```

   `gh secret list -R s-lifecore/android-mascot` で4つ並んでいれば完了です。
   ブラウザなら、リポジトリの Settings → Secrets and variables → Actions から同じ4つを登録します
3. `mascot-release.jks` とパスワードは、なくさないように大事に保管してください。**鍵をなくすと、上書き更新できなくなります**（一度アンインストールが必要になります）

手元で配布用の APK を作りたいときは、`keystore/keystore.properties`（Git には入りません）に次のように書きます。

```properties
storeFile=keystore/mascot-release.jks
storePassword=〇〇
keyAlias=mascot
keyPassword=〇〇
```

## キャラと曲の権利

- 組み込みのキャラはすべてオリジナルです（女の子・どうぶつはデスクトップ版と同じ画像、男の子と「音楽好きな」子は Android 版で足した画像）
- 曲は、自分で作った曲、著作権が切れた曲、歌声合成での利用が許可されている曲を使ってください。市販の曲は自分で楽しむだけにして、録画を SNS に上げないでください
