package com.slifecore.mascot

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.app.ActivityOptions
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/**
 * キャラをほかのアプリの上に出し続ける常駐サービス。
 * 音の解析（一緒に聴くモード・自分の曲）と、通知の操作ボタンもここで持つ。
 */
class MascotService : Service(), MascotView.Host, Life.Host {

    companion object {
        private const val TAG = "MascotService"
        private const val CHANNEL = "mascot"
        private const val NOTIFY_ID = 1

        const val ACTION_SHOW = "com.slifecore.mascot.SHOW"
        const val ACTION_QUIT = "com.slifecore.mascot.QUIT"
        const val ACTION_TOGGLE_HIDE = "com.slifecore.mascot.TOGGLE_HIDE"
        const val ACTION_REFRESH = "com.slifecore.mascot.REFRESH"
        const val ACTION_PLAY = "com.slifecore.mascot.PLAY"
        const val ACTION_STOP_SONG = "com.slifecore.mascot.STOP_SONG"
        const val ACTION_RESET_POSITION = "com.slifecore.mascot.RESET_POSITION"
        /** 撮影画面を開いているあいだだけ、画面の上のキャラを引っこめる（「隠す」の設定は変えない） */
        const val ACTION_TEMP_HIDE = "com.slifecore.mascot.TEMP_HIDE"
        const val ACTION_TEMP_SHOW = "com.slifecore.mascot.TEMP_SHOW"
        /** アップデートのあとなどに、前と同じ様子（出す・隠す）に戻す */
        const val ACTION_RESTORE = "com.slifecore.mascot.RESTORE"
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"

        /** 出ているかどうか（設定画面の表示用） */
        @Volatile var running = false
            private set
        @Volatile var hidden = false
            private set
        @Volatile var playingName: String? = null
            private set

        /** 出す（すでに出ていれば、設定を読み直す） */
        fun show(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, MascotService::class.java).setAction(ACTION_SHOW))
        }

        /**
         * 前に出していたなら、同じ様子で出しなおす（アップデートのあと・アプリを開いたとき）。
         * 「しまう」でしまっていたときは何もしない。
         */
        fun restoreIfWanted(context: Context) {
            if (running || !Prefs(context).wantShown || !Settings.canDrawOverlays(context)) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, MascotService::class.java).setAction(ACTION_RESTORE))
            } catch (e: Exception) {
                // 裏からは始められないとき（Android の制限）。次にアプリを開いたときに出しなおす
                Log.w(TAG, "restore", e)
            }
        }

        /** 出ているときだけ命令を送る */
        fun send(context: Context, action: String, extras: Intent.() -> Unit = {}) {
            if (!running) return
            val i = Intent(context, MascotService::class.java).setAction(action)
            i.extras()
            try {
                context.startService(i)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "send $action", e)
            }
        }

        /** いま動いている常駐（通知を知らせるときに、MediaListener から使う） */
        @Volatile var instance: MascotService? = null
            private set

        fun hasRecordPermission(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun hasNotificationAccess(context: Context) =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var audio: AudioManager
    private lateinit var prefs: Prefs
    private var view: MascotView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var attached = false

    // 自分の曲
    private var player: MediaPlayer? = null
    private var songAnalyzer: Analyzer? = null
    private var focusRequest: AudioFocusRequest? = null

    // 一緒に聴くモード
    private var listenAnalyzer: Analyzer? = null
    private var listenTriedAt = 0L
    private var nowTitle: String? = null
    private var nowArtist: String? = null
    private var groovingUntil = 0L
    /** 最後に音楽が流れていたアプリ（「音楽のアプリを開く」で使う） */
    private var lastMediaPackage: String? = null
    private var screenOn = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        prefs = Prefs(this)
        createChannel()
        UpdateJobService.schedule(this)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            // ホームボタン・アプリ切り替えボタンを押したとき（動画アプリから抜けた合図に使う）
            @Suppress("DEPRECATION")
            addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        }
        lastOrientation = resources.configuration.orientation
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        life = Life(this, this)
        life.start()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // intent が null：Android に止められたあと、自動で再開したとき（START_STICKY）
        val restarted = intent == null
        val action = intent?.action ?: ACTION_RESTORE
        if (restarted && !prefs.wantShown) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            if (!restarted) promote() // startForegroundService から呼ばれたときは、常駐を始めてから止める
            Toast.makeText(this, "「ほかのアプリの上に表示」を許可してください", Toast.LENGTH_LONG).show()
            quit()
            return START_NOT_STICKY
        }
        if (action == ACTION_QUIT) {
            prefs.wantShown = false
            quit()
            return START_NOT_STICKY
        }
        val wasRunning = running
        running = true
        if (action == ACTION_RESTORE && !wasRunning) {
            // 前に隠していたなら、隠したまま始める
            hidden = prefs.hiddenSaved
        }
        // 先にキャラのウィンドウを出してから常駐を始める
        // （Android 15 以降は、見えているウィンドウがあるときだけ、裏から常駐を始められるため）
        ensureView()
        promote()
        when (action) {
            ACTION_TOGGLE_HIDE -> setHidden(!hidden)
            ACTION_PLAY -> {
                setHidden(false)
                val uri = intent?.getStringExtra(EXTRA_URI)
                playSong(uri?.let { Uri.parse(it) }, intent?.getStringExtra(EXTRA_NAME) ?: "曲")
            }
            ACTION_STOP_SONG -> stopSong()
            ACTION_TEMP_HIDE -> {
                tempHidden = true
                removeView()
            }
            ACTION_TEMP_SHOW -> {
                tempHidden = false
                if (!hidden) attachView()
            }
            ACTION_RESET_POSITION -> {
                prefs.posX = -1
                prefs.posY = -1
                setHidden(false)
                applyLayout(resetPosition = true)
            }
            ACTION_SHOW -> {
                prefs.wantShown = true
                if (wasRunning && attached) view?.surprise()
                setHidden(false)
            }
        }
        refresh()
        startPolling()
        updateNotification()
        // Android に止められても、自動で再開する
        return START_STICKY
    }

    /** 最近使ったアプリの一覧から消されたとき（「すべて消去」など） */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // 機種によっては、このあとアプリごと止められるので、少しあとに出しなおす予約を入れておく
        if (prefs.wantShown) RestoreJobService.schedule(this)
    }

    override fun onDestroy() {
        instance = null
        life.stop()
        running = false
        handler.removeCallbacksAndMessages(null)
        stopSong()
        releaseListen()
        removeView()
        try {
            unregisterReceiver(screenReceiver)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "unregister", e)
        }
        MusicState.grooving = false
        MusicState.singing = false
        MusicState.label = null
        super.onDestroy()
    }

    private fun quit() {
        running = false
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            Log.w(TAG, "stopForeground", e)
        }
        stopSelf()
    }

    // ---------- 常駐の通知 ----------

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL, "マスコット", NotificationManager.IMPORTANCE_LOW).apply {
            description = "キャラが出ているあいだ表示されます"
            setShowBadge(false)
        }
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
    }

    private fun servicePending(action: String, code: Int): PendingIntent =
        PendingIntent.getService(
            this, code, Intent(this, MascotService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val name = view?.currentKey?.let { Characters.find(this, it)?.label } ?: ""
        val text = when {
            playingName != null -> "♪ $playingName を歌っています"
            hidden -> "いまは隠れています"
            else -> "$name が出ています"
        }
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_note)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, if (hidden) "出す" else "隠す", servicePending(ACTION_TOGGLE_HIDE, 1))
        if (playingName != null) b.addAction(0, "歌うのをやめる", servicePending(ACTION_STOP_SONG, 3))
        b.addAction(0, "しまう", servicePending(ACTION_QUIT, 2))
        return b.build()
    }

    /** 常駐を始める。マイクの権限があれば、音を調べるための種類も付ける（Android 14 以降で必要） */
    private fun promote() {
        try {
            promoteInner()
        } catch (e: Exception) {
            // 裏から常駐を始められなかった（Android の制限）。キャラは出たまま、次にアプリを開いたときに常駐しなおす
            Log.w(TAG, "promote", e)
        }
    }

    private fun promoteInner() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            val base = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            val withMic = if (hasRecordPermission(this)) base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else base
            try {
                ServiceCompat.startForeground(this, NOTIFY_ID, n, withMic)
            } catch (e: Exception) {
                // アプリが裏にいるときはマイクの種類を付けられない。付けずに続ける
                Log.w(TAG, "startForeground(mic)", e)
                ServiceCompat.startForeground(this, NOTIFY_ID, n, base)
            }
        } else {
            startForeground(NOTIFY_ID, n)
        }
    }

    private fun updateNotification() {
        if (!running) return
        try {
            NotificationManagerCompat.from(this).notify(NOTIFY_ID, buildNotification())
        } catch (e: SecurityException) {
            // 通知の権限がなくても、常駐そのものは動く
        }
    }

    // ---------- キャラのウィンドウ ----------

    private fun ensureView() {
        if (view != null) return
        val v = MascotView(this, this)
        view = v
        val info = Characters.current(this)
        v.setCharacter(info, Characters.loadVisual(this, info))
        v.setCharHeight(prefs.sizeDp * resources.displayMetrics.density)
        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        lp = WindowManager.LayoutParams(
            v.desiredWidth(), v.desiredHeight(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "Mascot"
        }
        applyLayout(resetPosition = prefs.posX < 0)
        if (!hidden) attachView()
    }

    /** 撮影画面を開いているあいだ（ACTION_TEMP_HIDE〜ACTION_TEMP_SHOW） */
    private var tempHidden = false

    private fun attachView() {
        val v = view ?: return
        val p = lp ?: return
        if (attached || tempHidden) return
        try {
            wm.addView(v, p)
            attached = true
            if (screenOn) v.start()
        } catch (e: Exception) {
            Log.e(TAG, "addView", e)
            Toast.makeText(this, "キャラを出せませんでした", Toast.LENGTH_SHORT).show()
        }
    }

    private fun removeView() {
        val v = view ?: return
        v.stop()
        if (attached) {
            try {
                wm.removeView(v)
            } catch (e: Exception) {
                Log.w(TAG, "removeView", e)
            }
            attached = false
        }
    }

    private fun setHidden(h: Boolean) {
        if (hidden == h) return
        hidden = h
        prefs.hiddenSaved = h
        if (h) removeView() else attachView()
        updateNotification()
    }

    private fun screenSize(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    /** 大きさと位置をウィンドウに反映する。位置は画面からはみ出さないようにする */
    private fun applyLayout(resetPosition: Boolean = false) {
        val v = view ?: return
        val p = lp ?: return
        p.width = v.desiredWidth()
        p.height = v.desiredHeight()
        val (sw, sh) = screenSize()
        if (resetPosition) {
            // 右下（ナビゲーションバーの少し上）
            val d = resources.displayMetrics.density
            p.x = sw - p.width - (8 * d).roundToInt()
            p.y = sh - p.height - (72 * d).roundToInt()
        } else {
            p.x = prefs.posX
            p.y = prefs.posY
        }
        clampPosition(p, sw, sh)
        if (attached) {
            try {
                wm.updateViewLayout(v, p)
            } catch (e: Exception) {
                Log.w(TAG, "updateViewLayout", e)
            }
        }
        prefs.posX = p.x
        prefs.posY = p.y
    }

    private fun clampPosition(p: WindowManager.LayoutParams, sw: Int, sh: Int) {
        // 半分くらいまでは画面の外に出してもよい（端に寄せて置けるように）
        p.x = p.x.coerceIn(-p.width / 2, sw - p.width / 2)
        p.y = p.y.coerceIn(0, sh - p.height / 3)
    }

    override fun windowX(): Int = lp?.x ?: 0
    override fun windowY(): Int = lp?.y ?: 0

    override fun moveWindow(x: Int, y: Int) {
        val v = view ?: return
        val p = lp ?: return
        p.x = x
        p.y = y
        val (sw, sh) = screenSize()
        clampPosition(p, sw, sh)
        if (attached) wm.updateViewLayout(v, p)
    }

    override fun dragEnded() {
        val p = lp ?: return
        prefs.posX = p.x
        prefs.posY = p.y
    }

    // ---------- ダブルタップ・長押し ----------

    private fun actionFor(g: Gesture) = when (g) {
        Gesture.DOUBLE_TAP -> prefs.doubleTapAction
        Gesture.LONG_PRESS -> prefs.longPressAction
    }

    override fun hasAction(g: Gesture) = actionFor(g) != GestureAction.NONE

    override fun onGesture(g: Gesture) {
        when (actionFor(g)) {
            GestureAction.NONE -> {}
            GestureAction.SETTINGS -> openSettings()
            GestureAction.PLAY_PAUSE -> playPause()
            GestureAction.NEXT -> skip(next = true)
            GestureAction.PREV -> skip(next = false)
            GestureAction.OPEN_PLAYER -> openPlayer()
            GestureAction.RANDOM -> {
                Characters.random(this)
                refresh()
            }
            GestureAction.CAMERA -> {
                try {
                    startActivity(Intent(this, CameraActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    Log.w(TAG, "camera", e)
                }
            }
            GestureAction.HIDE -> {
                setHidden(true)
                Toast.makeText(this, "通知の「出す」で、また出てきます", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** いま操作する相手の音楽アプリ（通知へのアクセスがあるときだけ分かる） */
    private fun mediaController(): MediaController? {
        if (!hasNotificationAccess(this)) return null
        return try {
            val msm = getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
            val list = msm.getActiveSessions(ComponentName(this, MediaListener::class.java)).filter { it.packageName != packageName }
            list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: list.firstOrNull { it.packageName == lastMediaPackage }
                ?: list.firstOrNull()
        } catch (e: SecurityException) {
            null
        }
    }

    /** 再生ボタン・次へボタンを押したことにする（通知へのアクセスがなくても、最後に使った音楽アプリに届く） */
    private fun mediaKey(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun playPause() {
        // 自分の曲を歌っているときは、その曲を止めたり続けたりする
        val mp = player
        if (mp != null) {
            try {
                if (mp.isPlaying) {
                    mp.pause()
                    MusicState.singing = false
                    MusicState.clearAudio()
                } else {
                    mp.start()
                    MusicState.singing = true
                    MusicState.live = songAnalyzer != null
                    MusicState.label = playingName?.let { "♪ $it" }
                }
                updateNotification()
            } catch (e: IllegalStateException) {
                Log.w(TAG, "playPause", e)
            }
            return
        }
        val c = mediaController()
        if (c != null) {
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
        } else {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    private fun skip(next: Boolean) {
        if (player != null) {
            // 自分の曲は1曲ずつなので、「次へ」「前へ」は歌うのをやめる
            stopSong()
            return
        }
        val c = mediaController()
        when {
            c != null && next -> c.transportControls.skipToNext()
            c != null -> c.transportControls.skipToPrevious()
            else -> mediaKey(if (next) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
    }

    /** 流れている（さっきまで流れていた）音楽のアプリを開く */
    private fun openPlayer() {
        if (!hasNotificationAccess(this)) {
            Toast.makeText(this, "設定画面の「曲名を表示する（通知へのアクセス）」を許可すると使えます", Toast.LENGTH_LONG).show()
            return
        }
        val c = mediaController()
        val pi = c?.sessionActivity
        if (pi != null) {
            try {
                val opts = if (Build.VERSION.SDK_INT >= 34) {
                    @Suppress("DEPRECATION")
                    ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                        .toBundle()
                } else {
                    null
                }
                pi.send(this, 0, null, null, null, null, opts)
                return
            } catch (e: Exception) {
                Log.w(TAG, "sessionActivity", e)
            }
        }
        val pkg = c?.packageName ?: lastMediaPackage
        val launch = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
        if (launch == null) {
            Toast.makeText(this, "いま流れている音楽が見つかりませんでした", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.w(TAG, "openPlayer", e)
        }
    }

    // ---------- 暮らしの動き（Life） ----------

    private lateinit var life: Life

    /** いま出しているキャラを読んだときの、マイキャラの revision */
    private var shownRevision = -1

    override val mascotView: MascotView? get() = view

    override fun isShowing() = attached && !hidden

    override fun sendIntent(pi: PendingIntent) {
        try {
            pi.send(this, 0, null, null, null, null, Life.backgroundStartOptions())
        } catch (e: Exception) {
            Log.w(TAG, "sendIntent", e)
        }
    }

    override fun onWokeUp() = life.onWokeUp()

    /** 通知が届いた（MediaListener から。通知を知らせるモードのときだけ知らせる） */
    fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification, appName: String, messenger: Boolean) {
        if (!running) return
        life.onNotification(sbn, appName, messenger)
    }

    override fun openUpdate() {
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_SHOW_UPDATE, true)
        try {
            startActivity(i)
        } catch (e: Exception) {
            Log.w(TAG, "openUpdate", e)
        }
    }

    private fun openSettings() {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(i)
        } catch (e: Exception) {
            Log.w(TAG, "openSettings", e)
        }
    }

    /** 設定画面での変更（キャラ・大きさ・一緒に聴くモード）を反映する */
    private fun refresh() {
        val v = view ?: return
        val info = Characters.current(this)
        if (v.currentKey != info.key || shownRevision != CustomCharacters.revision) {
            // キャラが替わったとき・マイキャラを直したとき（目と口の位置など）は読みなおす
            shownRevision = CustomCharacters.revision
            v.setCharacter(info, Characters.loadVisual(this, info))
        }
        v.setCharHeight(prefs.sizeDp * resources.displayMetrics.density)
        applyLayout()
        updateListen()
        updateNotification()
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            @Suppress("DEPRECATION")
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON -> {
                    screenOn = intent.action == Intent.ACTION_SCREEN_ON
                    life.onScreen(screenOn)
                    val v = view ?: return
                    if (screenOn && attached) v.start() else v.stop()
                    if (screenOn) scheduleReattach()
                }
                Intent.ACTION_USER_PRESENT -> scheduleReattach()
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> {
                    val reason = intent.getStringExtra("reason")
                    if (reason == "homekey" || reason == "recentapps" || reason == null) scheduleReattach()
                }
            }
        }
    }

    // ---------- 動画アプリなどから戻ったときの「置きなおし」 ----------
    // U-NEXT などの動画アプリは、再生中にほかのアプリの重ね表示（このキャラ）を隠すことがある。
    // ホームボタンで抜けたときに、Android がキャラを隠したまま戻さない端末があるため、
    // 「ホームボタン」「画面の向きが変わった」「画面がついた・ロックを外した」を合図に、
    // キャラのウィンドウを置きなおして、ふたたび表示させる。

    private var lastOrientation = 0

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation != lastOrientation) {
            lastOrientation = newConfig.orientation
            // 横向きの全画面動画から、縦向きのホーム画面に戻ったときなど
            scheduleReattach()
        }
    }

    private val reattachRunnable = Runnable { reattach() }

    /** 少し待ってから置きなおす（画面の切り替えが終わるのを待つ。念のため 2 回） */
    private fun scheduleReattach() {
        if (!attached || hidden) return
        handler.removeCallbacks(reattachRunnable)
        handler.postDelayed(reattachRunnable, 400)
        handler.postDelayed(reattachRunnable, 1500)
    }

    private fun reattach() {
        val v = view ?: return
        if (!attached || hidden || !running) return
        try {
            wm.removeViewImmediate(v)
        } catch (e: Exception) {
            Log.w(TAG, "reattach remove", e)
        }
        attached = false
        attachView()
    }

    // ---------- 1 秒ごとの見回り（日付が変わったか・音楽が流れているか） ----------

    private var polling = false
    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            updateListen()
            val v = view
            if (v != null) {
                val info = Characters.current(this@MascotService)
                if (v.currentKey != info.key) {
                    // 起動したまま日付が変わったら、次の子に交代
                    v.setCharacter(info, Characters.loadVisual(this@MascotService, info))
                    applyLayout()
                    updateNotification()
                }
            }
            maybeCheckUpdate()
            view?.setUpdateBadge(UpdateChecker.known?.isNewer == true)
            life.tick()
            handler.postDelayed(this, 1000)
        }
    }

    /**
     * キャラが出ているあいだ、毎時 00 分に新しい版を確かめる（最初は出してから 30 秒後）。
     * 時刻は時計（currentTimeMillis）で見るので、スマホが眠っていて 00 分を過ぎたときは、起きたときに確かめる。
     */
    private var nextUpdateCheck = System.currentTimeMillis() + 30_000

    private fun maybeCheckUpdate() {
        val now = System.currentTimeMillis()
        if (now < nextUpdateCheck) return
        nextUpdateCheck = nextTopOfHour(now)
        UpdateChecker.check(this, force = true) { info -> UpdateChecker.notifyIfNeeded(this, info) }
    }

    /** now より後の、いちばん近い「〇時 00 分」 */
    private fun nextTopOfHour(now: Long): Long {
        val c = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            add(java.util.Calendar.HOUR_OF_DAY, 1)
        }
        return c.timeInMillis
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        handler.post(poll)
    }

    // ---------- 一緒に聴くモード ----------

    private fun updateListen() {
        val on = prefs.listen
        val now = SystemClock.uptimeMillis()
        if (!on || !screenOn) {
            releaseListen()
        } else if (listenAnalyzer == null && hasRecordPermission(this) && now - listenTriedAt > 10000) {
            // 端末全体の音（session 0）を調べる。作れない端末では、それらしいリズムで動く
            listenTriedAt = now
            listenAnalyzer = Analyzer.tryCreate(0) { f -> onListenFrame(f) }
        }

        // 再生中の曲（通知へのアクセスがあれば曲名も分かる）
        var sessionPlaying = false
        nowTitle = null
        nowArtist = null
        if (on && hasNotificationAccess(this)) {
            try {
                val msm = getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
                val list = msm.getActiveSessions(ComponentName(this, MediaListener::class.java))
                val c = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING && it.packageName != packageName }
                if (c != null) {
                    sessionPlaying = true
                    lastMediaPackage = c.packageName
                    val md = c.metadata
                    nowTitle = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
                    nowArtist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                        ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "getActiveSessions", e)
            }
        }
        val musicActive = player == null && audio.isMusicActive
        val loud = now - MusicState.lastLoudAt < 1500
        if (on && !MusicState.singing && (sessionPlaying || musicActive || loud)) groovingUntil = now + 1500
        MusicState.grooving = on && !MusicState.singing && now < groovingUntil
        if (!MusicState.singing) {
            MusicState.live = listenAnalyzer != null && now - MusicState.lastLoudAt < 3000
            MusicState.label = if (MusicState.grooving && !nowTitle.isNullOrBlank()) {
                "♪ " + nowTitle + (if (!nowArtist.isNullOrBlank()) " / $nowArtist" else "")
            } else {
                null
            }
        }
    }

    private fun onListenFrame(f: AudioMeter.Frame) {
        if (MusicState.singing) return
        publish(f)
    }

    private fun publish(f: AudioMeter.Frame) {
        MusicState.rms = f.rms
        MusicState.level = f.level
        MusicState.voice = f.voice
        if (f.beat) MusicState.beatCount++
        if (f.rms > 0.01f) MusicState.lastLoudAt = SystemClock.uptimeMillis()
    }

    private fun releaseListen() {
        listenAnalyzer?.release()
        listenAnalyzer = null
        if (!MusicState.singing) {
            MusicState.grooving = false
            MusicState.live = false
            MusicState.label = null
            MusicState.clearAudio()
        }
    }

    // ---------- 自分の曲を歌う ----------

    /** uri が null ならテスト用ハミング */
    private fun playSong(uri: Uri?, name: String) {
        stopSong()
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            if (uri == null) {
                resources.openRawResourceFd(R.raw.test_humming).use { afd ->
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            } else {
                mp.setDataSource(this, uri)
            }
            mp.setOnPreparedListener {
                if (player !== it) return@setOnPreparedListener
                requestFocus()
                it.start()
                playingName = name
                MusicState.singing = true
                MusicState.grooving = false
                MusicState.label = "♪ $name"
                if (hasRecordPermission(this)) {
                    songAnalyzer = Analyzer.tryCreate(it.audioSessionId) { f -> publish(f) }
                }
                MusicState.live = songAnalyzer != null
                updateNotification()
            }
            mp.setOnCompletionListener { stopSong() }
            mp.setOnErrorListener { _, _, _ ->
                Toast.makeText(this, "曲を再生できませんでした", Toast.LENGTH_SHORT).show()
                stopSong()
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "playSong", e)
            Toast.makeText(this, "曲を開けませんでした（ファイルが移動したかもしれません）", Toast.LENGTH_LONG).show()
            stopSong()
        }
    }

    private fun stopSong() {
        songAnalyzer?.release()
        songAnalyzer = null
        player?.let {
            try {
                it.stop()
            } catch (e: IllegalStateException) {
                // 準備中に止めたとき
            }
            it.release()
        }
        player = null
        abandonFocus()
        val was = playingName != null
        playingName = null
        MusicState.singing = false
        MusicState.live = false
        MusicState.label = null
        MusicState.clearAudio()
        if (was) updateNotification()
    }

    private fun requestFocus() {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            .setOnAudioFocusChangeListener { change ->
                // ほかのアプリが再生を始めたら、こちらは歌うのをやめる
                if (change == AudioManager.AUDIOFOCUS_LOSS) handler.post { stopSong() }
            }
            .build()
        focusRequest = req
        audio.requestAudioFocus(req)
    }

    private fun abandonFocus() {
        focusRequest?.let { audio.abandonAudioFocusRequest(it) }
        focusRequest = null
    }
}
