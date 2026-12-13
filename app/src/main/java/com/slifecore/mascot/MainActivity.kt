package com.slifecore.mascot

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Calendar

/** 設定画面（アプリを開くと出る画面）。キャラを出す・しまう、権限、キャラ選び、大きさ、曲 */
class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_AUTO_SHOW = "autoShow"
        /** 更新の通知から開いたとき（「あとで」を押していても、モーダルを出す） */
        const val EXTRA_SHOW_UPDATE = "showUpdate"
        /** 更新の通知の「アップデート」から開いたとき：すぐダウンロードを始める */
        const val EXTRA_DOWNLOAD_NOW = "downloadNow"
        private const val REQ_MIC = 10
        private const val REQ_NOTIFY = 11
    }

    private lateinit var prefs: Prefs
    private lateinit var ui: Ui
    private val handler = Handler(Looper.getMainLooper())

    // 状態によって書き換える部品
    private lateinit var heroImage: ImageView
    private lateinit var heroGreeting: TextView
    private lateinit var heroKind: TextView
    private lateinit var heroName: TextView
    private lateinit var statusChip: TextView
    private var heroKey: String? = null
    private lateinit var showButton: Button
    private lateinit var overlayRow: PermRow
    private lateinit var notifyAccessRow: PermRow
    private lateinit var micRow: PermRow
    private var postRow: PermRow? = null
    private lateinit var batteryRow: PermRow
    private lateinit var modeNote: TextView
    private lateinit var restValue: TextView
    private lateinit var doubleTapValue: TextView
    private lateinit var longPressValue: TextView
    private lateinit var charText: TextView
    private lateinit var fixedCheck: CheckBox
    private lateinit var dailyButton: Button
    private lateinit var songList: LinearLayout
    private lateinit var myCharList: LinearLayout
    private lateinit var removeBgCheck: CheckBox
    private lateinit var stopSongButton: Button
    private lateinit var updateBox: LinearLayout
    private lateinit var storageText: TextView
    private lateinit var deleteFileButton: Button
    private var updateDialog: AlertDialog? = null
    private var forceUpdateDialog = false
    private var downloadNow = false

    /** 自分のキャラの画像を選ぶ */
    private val pickCharImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importCustom(uri)
    }

    /** 差分の画像を 1 枚ずつ選ぶ（diffStep 枚目） */
    private val pickDiffImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            promptDiffStep(diffStep) // 選ばずに戻ってきたら、同じ段階をもう一度
        } else {
            diffUris[diffStep] = uri
            if (diffStep < 2) promptDiffStep(diffStep + 1) else finishDiff()
        }
    }
    private val diffUris = arrayOfNulls<Uri>(3)
    private var diffStep = 0

    /** 動く画像を選ぶ */
    private val pickAnim = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importAnim(uri)
    }

    private val pickSongs = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val list = prefs.songs.toMutableList()
        for (uri in uris) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                // 一時的にしか読めないファイル。この起動中だけ使える
            }
            if (list.none { it.uri == uri.toString() }) list += Song(uri.toString(), displayName(uri))
        }
        prefs.songs = list
        renderSongs()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        ui = Ui(this)
        UpdateJobService.schedule(this)
        // おそうじ：使い終わったアップデート用のファイル・キャッシュなどを消す。
        // アップデート用のファイルを消したときは、そう知らせる（見回りで先に消していた分も）
        val swept = Housekeeping.sweep(this)
        val freed = swept.apk + prefs.cleanedWhileAway
        prefs.cleanedWhileAway = 0L
        if (freed > 0) {
            Toast.makeText(this, "アップデートが終わったので、使い終わったファイル（${ApkUpdater.mb(freed)}）を消しました", Toast.LENGTH_LONG).show()
        }
        setContentView(buildUi())
        // ステータスバー・ナビゲーションバーのアイコンを、明るい画面では濃い色に
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !ui.isNight
            isAppearanceLightNavigationBars = !ui.isNight
        }
        forceUpdateDialog = intent?.getBooleanExtra(EXTRA_SHOW_UPDATE, false) == true
        downloadNow = intent?.getBooleanExtra(EXTRA_DOWNLOAD_NOW, false) == true

        // 前に出していたのに止まっていたら（アップデートのあとなど）、同じ様子で出しなおす
        if (intent?.getBooleanExtra(EXTRA_AUTO_SHOW, false) != true) MascotService.restoreIfWanted(this)

        if (intent?.getBooleanExtra(EXTRA_AUTO_SHOW, false) == true) {
            // クイック設定のタイルから：出して、すぐ元の画面に戻る
            MascotService.show(this)
            moveTaskToBack(true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_UPDATE, false)) forceUpdateDialog = true
        if (intent.getBooleanExtra(EXTRA_DOWNLOAD_NOW, false)) downloadNow = true
        if (intent.getBooleanExtra(EXTRA_AUTO_SHOW, false)) {
            MascotService.show(this)
            moveTaskToBack(true)
        }
    }

    override fun onResume() {
        super.onResume()
        // 権限の画面から戻ってきたときなどに、表示と常駐の設定を最新にする
        MascotService.send(this, MascotService.ACTION_REFRESH)
        // 「このアプリからのインストール」を許可して戻ってきたら、インストールの続きを始める
        ApkUpdater.onResume(this)
        handler.postDelayed({ refreshStatus() }, 150)
        refreshStatus()
        UpdateChecker.check(this) { info ->
            if (isFinishing || isDestroyed) return@check
            renderUpdate(info)
            if (info != null && info.isNewer && downloadNow) {
                ApkUpdater.start(this, info)
            } else if (info != null && (forceUpdateDialog || UpdateChecker.shouldShowDialog(this, info))) {
                showUpdateDialog(info)
            }
            forceUpdateDialog = false
            downloadNow = false
        }
    }

    override fun onDestroy() {
        updateDialog?.dismiss()
        updateDialog = null
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED &&
            !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
        ) {
            // 「今後表示しない」にされたときは、アプリ情報から許可してもらう
            Toast.makeText(this, "アプリ情報 →「権限」→「マイク」から許可できます", Toast.LENGTH_LONG).show()
            openAppInfo()
        }
        MascotService.send(this, MascotService.ACTION_REFRESH)
        refreshStatus()
    }

    // ---------- 画面を組み立てる ----------

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(ui.bg)
            isVerticalScrollBarEnabled = false
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(14), px(16), px(36))
        }
        scroll.addView(root)
        // 画面の端（ステータスバー・ナビゲーションバー）に重ならないように
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        // いちばん上：アプリの名前
        root.addView(TextView(this).apply {
            text = "♪ " + getString(R.string.app_name)
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ui.accent)
            setPadding(px(6), px(6), 0, 0)
        })
        root.addView(ui.note("ミニキャラがほかのアプリの上にいて、毎日をいっしょに過ごしてくれます").apply {
            setPadding(px(6), px(2), 0, px(4))
        })

        buildHero(root)

        // 準備（権限）
        ui.header(root, "🌱", "はじめの準備")
        val perms = ui.card(root)
        overlayRow = permRow(perms, "ほかのアプリの上に表示", "キャラを画面に出すために必要です。", "許可する") { openOverlaySettings() }
        micRow = permRow(
            perms, "音に合わせて動く（マイク）",
            "流れている音の大きさと拍を調べて、口パクと揺れを音楽に合わせます。音を調べるだけで、録音や保存はしません。許可しなくても、それらしいリズムで動きます。",
            "許可する",
        ) { ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC) }
        notifyAccessRow = permRow(
            perms, "曲名・通知を知らせる（通知へのアクセス）",
            "再生中の曲名や、届いた通知の「アプリ名と件名」を、キャラの吹き出しに出すために使います。通知の本文は使いません。\n" +
                "許可できないときは、「アプリ情報」の右上の︙ →「制限付き設定を許可」を押してから、もう一度試してください。",
            "設定を開く",
        ) { openNotificationAccess() }
        notifyAccessRow.actions.addView(
            ui.button("アプリ情報", Ui.Style.OUTLINE) { openAppInfo() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = px(8) },
        )
        batteryRow = permRow(
            perms, "消えにくくする（電池の最適化をオフ）",
            "「最近使ったアプリ」の「すべて消去」などで、キャラが止められにくくなります。止められても、少しすると自動で戻ってきます。\n" +
                "機種によっては、「最近使ったアプリ」でこのアプリにカギをかける（ロックする）と、さらに消えにくくなります。",
            "オフにする",
        ) { openBatterySettings() }
        if (Build.VERSION.SDK_INT >= 33) {
            postRow = permRow(
                perms, "通知",
                "新しい版が出たときに、アップデートのお知らせが届きます（アプリを閉じていても届きます）。キャラが出ているあいだは、通知から「隠す」「しまう」も操作できます。",
                "許可する",
                last = true,
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
            }
        }

        // いっしょに過ごす
        ui.header(root, "🏠", "いっしょに過ごす")
        val life = ui.card(root)
        life.addView(ui.title("モード（1つ選ぶ）", 15f))
        val group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val musicRadio = RadioButton(this).apply {
            id = View.generateViewId()
            text = "🎧 音楽を一緒に聴く"
            textSize = 15f
            setTextColor(ui.text)
        }
        val notifyRadio = RadioButton(this).apply {
            id = View.generateViewId()
            text = "📩 通知を知らせる"
            textSize = 15f
            setTextColor(ui.text)
        }
        val bothRadio = RadioButton(this).apply {
            id = View.generateViewId()
            text = "🎧📩 どちらも"
            textSize = 15f
            setTextColor(ui.text)
        }
        group.addView(musicRadio)
        group.addView(notifyRadio)
        group.addView(bothRadio)
        group.check(
            when (prefs.mode) {
                MODE_BOTH -> bothRadio.id
                MODE_NOTIFY -> notifyRadio.id
                else -> musicRadio.id
            },
        )
        life.addView(group)
        modeNote = ui.note("")
        life.addView(modeNote)
        group.setOnCheckedChangeListener { _, id ->
            prefs.mode = when (id) {
                bothRadio.id -> MODE_BOTH
                notifyRadio.id -> MODE_NOTIFY
                else -> MODE_MUSIC
            }
            MascotService.send(this, MascotService.ACTION_REFRESH)
            refreshStatus()
        }

        life.addView(ui.space(8))
        life.addView(View(this).apply { setBackgroundColor(ui.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1)))
        life.addView(ui.space(8))
        life.addView(lifeSwitch("🕰 時間に合わせて過ごす", prefs.lifeTime) { prefs.lifeTime = it })
        life.addView(ui.note("朝・昼・夕方にあいさつします。夜は眠そうにして、深夜にしばらくさわらないと寝てしまいます（タップすると起きます）。"))
        life.addView(lifeSwitch("🔋 電池に合わせて様子が変わる", prefs.lifeBattery) { prefs.lifeBattery = it })
        life.addView(ui.note("充電を始めると喜びます。電池が少なくなると、疲れた様子で「充電してね」と言います。"))
        life.addView(lifeSwitch("☕ 休憩をすすめる", prefs.lifeRest) { prefs.lifeRest = it })
        restValue = ui.body("", 14f)
        life.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(restValue, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ui.button("変える") { pickRestMinutes() }.apply {
                textSize = 13f
                minHeight = px(38)
                minimumHeight = px(38)
            })
        })
        life.addView(ui.note("画面をつけたまま使い続けると、「ちょっと休憩しよう？」と声をかけます。2分以上画面を消すと、数えなおします。"))

        // さわったときの動き
        ui.header(root, "👆", "さわったときの動き")
        val touch = ui.card(root)
        touch.addView(ui.note("タップすると、ぴょんと跳ねます。ドラッグすると、好きな場所に動かせます。"))
        doubleTapValue = gestureRow(touch, "ダブルタップ") { prefs.doubleTapAction = it }
        longPressValue = gestureRow(touch, "長押し") { prefs.longPressAction = it }
        touch.addView(ui.note("「流れている音楽のアプリを開く」は、上の「曲名・通知を知らせる（通知へのアクセス）」を許可すると使えます。"))

        // キャラ
        ui.header(root, "🎀", "キャラ")
        val chars = ui.card(root)
        charText = ui.body()
        chars.addView(charText)
        chars.addView(ui.row(
            ui.button("画像で選ぶ") { pickCharacterByImage() },
            ui.button("名前で選ぶ") { pickCharacter() },
        ))
        chars.addView(ui.full(ui.button("ランダムで選び直す", Ui.Style.OUTLINE) { Characters.random(this); charChanged() }, 2))
        fixedCheck = CheckBox(this).apply {
            text = "この子に固定する（日付が変わってもこの子のまま）"
            textSize = 14f
            setTextColor(ui.text)
            setOnClickListener {
                Characters.setFixed(this@MainActivity, isChecked)
                charChanged()
            }
        }
        chars.addView(ui.full(fixedCheck, 6))
        dailyButton = ui.button("おまかせ（日替わり）に戻す", Ui.Style.OUTLINE) { Characters.backToDaily(this); charChanged() }
        chars.addView(ui.full(dailyButton, 2))
        chars.addView(ui.note("ふだんは日替わりで「今日の子」が出てきます。PC のデスクトップ版と同じ日には、同じ子になります。"))

        // 自分のキャラ
        ui.header(root, "🎨", "自分のキャラ")
        val mine = ui.card(root)
        mine.addView(ui.note("自分の好きなキャラを出せます。自分で描いた絵や、使ってよいと許可されている絵を使ってください。"))
        mine.addView(ui.full(ui.button("🖼 画像から追加（PNG・JPG）", Ui.Style.PRIMARY) {
            pickCharImage.launch(arrayOf("image/png", "image/jpeg", "image/webp"))
        }.apply {
            textSize = 14f
            minHeight = px(44)
            minimumHeight = px(44)
        }, 4))
        removeBgCheck = CheckBox(this).apply {
            text = "まわりの白っぽい背景を透明にする"
            textSize = 14f
            setTextColor(ui.text)
            isChecked = true
        }
        mine.addView(removeBgCheck)
        mine.addView(ui.note("背景が透明な PNG がいちばんきれいです。取り込んだあと、目と口の位置をタップすると、まばたきと口パクをします。"))
        mine.addView(ui.row(
            ui.button("✨ 2D（差分・動く画像）") { choose2D() },
            ui.button("🧊 3D（準備中）", Ui.Style.OUTLINE) { comingSoon("3D", "VRM などの 3D モデル") },
        ))
        mine.addView(ui.note("2D は、表情の差分の画像（ふつう・目を閉じた・口を開けた）を切り替えるか、動く画像（GIF・WebP）をそのまま動かします。Live2D は準備中です。"))
        myCharList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mine.addView(myCharList)

        // いっしょに撮る
        ui.header(root, "📸", "いっしょに撮る")
        val cam = ui.card(root)
        cam.addView(ui.note("カメラの映像にキャラを立たせて、いっしょに写真を撮れます。"))
        cam.addView(ui.full(ui.button("📸 撮影画面を開く", Ui.Style.PRIMARY) {
            startActivity(Intent(this, CameraActivity::class.java))
        }, 4))
        choiceRow(cam, "カメラ", { if (prefs.camFront) "前（自撮り）" else "後ろ" }) { v ->
            prefs.camFront = !prefs.camFront
            v()
        }
        choiceRow(cam, "撮る瞬間のポーズ", { poseLabel(prefs.camPose) }) { v ->
            val poses = listOf(CAM_POSE_SMILE, CAM_POSE_JUMP, CAM_POSE_NONE)
            AlertDialog.Builder(this)
                .setTitle("撮る瞬間のポーズ")
                .setSingleChoiceItems(poses.map { poseLabel(it) }.toTypedArray(), poses.indexOf(prefs.camPose)) { d, which ->
                    prefs.camPose = poses[which]
                    v()
                    d.dismiss()
                }
                .setNegativeButton("閉じる", null)
                .show()
        }
        choiceRow(cam, "タイマー", { if (prefs.camTimer == 0) "すぐ撮る" else "${prefs.camTimer}秒" }) { v ->
            val list = CameraActivity.TIMERS
            AlertDialog.Builder(this)
                .setTitle("タイマー")
                .setSingleChoiceItems(list.map { if (it == 0) "すぐ撮る" else "${it}秒" }.toTypedArray(), list.indexOf(prefs.camTimer)) { d, which ->
                    prefs.camTimer = list[which]
                    v()
                    d.dismiss()
                }
                .setNegativeButton("閉じる", null)
                .show()
        }
        cam.addView(ui.full(ui.button("キャラの大きさ・場所をもとに戻す", Ui.Style.OUTLINE) {
            prefs.camX = -1f
            prefs.camY = -1f
            prefs.camSizeDp = 200
            Toast.makeText(this, "撮影画面のキャラを、右下・ふつうの大きさに戻しました", Toast.LENGTH_SHORT).show()
        }, 8))
        cam.addView(ui.note("キャラの大きさと場所は、撮影画面のバーとドラッグで変えられます（次に開いたときも同じところに出ます）。撮った写真は「フォト」の「${CameraActivity.ALBUM}」に保存します。"))

        // 大きさ
        ui.header(root, "📏", "大きさ")
        val size = ui.card(root)
        val sizeLabel = ui.body()
        size.addView(sizeLabel)
        val bar = SeekBar(this).apply {
            max = SIZE_MAX - SIZE_MIN
            progress = prefs.sizeDp - SIZE_MIN
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    sizeLabel.text = sizeText(p + SIZE_MIN)
                    if (fromUser) {
                        prefs.sizeDp = p + SIZE_MIN
                        MascotService.send(this@MainActivity, MascotService.ACTION_REFRESH)
                    }
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        sizeLabel.text = sizeText(prefs.sizeDp)
        size.addView(ui.full(bar, 8))
        size.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(ui.note("小さく"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ui.note("大きく").apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })

        // 曲
        ui.header(root, "🎤", "曲を歌わせる")
        val songs = ui.card(root)
        songs.addView(ui.note("スマホに入っている曲を選ぶと、キャラが腕を振って歌います（音はこのアプリから流れます）。"))
        songList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        songs.addView(songList)
        stopSongButton = ui.button("歌うのをやめる", Ui.Style.OUTLINE) { MascotService.send(this, MascotService.ACTION_STOP_SONG); refreshLater() }
        songs.addView(ui.row(
            ui.button("＋ 曲を追加") { pickSongs.launch(arrayOf("audio/*")) },
            stopSongButton,
        ))
        songs.addView(ui.note("自分で作った曲、著作権が切れた曲、歌声合成での利用が許可されている曲を使ってください。市販の曲は自分で楽しむだけにして、録画を SNS に上げないでください。"))

        // アップデート
        ui.header(root, "🌷", "このアプリについて")
        val about = ui.card(root)
        about.addView(ui.body("バージョン ${BuildConfig.VERSION_NAME}"))
        updateBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        about.addView(updateBox)
        storageText = ui.note("")
        about.addView(storageText)
        deleteFileButton = ui.button("いま消す", Ui.Style.OUTLINE) {
            val freed = ApkUpdater.deleteNow(this)
            Toast.makeText(this, if (freed > 0) "アップデート用のファイル（${ApkUpdater.mb(freed)}）を消しました" else "消すファイルはありませんでした", Toast.LENGTH_SHORT).show()
            refreshStatus()
        }
        about.addView(ui.full(deleteFileButton, 2))
        about.addView(ui.row(
            ui.button("新しい版を確かめる") { checkUpdateNow() },
            ui.button("GitHub を開く", Ui.Style.OUTLINE) { openUrl(UpdateChecker.REPO_URL) },
        ))
        about.addView(ui.note("0.1.12 までにブラウザでダウンロードした APK（AndroidMascot-〇〇.apk）は、このアプリからは消せません。「Files」アプリの「ダウンロード」フォルダから消してください。"))

        renderSongs()
        renderMyChars()
        return scroll
    }

    private fun sizeText(v: Int) = "背の高さ：$v"

    /** いちばん上のカード：いまの子の画像・あいさつ・出す／しまう */
    private fun buildHero(root: LinearLayout) {
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(18), px(18), px(16))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(ui.color(R.color.hero_top), ui.color(R.color.hero_bottom))).apply {
                cornerRadius = 26 * ui.dp
            }
            elevation = if (ui.isNight) 0f else 2 * ui.dp
        }
        root.addView(hero, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(12)
            leftMargin = px(2)
            rightMargin = px(2)
        })

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hero.addView(top)
        // キャラの画像（タップで画像から選べる）
        heroImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = ui.rounded(ui.surface, 20f).apply { alpha = if (ui.isNight) 90 else 170 }
            setPadding(px(6), px(8), px(6), px(6))
            contentDescription = "いまの子"
            setOnClickListener { pickCharacterByImage() }
        }
        top.addView(heroImage, LinearLayout.LayoutParams(px(96), px(132)))

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), 0, 0, 0)
        }
        top.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heroGreeting = ui.note("").apply { setPadding(0, 0, 0, px(2)) }
        info.addView(heroGreeting)
        heroKind = TextView(this).apply {
            textSize = 12f
            setTextColor(ui.textSub)
        }
        info.addView(heroKind)
        heroName = ui.title("", 19f).apply { setPadding(0, px(2), 0, px(8)) }
        info.addView(heroName)
        statusChip = ui.chip()
        info.addView(statusChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        showButton = ui.button("キャラを出す", Ui.Style.PRIMARY) {
            if (MascotService.running) {
                MascotService.send(this, MascotService.ACTION_QUIT)
                handler.postDelayed({ refreshStatus() }, 300)
            } else if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "先に「ほかのアプリの上に表示」を許可してください", Toast.LENGTH_LONG).show()
                openOverlaySettings()
            } else {
                MascotService.show(this)
                handler.postDelayed({ refreshStatus() }, 300)
            }
        }
        hero.addView(ui.full(showButton, 16))
        hero.addView(ui.row(
            ui.button("隠す／表示する") { MascotService.send(this, MascotService.ACTION_TOGGLE_HIDE); refreshLater() },
            ui.button("右下に戻す") { MascotService.send(this, MascotService.ACTION_RESET_POSITION) },
        ))
        hero.addView(ui.note("タップでぴょんと跳ねて、ドラッグで好きな場所へ。ダブルタップと長押しの動きは、下の「さわったときの動き」で変えられます。"))
    }

    /** 時間に合わせたあいさつ */
    private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..9 -> "おはよう ☀️"
        in 10..16 -> "こんにちは 🌼"
        in 17..21 -> "こんばんは 🌙"
        else -> "夜ふかしさん 🌙"
    }

    // ---------- 表示の更新 ----------

    private fun refreshLater() = handler.postDelayed({ refreshStatus() }, 300)

    private fun refreshStatus() {
        val running = MascotService.running
        when {
            !running -> ui.setChip(statusChip, "● しまっています", ui.textSub, ui.surfaceTint)
            MascotService.hidden -> ui.setChip(statusChip, "● 隠れています", ui.warn, ui.warnSoft)
            MascotService.playingName != null -> ui.setChip(statusChip, "♪ 歌っています", ui.ok, ui.okSoft)
            else -> ui.setChip(statusChip, "● 出ています", ui.ok, ui.okSoft)
        }
        showButton.text = if (running) "しまう" else "キャラを出す"
        heroGreeting.text = greeting()

        overlayRow.set(Settings.canDrawOverlays(this))
        micRow.set(MascotService.hasRecordPermission(this))
        notifyAccessRow.set(MascotService.hasNotificationAccess(this))
        batteryRow.set((getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName))
        postRow?.set(
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )

        val cur = Characters.current(this)
        val fixed = prefs.charMode == "fixed"
        val kind = if (fixed) "固定中の子" else "今日の子"
        charText.text = "$kind：${cur.menuLabel}"
        heroKind.text = kind
        heroName.text = cur.label
        if (heroKey != cur.key) {
            heroKey = cur.key
            heroImage.setImageBitmap(Characters.loadThumbnail(this, cur, px(132)))
        }
        fixedCheck.isChecked = fixed
        doubleTapValue.text = prefs.doubleTapAction.label
        restValue.text = "声をかけるまで：${prefs.restMinutes}分"
        modeNote.text = when {
            prefs.notifyMode && !MascotService.hasNotificationAccess(this) ->
                "⚠ 通知を知らせるには、上の「曲名・通知を知らせる（通知へのアクセス）」を許可してください。"
            prefs.mode == MODE_BOTH ->
                "ふだんは音楽にノって、曲名を頭の上に出します。通知が届いたら、曲名のところに「アプリ名：件名」を出します。長いときは2周流して、短いときは5秒で、また曲名に戻ります（本文は出しません）。そのあいだにキャラをタップすると、その通知を開きます。"
            prefs.notifyMode ->
                "通知が届くと、キャラが跳ねて「アプリ名：件名」を吹き出しで知らせます（本文は出しません）。吹き出しが出ているあいだにキャラをタップすると、その通知を開きます。音楽にはノりません。"
            else ->
                "Spotify・YouTube・Apple Music など、どのアプリで流した曲にも反応します。拍に合わせて左右に揺れて、曲に合わせて口ずさみます。"
        }
        longPressValue.text = prefs.longPressAction.label
        ui.setEnabled(dailyButton, Characters.canGoBackToDaily(this))
        ui.setEnabled(stopSongButton, MascotService.playingName != null)
        storageText.text = ApkUpdater.storageText(this) +
            "\nこのアプリが置いているファイル：${Housekeeping.mb(Housekeeping.usedBytes(this))}。" +
            "キャッシュはためず、アプリを開いたときと、毎日0・4・8・12・16・20時ごろに、いらないものを消しています。"
        deleteFileButton.visibility = if (ApkUpdater.storedBytes(this) > 0) View.VISIBLE else View.GONE
    }

    // ---------- 自分のキャラ ----------

    private fun comingSoon(kind: String, what: String) {
        AlertDialog.Builder(this)
            .setTitle("$kind のキャラは準備中です")
            .setMessage("いま作っているところです。$what に対応する予定です。もう少し待っててね。")
            .setPositiveButton("わかった", null)
            .show()
    }

    /** 画像を取り込む → 目と口の位置 → 名前 → 出す */
    private fun importCustom(uri: Uri) {
        val key = "custom_" + System.currentTimeMillis()
        val removeBg = removeBgCheck.isChecked
        Toast.makeText(this, "画像を取り込んでいます…", Toast.LENGTH_SHORT).show()
        val app = applicationContext
        Thread {
            val bmp = try {
                CustomCharacters.importImage(app, uri, key, removeBg)
            } catch (e: Exception) {
                null
            }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (bmp == null) {
                    Toast.makeText(this, "画像を読めませんでした。PNG か JPG の画像を選んでください", Toast.LENGTH_LONG).show()
                    return@post
                }
                FaceMarkDialog(this, bmp) { face -> askCharName(key, bmp, face) }.show()
            }
        }.start()
    }

    // ---------- 2D：表情の差分の画像・動く画像 ----------

    private fun choose2D() {
        AlertDialog.Builder(this)
            .setTitle("2D のキャラ")
            .setItems(arrayOf("🖼 表情の差分の画像（PNG・JPG）", "🎞 動く画像（GIF・WebP）", "Live2D（準備中）")) { _, which ->
                when (which) {
                    0 -> startDiff()
                    1 -> startAnim()
                    else -> comingSoon("Live2D", "Live2D のモデル（.model3.json）")
                }
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun startDiff() {
        diffUris.fill(null)
        promptDiffStep(0)
    }

    /** 何枚目の画像を選ぶかを説明してから、画像を選んでもらう */
    private fun promptDiffStep(step: Int) {
        diffStep = step
        val (title, message) = when (step) {
            0 -> "1枚目：ふつうの画像" to "いつもの表情の画像を選んでください。"
            1 -> "2枚目：目を閉じた画像" to "まばたき・寝ているとき・にっこりのときに使います。なければ「なしで次へ」。"
            else -> "3枚目：口を開けた画像" to "口パク（歌う・口ずさむ）のときに使います。なければ「なしで決定」。"
        }
        val b = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("$message\n\n3枚とも、同じ大きさ・同じ位置で描いた画像にしてください（切り替えたときに、キャラがずれないように）。")
            .setPositiveButton("画像を選ぶ") { _, _ -> pickDiffImage.launch(arrayOf("image/png", "image/jpeg", "image/webp")) }
        when (step) {
            0 -> b.setNegativeButton("やめる", null)
            1 -> b.setNeutralButton("なしで次へ") { _, _ -> promptDiffStep(2) }
            else -> b.setNeutralButton("なしで決定") { _, _ -> finishDiff() }
        }
        b.setCancelable(false).show()
    }

    private fun finishDiff() {
        val uris = diffUris.toList()
        if (uris[0] == null) return
        val key = "custom_" + System.currentTimeMillis()
        val removeBg = removeBgCheck.isChecked
        Toast.makeText(this, "画像を取り込んでいます…", Toast.LENGTH_SHORT).show()
        val app = applicationContext
        Thread {
            val out = try {
                CustomCharacters.importDiff(app, uris, key, removeBg)
            } catch (e: Exception) {
                null
            }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (out == null) {
                    Toast.makeText(this, "画像を読めませんでした。PNG か JPG の画像を選んでください", Toast.LENGTH_LONG).show()
                    return@post
                }
                askName { name ->
                    CustomCharacters.saveDiff(this, key, name, hasClosed = out.getOrNull(1) != null, hasMouth = out.getOrNull(2) != null)
                    useMyChar(key, name)
                    renderMyChars()
                }
            }
        }.start()
    }

    private fun startAnim() {
        if (!CustomCharacters.canAnimate) {
            AlertDialog.Builder(this)
                .setTitle("動く画像は使えません")
                .setMessage("動く画像は Android 9 以降で使えます。表情の差分の画像なら使えます。")
                .setPositiveButton("わかった", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("動く画像（GIF・WebP）")
            .setMessage("背景が透明な GIF か WebP を選んでください（8MB まで）。動く画像は背景を抜かずに、そのまま使います。まばたき・口パクはせず、画像のアニメーションに、揺れと跳ねる動きを足します。")
            .setPositiveButton("画像を選ぶ") { _, _ -> pickAnim.launch(arrayOf("image/gif", "image/webp")) }
            .setNegativeButton("やめる", null)
            .show()
    }

    private fun importAnim(uri: Uri) {
        val key = "custom_" + System.currentTimeMillis()
        val app = applicationContext
        Thread {
            val r = try {
                CustomCharacters.importAnim(app, uri, key)
            } catch (e: Exception) {
                Result.failure(e)
            }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                val file = r.getOrNull()
                if (file == null) {
                    Toast.makeText(this, r.exceptionOrNull()?.message ?: "画像を読めませんでした", Toast.LENGTH_LONG).show()
                    return@post
                }
                askName { name ->
                    CustomCharacters.saveAnim(this, key, name, file)
                    useMyChar(key, name)
                    renderMyChars()
                }
            }
        }.start()
    }

    /** キャラの名前を聞く */
    private fun askName(onName: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(CustomCharacters.nextName(this@MainActivity))
            setSelectAllOnFocus(true)
            setSingleLine()
        }
        val box = LinearLayout(this).apply {
            setPadding(px(20), px(8), px(20), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle("キャラの名前")
            .setView(box)
            .setPositiveButton("決定") { _, _ ->
                onName(input.text.toString().trim().ifEmpty { CustomCharacters.nextName(this) })
            }
            .setCancelable(false)
            .show()
    }

    private fun askCharName(key: String, bmp: android.graphics.Bitmap, face: CustomCharacters.Face?) {
        val input = EditText(this).apply {
            setText(CustomCharacters.nextName(this@MainActivity))
            setSelectAllOnFocus(true)
            setSingleLine()
        }
        val box = LinearLayout(this).apply {
            setPadding(px(20), px(8), px(20), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle("キャラの名前")
            .setView(box)
            .setPositiveButton("決定") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { CustomCharacters.nextName(this) }
                CustomCharacters.save(this, key, name, face, bmp)
                useMyChar(key, name)
                renderMyChars()
            }
            .setCancelable(false)
            .show()
    }

    /** 自分のキャラを出す（日替わりはお休みして、この子に固定する） */
    private fun useMyChar(key: String, name: String) {
        Characters.choose(this, key)
        Characters.setFixed(this, true)
        charChanged()
        Toast.makeText(this, "「$name」にしました（日替わりはお休みして、この子に固定しています）", Toast.LENGTH_LONG).show()
    }

    private fun renderMyChars() {
        myCharList.removeAllViews()
        val list = CustomCharacters.list(this)
        if (list.isEmpty()) return
        myCharList.addView(ui.title("追加したキャラ", 14f).apply { setPadding(0, px(10), 0, 0) })
        for (c in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(10), px(6), px(8), px(6))
                background = ui.rounded(ui.surfaceTint, 16f)
            }
            row.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(Characters.loadThumbnail(this@MainActivity, c, px(56)))
            }, LinearLayout.LayoutParams(px(40), px(56)))
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(10), 0, 0, 0)
                addView(ui.body(c.label, 14f).apply { maxLines = 1 })
                addView(ui.note(c.motionLabel).apply { setPadding(0, 0, 0, 0) })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            fun small(text: String, style: Ui.Style, f: () -> Unit) = ui.button(text, style, f).apply {
                textSize = 12f
                minHeight = px(34)
                minimumHeight = px(34)
                setPadding(px(10), 0, px(10), 0)
            }
            row.addView(small("出す", Ui.Style.PRIMARY) { useMyChar(c.key, c.label) })
            if (c.kind == KIND_IMAGE) row.addView(small("目と口", Ui.Style.TONAL) {
                val bmp = Characters.loadThumbnail(this, c, 10_000) ?: return@small
                FaceMarkDialog(this, bmp) { face ->
                    CustomCharacters.updateFace(this, c.key, face)
                    charChanged()
                    renderMyChars()
                }.show()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = px(4) })
            row.addView(small("消す", Ui.Style.OUTLINE) {
                AlertDialog.Builder(this)
                    .setTitle("「${c.label}」を消しますか？")
                    .setMessage("取り込んだ画像も消えます（もとの画像は残ります）。")
                    .setPositiveButton("消す") { _, _ ->
                        if (Characters.current(this).key == c.key) Characters.backToDaily(this)
                        CustomCharacters.remove(this, c.key)
                        charChanged()
                        renderMyChars()
                    }
                    .setNegativeButton("やめる", null)
                    .show()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = px(4) })
            myCharList.addView(ui.full(row, 6))
        }
    }

    private fun charChanged() {
        MascotService.send(this, MascotService.ACTION_REFRESH)
        refreshStatus()
    }

    /** 画像の一覧から選ぶ */
    private fun pickCharacterByImage() {
        CharacterImagePicker(this, Characters.current(this).key) { key ->
            if (key == null) Characters.random(this) else Characters.choose(this, key)
            charChanged()
        }.show()
    }

    /** 名前の一覧から選ぶ */
    private fun pickCharacter() {
        val groups = Characters.groups(this)
        AlertDialog.Builder(this)
            .setTitle("表示するキャラクターを選ぶ")
            // いちばん上は「ランダム」（いまは、すべての子の中から選ぶ）
            .setItems((listOf(RANDOM_LABEL) + groups).toTypedArray()) { _, which ->
                if (which == 0) {
                    Characters.random(this)
                    charChanged()
                    return@setItems
                }
                val gi = which - 1
                // 同じ雰囲気の子が並ぶように、名前と番号の順にする（「元気な女の子2」は「元気な女の子10」より前）
                val members = Characters.members(this, groups[gi])
                AlertDialog.Builder(this)
                    .setTitle(groups[gi])
                    .setItems(members.map { it.menuLabel }.toTypedArray()) { _, ci ->
                        Characters.choose(this, members[ci].key)
                        charChanged()
                    }
                    .setNegativeButton("もどる") { _, _ -> pickCharacter() }
                    .show()
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun renderSongs() {
        songList.removeAllViews()
        songList.addView(songRow("テスト用ハミング", null, removable = false))
        for (s in prefs.songs) songList.addView(songRow(s.name, s.uri, removable = true))
    }

    private fun songRow(name: String, uri: String?, removable: Boolean): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14), px(6), px(8), px(6))
            background = ui.rounded(ui.surfaceTint, 16f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = px(6)
            }
        }
        r.addView(TextView(this).apply {
            text = "♪"
            textSize = 16f
            setTextColor(ui.accent)
            setPadding(0, 0, px(8), 0)
        })
        r.addView(ui.body(name, 14f).apply { maxLines = 2 }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(ui.button("歌う", Ui.Style.PRIMARY) {
            if (!MascotService.running) {
                if (!Settings.canDrawOverlays(this)) {
                    openOverlaySettings()
                    return@button
                }
                MascotService.show(this)
            }
            // 出し始めと同時に送ると届かないことがあるので、少し待つ
            handler.postDelayed({
                MascotService.send(this, MascotService.ACTION_PLAY) {
                    if (uri != null) putExtra(MascotService.EXTRA_URI, uri)
                    putExtra(MascotService.EXTRA_NAME, name)
                }
                refreshLater()
            }, if (MascotService.running) 0L else 500L)
        }.apply {
            textSize = 13f
            minHeight = px(36)
            minimumHeight = px(36)
        })
        if (removable) {
            r.addView(ui.button("外す", Ui.Style.OUTLINE) {
                prefs.songs = prefs.songs.filter { it.uri != uri }
                // その曲を読むための許可も返す（Android 側にたまっていかないように）
                if (uri != null) Housekeeping.releaseSong(this, uri)
                renderSongs()
            }.apply {
                textSize = 13f
                minHeight = px(36)
                minimumHeight = px(36)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = px(6)
            })
        }
        return r
    }

    private fun renderUpdate(info: UpdateChecker.Info?) {
        updateBox.removeAllViews()
        if (info == null || !info.isNewer) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(12), px(14), px(10))
            background = ui.rounded(ui.accentSoft, 16f)
        }
        box.addView(ui.title("🎁 新しい版（${info.version}）があります", 15f))
        box.addView(ui.note("ボタンを押すと、ダウンロードしてインストールの画面が出ます。設定はそのまま残ります。ダウンロードしたファイルは、新しい版を入れたあとに開くと自動で消します。"))
        box.addView(ui.full(ui.button("アップデートする", Ui.Style.PRIMARY) { ApkUpdater.start(this, info) }, 4))
        updateBox.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(8)
            bottomMargin = px(4)
        })
    }

    /** ボタンから、いますぐ GitHub に確かめる */
    private fun checkUpdateNow() {
        Toast.makeText(this, "確かめています…", Toast.LENGTH_SHORT).show()
        UpdateChecker.check(this, force = true) { info ->
            if (isFinishing || isDestroyed) return@check
            renderUpdate(info)
            when {
                info == null -> Toast.makeText(this, "確かめられませんでした。インターネットにつながっているか確かめてください", Toast.LENGTH_LONG).show()
                info.isNewer -> showUpdateDialog(info)
                else -> Toast.makeText(this, "いまの版（${BuildConfig.VERSION_NAME}）が最新です", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 更新をすすめるモーダル */
    private fun showUpdateDialog(info: UpdateChecker.Info) {
        if (!info.isNewer || updateDialog?.isShowing == true) return
        val notes = UpdateChecker.shortNotes(info.notes, 8)
        val message = buildString {
            append("いまの版は ${BuildConfig.VERSION_NAME} です。アップデートすると、新しい機能や直したところが使えます。")
            if (notes.isNotBlank()) append("\n\n変わったところ\n").append(notes)
            append("\n\n「アップデートする」を押すと、ダウンロードしてインストールの画面が出ます。設定はそのまま残ります。ダウンロードしたファイルは、新しい版を入れたあとにこのアプリを開くと自動で消します。")
        }
        updateDialog = AlertDialog.Builder(this)
            .setTitle("新しい版（${info.version}）があります")
            .setMessage(message)
            .setPositiveButton("アップデートする") { _, _ -> ApkUpdater.start(this, info) }
            .setNegativeButton("あとで") { _, _ -> UpdateChecker.snooze(this, info) }
            .setNeutralButton("くわしく") { _, _ -> openUrl(info.pageUrl) }
            .setOnCancelListener { UpdateChecker.snooze(this, info) }
            .show()
    }

    // ---------- 権限の画面を開く ----------

    private fun openOverlaySettings() {
        startSafely(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    private fun openNotificationAccess() {
        startSafely(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    /** 「電池の最適化」からこのアプリを外す画面を開く（開けない機種では、一覧の画面） */
    @SuppressLint("BatteryLife")
    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startSafely(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun openAppInfo() {
        startSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun openUrl(url: String) = startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun startSafely(i: Intent) {
        try {
            startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(this, "画面を開けませんでした", Toast.LENGTH_SHORT).show()
        }
    }

    private fun displayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getString(0)
                    if (!n.isNullOrBlank()) return n.substringBeforeLast('.')
                }
            }
        } catch (e: Exception) {
            // 名前が取れなければ、場所の最後の部分を使う
        }
        return uri.lastPathSegment ?: "曲"
    }

    // ---------- 部品 ----------

    /** 暮らしの動きのオン／オフ */
    private fun lifeSwitch(text: String, on: Boolean, save: (Boolean) -> Unit) = SwitchCompat(this).apply {
        this.text = text
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(ui.text)
        isChecked = on
        setPadding(0, px(6), 0, 0)
        setOnCheckedChangeListener { _, v ->
            save(v)
            MascotService.send(this@MainActivity, MascotService.ACTION_REFRESH)
        }
    }

    private fun poseLabel(p: String) = when (p) {
        CAM_POSE_JUMP -> "ジャンプ"
        CAM_POSE_NONE -> "そのまま"
        else -> "にっこり"
    }

    /** 「タイトル：いまの値　［変える］」の 1 行。onClick には、値の表示を更新する関数が渡る */
    private fun choiceRow(parent: LinearLayout, title: String, value: () -> String, onClick: (refresh: () -> Unit) -> Unit) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14), px(8), px(8), px(8))
            background = ui.rounded(ui.surfaceTint, 16f)
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(ui.note(title).apply { setPadding(0, 0, 0, 0) })
        val v = ui.title(value(), 15f)
        texts.addView(v)
        line.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(ui.button("変える") { onClick { v.text = value() } }.apply {
            textSize = 13f
            minHeight = px(38)
            minimumHeight = px(38)
        })
        parent.addView(ui.full(line, 8))
    }

    /** 休憩をすすめるまでの時間を選ぶ */
    private fun pickRestMinutes() {
        val choices = intArrayOf(30, 45, 60, 90, 120)
        val now = choices.indexOf(prefs.restMinutes)
        AlertDialog.Builder(this)
            .setTitle("休憩をすすめるまでの時間")
            .setSingleChoiceItems(choices.map { "${it}分" }.toTypedArray(), now) { d, which ->
                prefs.restMinutes = choices[which]
                refreshStatus()
                d.dismiss()
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    /** 「ダブルタップ：〇〇　［変える］」の1行。押すと動きを選ぶダイアログが出る */
    private fun gestureRow(parent: LinearLayout, title: String, save: (GestureAction) -> Unit): TextView {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14), px(8), px(8), px(8))
            background = ui.rounded(ui.surfaceTint, 16f)
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(ui.note(title).apply { setPadding(0, 0, 0, 0) })
        val value = ui.title("", 15f)
        texts.addView(value)
        line.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val change = ui.button("変える") {
            val all = GestureAction.entries
            val now = all.indexOfFirst { it.label == value.text.toString() }
            AlertDialog.Builder(this)
                .setTitle("${title}したときの動き")
                .setSingleChoiceItems(all.map { it.label }.toTypedArray(), now) { d, which ->
                    save(all[which])
                    value.text = all[which].label
                    d.dismiss()
                }
                .setNegativeButton("閉じる", null)
                .show()
        }.apply {
            textSize = 13f
            minHeight = px(38)
            minimumHeight = px(38)
        }
        line.addView(change)
        parent.addView(ui.full(line, 8))
        return value
    }

    private fun px(v: Int) = ui.px(v)

    private inner class PermRow(val chip: TextView, val actions: LinearLayout, val action: View) {
        fun set(ok: Boolean) {
            if (ok) {
                ui.setChip(chip, "✓ 許可ずみ", ui.ok, ui.okSoft)
            } else {
                ui.setChip(chip, "まだです", ui.warn, ui.warnSoft)
            }
            actions.visibility = if (ok) View.GONE else View.VISIBLE
        }
    }

    private fun permRow(
        parent: LinearLayout,
        title: String,
        desc: String,
        actionText: String,
        last: Boolean = false,
        onClick: () -> Unit,
    ): PermRow {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(8), 0, px(10))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(ui.title(title, 15f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val chip = ui.chip()
        head.addView(chip)
        box.addView(head)
        box.addView(ui.note(desc))
        val action = ui.button(actionText, Ui.Style.PRIMARY, onClick).apply {
            textSize = 14f
            minHeight = px(42)
            minimumHeight = px(42)
        }
        val actions = ui.row(action)
        box.addView(actions)
        parent.addView(box)
        if (!last) {
            parent.addView(View(this).apply { setBackgroundColor(ui.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1)))
        }
        return PermRow(chip, actions, action)
    }
}

private const val RANDOM_LABEL = "ランダム（すべての子から）"
private const val SIZE_MIN = 90
private const val SIZE_MAX = 260
