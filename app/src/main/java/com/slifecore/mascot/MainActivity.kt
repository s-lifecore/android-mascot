package com.slifecore.mascot

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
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
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt

/** 設定画面（アプリを開くと出る画面）。キャラを出す・しまう、権限、キャラ選び、大きさ、曲 */
class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_AUTO_SHOW = "autoShow"
        /** 更新の通知から開いたとき（「あとで」を押していても、モーダルを出す） */
        const val EXTRA_SHOW_UPDATE = "showUpdate"
        private const val REQ_MIC = 10
        private const val REQ_NOTIFY = 11
        private const val ACCENT = 0xFFE0708A.toInt()
    }

    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private var dp = 1f

    // 状態によって書き換える部品
    private lateinit var statusText: TextView
    private lateinit var showButton: Button
    private lateinit var overlayRow: PermRow
    private lateinit var notifyAccessRow: PermRow
    private lateinit var micRow: PermRow
    private var postRow: PermRow? = null
    private lateinit var listenSwitch: SwitchCompat
    private lateinit var charText: TextView
    private lateinit var fixedCheck: CheckBox
    private lateinit var dailyButton: Button
    private lateinit var songList: LinearLayout
    private lateinit var stopSongButton: Button
    private lateinit var updateBox: LinearLayout
    private var updateDialog: AlertDialog? = null
    private var forceUpdateDialog = false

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
        dp = resources.displayMetrics.density
        setContentView(buildUi())
        forceUpdateDialog = intent?.getBooleanExtra(EXTRA_SHOW_UPDATE, false) == true

        if (intent?.getBooleanExtra(EXTRA_AUTO_SHOW, false) == true) {
            // クイック設定のタイルから：出して、すぐ元の画面に戻る
            MascotService.show(this)
            moveTaskToBack(true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_UPDATE, false)) forceUpdateDialog = true
        if (intent.getBooleanExtra(EXTRA_AUTO_SHOW, false)) {
            MascotService.show(this)
            moveTaskToBack(true)
        }
    }

    override fun onResume() {
        super.onResume()
        // 権限の画面から戻ってきたときなどに、表示と常駐の設定を最新にする
        MascotService.send(this, MascotService.ACTION_REFRESH)
        handler.postDelayed({ refreshStatus() }, 150)
        refreshStatus()
        UpdateChecker.check(this) { info ->
            if (isFinishing || isDestroyed) return@check
            renderUpdate(info)
            if (info != null && (forceUpdateDialog || UpdateChecker.shouldShowDialog(this, info))) showUpdateDialog(info)
            forceUpdateDialog = false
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
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(18), px(18), px(28))
        }
        scroll.addView(root)
        // 画面の端（ステータスバー・ナビゲーションバー）に重ならないように
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        root.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ACCENT)
        })
        root.addView(note("ミニキャラがほかのアプリの上に立っていて、音楽を流すと一緒にノってくれます。"))

        // 出す・しまう
        val main = card(root)
        statusText = TextView(this).apply { textSize = 16f }
        main.addView(statusText)
        showButton = button("キャラを出す") {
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
        main.addView(showButton)
        main.addView(row(
            button("隠す／表示する", small = true) { MascotService.send(this, MascotService.ACTION_TOGGLE_HIDE); refreshLater() },
            button("右下に戻す", small = true) { MascotService.send(this, MascotService.ACTION_RESET_POSITION) },
        ))
        main.addView(note("キャラをタップするとぴょんと跳ねます。ドラッグで好きな場所に動かせて、長押しするとこの画面が開きます。"))

        // 準備（権限）
        header(root, "準備")
        val perms = card(root)
        overlayRow = permRow(perms, "ほかのアプリの上に表示", "キャラを画面に出すために必要です。", "許可する") { openOverlaySettings() }
        micRow = permRow(
            perms, "音に合わせて動く（マイクの権限）",
            "流れている音の大きさと拍を調べて、口パクと揺れを音楽に合わせます。音を調べるだけで、録音や保存はしません。許可しなくても、それらしいリズムで動きます。",
            "許可する",
        ) { ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC) }
        notifyAccessRow = permRow(
            perms, "曲名を表示する（通知へのアクセス）",
            "Spotify・YouTube Music などで再生中の曲名を頭の上に出します。曲名と再生状態だけを使い、通知の中身は読みません。\n" +
                "※ 許可できないときは、「アプリ情報」の右上の︙ →「制限付き設定を許可」を押してから、もう一度試してください（ストア以外から入れたアプリでは必要です）。",
            "設定を開く",
        ) { openNotificationAccess() }
        notifyAccessRow.container.addView(button("アプリ情報を開く", small = true) { openAppInfo() })
        if (Build.VERSION.SDK_INT >= 33) {
            postRow = permRow(
                perms, "通知",
                "新しい版が出たときに、アップデートのお知らせが届きます。キャラが出ているあいだは、通知から「隠す」「しまう」も操作できます。",
                "許可する",
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
            }
        }

        // 一緒に聴くモード
        header(root, "一緒に聴く")
        val listen = card(root)
        listenSwitch = SwitchCompat(this).apply {
            text = "一緒に聴くモード（ほかのアプリの音楽にノる）"
            textSize = 15f
            isChecked = prefs.listen
            setOnCheckedChangeListener { _, on ->
                prefs.listen = on
                MascotService.send(this@MainActivity, MascotService.ACTION_REFRESH)
            }
        }
        listen.addView(listenSwitch)
        listen.addView(note("Spotify・YouTube・Apple Music など、どのアプリで流した曲でも反応します。低音から拍を見つけて左右に揺れ、歌声に合わせて口ずさみます。"))

        // キャラ
        header(root, "キャラ")
        val chars = card(root)
        charText = TextView(this).apply { textSize = 16f }
        chars.addView(charText)
        chars.addView(row(
            button("画像で選ぶ", small = true) { pickCharacterByImage() },
            button("名前で選ぶ", small = true) { pickCharacter() },
        ))
        chars.addView(button("ランダムで選び直す", small = true) { Characters.random(this); charChanged() })
        fixedCheck = CheckBox(this).apply {
            text = "この子に固定する（日付が変わってもこの子のまま）"
            setOnClickListener {
                Characters.setFixed(this@MainActivity, isChecked)
                charChanged()
            }
        }
        chars.addView(fixedCheck)
        dailyButton = button("おまかせ（日替わり）に戻す", small = true) { Characters.backToDaily(this); charChanged() }
        chars.addView(dailyButton)
        chars.addView(note("ふだんは日替わりで「今日の子」が出てきます。デスクトップ版と同じ決め方なので、PC と同じ日には同じ子になります。"))

        // 大きさ
        header(root, "大きさ")
        val size = card(root)
        val sizeLabel = TextView(this)
        size.addView(sizeLabel)
        val bar = SeekBar(this).apply {
            max = SIZE_MAX - SIZE_MIN
            progress = prefs.sizeDp - SIZE_MIN
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    sizeLabel.text = "背の高さ：${p + SIZE_MIN}"
                    if (fromUser) {
                        prefs.sizeDp = p + SIZE_MIN
                        MascotService.send(this@MainActivity, MascotService.ACTION_REFRESH)
                    }
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        sizeLabel.text = "背の高さ：${prefs.sizeDp}"
        size.addView(bar)

        // 曲
        header(root, "曲を歌わせる")
        val songs = card(root)
        songs.addView(note("スマホに入っている曲を選ぶと、キャラが腕を振って歌います（音はこのアプリから流れます）。"))
        songList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        songs.addView(songList)
        stopSongButton = button("歌うのをやめる", small = true) { MascotService.send(this, MascotService.ACTION_STOP_SONG); refreshLater() }
        songs.addView(row(
            button("曲を追加…", small = true) { pickSongs.launch(arrayOf("audio/*")) },
            stopSongButton,
        ))
        songs.addView(note("自分で作った曲、著作権が切れた曲、歌声合成での利用が許可されている曲を使ってください。市販の曲は自分で楽しむだけにして、録画を SNS に上げないでください。"))

        // アップデート
        header(root, "このアプリについて")
        val about = card(root)
        about.addView(TextView(this).apply { text = "バージョン ${BuildConfig.VERSION_NAME}" })
        updateBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        about.addView(updateBox)
        about.addView(row(
            button("新しい版を確かめる", small = true) { checkUpdateNow() },
            button("GitHub のページを開く", small = true) { openUrl(UpdateChecker.REPO_URL) },
        ))

        renderSongs()
        return scroll
    }

    // ---------- 表示の更新 ----------

    private fun refreshLater() = handler.postDelayed({ refreshStatus() }, 300)

    private fun refreshStatus() {
        val running = MascotService.running
        statusText.text = when {
            !running -> "いまは、しまっています"
            MascotService.hidden -> "いまは、隠れています"
            else -> "キャラが出ています"
        }
        showButton.text = if (running) "しまう" else "キャラを出す"

        overlayRow.set(Settings.canDrawOverlays(this))
        micRow.set(MascotService.hasRecordPermission(this))
        notifyAccessRow.set(MascotService.hasNotificationAccess(this))
        postRow?.set(
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )

        val cur = Characters.current(this)
        val fixed = prefs.charMode == "fixed"
        charText.text = (if (fixed) "固定中の子：" else "今日の子：") + cur.menuLabel
        fixedCheck.isChecked = fixed
        dailyButton.isEnabled = Characters.canGoBackToDaily(this)
        stopSongButton.isEnabled = MascotService.playingName != null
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
        }
        val label = TextView(this).apply {
            text = "♪ $name"
            textSize = 15f
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        r.addView(label)
        r.addView(button("歌う", small = true) {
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
        })
        if (removable) {
            r.addView(button("外す", small = true) {
                prefs.songs = prefs.songs.filter { it.uri != uri }
                renderSongs()
            })
        }
        return r
    }

    private fun renderUpdate(info: UpdateChecker.Info?) {
        updateBox.removeAllViews()
        if (info == null || !info.isNewer) return
        updateBox.addView(TextView(this).apply {
            text = "新しい版（${info.version}）があります"
            setTextColor(ACCENT)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, px(6), 0, 0)
        })
        updateBox.addView(button("ダウンロードする", small = true) { openUrl(info.url) })
        updateBox.addView(note("ダウンロードした APK を開くと、上書きで更新されます（設定はそのまま残ります）。"))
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
            append("\n\nダウンロードした APK を開くと、上書きで更新されます（設定はそのまま残ります）。")
        }
        updateDialog = AlertDialog.Builder(this)
            .setTitle("新しい版（${info.version}）があります")
            .setMessage(message)
            .setPositiveButton("ダウンロードする") { _, _ -> openUrl(info.url) }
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

    private fun px(v: Int) = (v * dp).roundToInt()

    private fun header(parent: LinearLayout, text: String) {
        parent.addView(TextView(this).apply {
            this.text = text
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ACCENT)
            setPadding(px(4), px(20), 0, px(6))
        })
    }

    private fun card(parent: LinearLayout): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(12), px(14), px(12))
            background = GradientDrawable().apply {
                cornerRadius = 14 * dp
                setColor(Color.argb(20, 0xE0, 0x70, 0x8A))
            }
        }
        parent.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(8)
        })
        return c
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        alpha = 0.75f
        setPadding(0, px(4), 0, px(4))
    }

    private fun button(text: String, small: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        if (small) textSize = 13f
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for (v in views) addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    private inner class PermRow(val container: LinearLayout, val state: TextView, val action: Button) {
        fun set(ok: Boolean) {
            state.text = if (ok) "✓ 許可されています" else "まだ許可されていません"
            state.setTextColor(if (ok) Color.rgb(0x3a, 0x9a, 0x5c) else Color.rgb(0xc0, 0x60, 0x40))
            action.visibility = if (ok) View.GONE else View.VISIBLE
        }
    }

    private fun permRow(parent: LinearLayout, title: String, desc: String, actionText: String, onClick: () -> Unit): PermRow {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(6), 0, px(10))
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
        })
        val state = TextView(this).apply { textSize = 13f }
        box.addView(state)
        box.addView(note(desc))
        val action = button(actionText, small = true, onClick = onClick)
        box.addView(action)
        parent.addView(box)
        return PermRow(box, state, action)
    }
}

private const val RANDOM_LABEL = "ランダム（すべての子から）"
private const val SIZE_MIN = 90
private const val SIZE_MAX = 260
