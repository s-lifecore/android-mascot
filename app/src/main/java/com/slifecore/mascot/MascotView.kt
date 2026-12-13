package com.slifecore.mascot

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * キャラを描いて動かす View。デスクトップ版 renderer.js の立ち絵の部分を Android に移したもの。
 * 立ち絵（PNG）を描き、その上にまぶたと口を描き足して、まばたき・口パクをさせる。
 */
@SuppressLint("ViewConstructor")
class MascotView(context: Context, private val host: Host) : View(context) {

    interface Host {
        /** いまのウィンドウの左上（px） */
        fun windowX(): Int
        fun windowY(): Int
        fun moveWindow(x: Int, y: Int)
        fun dragEnded()
        /** ダブルタップ・長押しに動きが割り当てられているか */
        fun hasAction(g: Gesture): Boolean
        fun onGesture(g: Gesture)
        /** 「！」をタップしたとき：アップデートのお知らせを開く */
        fun openUpdate()
        /** 寝ているところをタップで起こされたとき */
        fun onWokeUp()
    }

    /** 暮らしの様子（時間・電池に合わせて、MascotService が決める） */
    enum class Mood { NORMAL, SLEEPY, ASLEEP, TIRED }

    var mood = Mood.NORMAL

    /** 最後にさわられた（か、音楽にノっていた）ときから、どれだけたったか */
    fun idleMs(): Long = now() - lastActive

    private class Loaded(val info: CharacterInfo, val bmp: Bitmap, val skin: Int?, val visual: CharacterVisual)

    private var cur: Loaded? = null

    /** キャラの背の高さ（px） */
    var charHeightPx = 400f
        private set

    private val density = resources.displayMetrics.density

    // ---------- バネ：目標値に、少し遅れて・行き過ぎながら近づく（動きを人間っぽくする要） ----------
    private class Spring {
        var x = 0f
        var v = 0f
        fun step(target: Float, k: Float, damping: Float): Float {
            v += (target - x) * k
            v *= damping
            x += v
            return x
        }
    }

    private val pose = Spring() // 0=待機 1=歌っている
    private val sway = Spring()
    private val mouth = Spring()
    private val happy = Spring()
    private val hopS = Spring().also { it.x = 1f }
    private val lean = Spring()
    private val kick = Spring() // 拍で跳ねる力

    private var swayDir = 1f
    private var seenBeat = 0
    private var nextBlink = now() + 1500
    private var blinkStart = -1L
    private var doubleBlink = false
    private var hopUntil = 0L
    private var nextFidget = now() + 15000
    private var fidgetTarget = 0f
    private var fidgetUntil = 0L
    private var musicUntil = 0L
    private var lastActive = now()

    // 待機中の表情（にっこり・ウインク・鼻歌・あくび）
    private enum class ExprType { SMILE, WINK, HUM, YAWN, SURPRISE }
    private class Expr(val type: ExprType, val start: Long, val end: Long)
    private var expr: Expr? = null
    private var nextExpr = now() + 6000

    // それらしいリズム（本物の音のデータが取れないとき）
    private var fakeNextBeat = 0L

    // 口ずさみ：「ふんふん〜」とフレーズを口ずさみ、ひと息ついてまた口ずさむ
    private var humOnUntil = 0L
    private var humRestUntil = 0L
    private var humPhrase = false
    private var syll = 0f // いまの1音の口の開き（拍で開いて、すぐ閉じていく）
    private var nextSyll = Long.MAX_VALUE
    private var lastBeatAt = 0L
    private var beatGap = 536f // 拍の間隔（ms）。届いた拍からならして求める

    // 描画に使う値（毎フレーム計算する）
    private var dBounce = 0f
    private var dSway = 0f
    private var dSx = 1f
    private var dSy = 1f
    private var dHopY = 0f
    private var dEyeL = 0f
    private var dEyeR = 0f
    private var dHappy = false
    private var dMouth = 0f
    private var dRound = false

    private fun now() = SystemClock.uptimeMillis()

    // ---------- キャラ ----------

    fun setCharacter(info: CharacterInfo, visual: CharacterVisual) {
        val bmp = visual.base
        // 前の子の動く画像は止める
        (cur?.visual?.anim as? android.graphics.drawable.Animatable)?.stop()
        cur?.visual?.anim?.callback = null
        // 動く画像は、ずっとくり返して動かす（コマが進んだら、この View を描きなおす）
        visual.anim?.let { d ->
            d.setBounds(0, 0, bmp.width, bmp.height)
            d.callback = this
            (d as? android.graphics.drawable.Animatable)?.start()
        }
        // まぶたを塗る肌の色は、両目のあいだの色を取る
        val skin = info.skin ?: info.eyes?.let { e ->
            val sx = ((e[0].x + e[1].x) / 2).roundToInt().coerceIn(0, bmp.width - 1)
            val sy = ((e[0].y + e[1].y) / 2).roundToInt().coerceIn(0, bmp.height - 1)
            bmp.getPixel(sx, sy) or (0xFF shl 24)
        }
        val first = cur == null
        cur = Loaded(info, bmp, skin, visual)
        if (!first) hop()
        invalidate()
    }

    val currentKey: String? get() = cur?.info?.key

    fun setCharHeight(px: Float) {
        charHeightPx = px
        invalidate()
    }

    /** ウィンドウの大きさ（キャラ＋上の余白（音符・曲名）＋足元） */
    fun desiredWidth(): Int {
        val c = cur ?: return (charHeightPx * 0.9f).roundToInt()
        val charW = charHeightPx * c.bmp.width / c.bmp.height
        return max(charW * 1.5f, charHeightPx * 0.95f).roundToInt()
    }

    fun desiredHeight(): Int = (charHeightPx * (1f + TOP_ROOM + FOOT_ROOM)).roundToInt()

    fun hop() {
        hopUntil = now() + 380
    }

    // ---------- 毎フレームの動き ----------

    private var running = false
    private var lastFrame = 0L
    private var lastDraw = 0L
    private var acc = 0f

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            Choreographer.getInstance().postFrameCallback(this)
            onFrame()
        }
    }

    fun start() {
        if (running) return
        running = true
        lastFrame = now()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    /** 動く画像のコマが進んだとき、描きなおしてよいことにする */
    override fun verifyDrawable(who: android.graphics.drawable.Drawable): Boolean =
        who === cur?.visual?.anim || super.verifyDrawable(who)

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    private fun onFrame() {
        val t0 = now()
        val dt = min(0.1f, (t0 - lastFrame) / 1000f)
        lastFrame = t0
        // 動きの計算は 1 秒に 60 回で固定する（画面が 120Hz でも動きの速さが変わらないように）
        acc += dt
        var steps = 0
        while (acc >= STEP && steps < 6) {
            physics(t0)
            acc -= STEP
            steps++
        }
        if (steps == 6) acc = 0f
        val music = MusicState.singing || isGrooving(t0)
        updateNotes(t0, dt, music, sleeping = !music && mood == Mood.ASLEEP)
        // 待機中は 1 秒に 30 回だけ描く（電池のため）
        val active = music || t0 < hopUntil + 400 || notes.isNotEmpty() ||
            MusicState.label != null || isSpeaking() // 曲名・吹き出しを流しているあいだもなめらかに
        val interval = if (active) 15 else 32
        if (t0 - lastDraw >= interval) {
            lastDraw = t0
            invalidate()
        }
    }

    private fun isGrooving(t: Long) = !MusicState.singing && t < musicUntil

    private fun physics(nowMs: Long) {
        val t = nowMs / 1000f
        val singing = MusicState.singing
        if (MusicState.grooving) musicUntil = nowMs + 1500
        val grooving = isGrooving(nowMs)
        val live = MusicState.live

        // 音の様子：本物のデータがあればそれ、なければそれらしいリズム
        var level: Float
        var voice: Float
        var beat = false
        if ((singing || grooving) && live) {
            level = MusicState.level
            voice = MusicState.voice
            val bc = MusicState.beatCount
            if (bc != seenBeat) {
                seenBeat = bc
                beat = true
            }
        } else if (singing || grooving) {
            // 1 分に 112 拍くらいで揺れる（口は下の「口ずさみ」で動かす）
            if (nowMs >= fakeNextBeat) {
                beat = true
                fakeNextBeat = nowMs + 536
            }
            voice = 0f
            level = 0.45f
            seenBeat = MusicState.beatCount
        } else {
            level = 0f
            voice = 0f
            seenBeat = MusicState.beatCount
        }

        // 拍が来たら、跳ねる力を足して、揺れる向きを反対にする
        if (beat) {
            kick.v += 0.9f
            swayDir = -swayDir
        }
        val k = max(0f, kick.step(0f, 0.18f, 0.7f))

        // 拍の間隔をおぼえる（口ずさむテンポを曲に合わせるため）
        if (beat) {
            val gap = (nowMs - lastBeatAt).toFloat()
            if (lastBeatAt > 0 && gap in 250f..1200f) beatGap = lerp(beatGap, gap, 0.3f)
            lastBeatAt = nowMs
        }
        val hum = humming(nowMs, beat, grooving || (singing && !live))

        val p = pose.step(if (singing) 1f else if (grooving) 0.7f else 0f, 0.05f, 0.8f)
        val calm = !singing && !grooving
        val m = if (calm) mood else Mood.NORMAL
        // 寝ているとき・疲れているときは、ゆっくり大きく息をする
        val breathSpeed = when (m) {
            Mood.ASLEEP -> 0.9f
            Mood.TIRED -> 1.1f
            else -> lerp(1.5f, 2.6f, p)
        }
        val breath = sin(t * breathSpeed) * (if (m == Mood.ASLEEP) 2.2f else 1f)

        // たまに体を少し傾ける（待機中の「くせ」）
        if (!singing && !grooving && m != Mood.ASLEEP && nowMs > nextFidget) {
            fidgetTarget = (if (Random.nextBoolean()) -1f else 1f) * (1.5f + Random.nextFloat() * 1.5f)
            fidgetUntil = nowMs + 1200 + Random.nextLong(1200)
            nextFidget = nowMs + 12000 + Random.nextLong(20000)
        }
        val ln = lean.step(if (nowMs < fidgetUntil) fidgetTarget else 0f, 0.03f, 0.85f)

        // 揺れ：待機中はほんの少し。歌うときは一定のリズム＋拍、聴いているときは拍に合わせて左右に
        val beatWave = if (singing) max(0f, sin(t * 4.4f)) else 0f
        val swayMusic = if (singing) sin(t * 2.2f) * 2.6f else swayDir * 2.2f
        // 寝ているときは、こっくりこっくり首をかしげる
        val nod = if (m == Mood.ASLEEP) 2.5f + sin(t * 0.45f) * 1.5f else 0f
        val swayTarget = lerp(sin(t * 0.8f) * 0.6f, swayMusic, p) + ln + nod
        dSway = sway.step(swayTarget, 0.06f, 0.8f)

        val kSize = charHeightPx / 380f

        // ジャンプ（タップ・キャラ切替）
        var hopY = 0f
        if (nowMs < hopUntil) {
            val e = 1f - (hopUntil - nowMs) / 380f
            hopY = sin(e * PI.toFloat()) * 16f * kSize
        }
        val hs = hopS.step(if (nowMs < hopUntil) 0f else 1f, 0.2f, 0.6f) // 着地でつぶれて戻る
        val land = (1f - clamp(hs, 0f, 1.2f)) * 0.06f
        dHopY = hopY

        dBounce = (p * beatWave * 4f + p * k * 6f) * kSize + hopY
        val squash = p * (beatWave + k * 0.8f)
        dSx = 1f - breath * 0.004f + land * 0.6f + squash * 0.01f
        dSy = 1f + breath * 0.008f - land - squash * 0.015f - (if (m == Mood.TIRED) 0.015f else 0f) // 疲れていると少ししょんぼり

        // 待機中の表情（曲が流れているあいだはお休み）
        if (singing || grooving) {
            lastActive = nowMs
            if (expr != null && expr!!.type != ExprType.SMILE) expr = null
        } else if (m == Mood.ASLEEP) {
            expr = null // 寝ているあいだは表情を変えない
        } else {
            pickIdleExpr(nowMs)
        }
        val ex = exprState(nowMs)

        // 目：まばたき＋にっこり目（歌っていて気持ちよさそうなとき・待機中の笑顔）
        val enjoying = ((singing || grooving) && level > 0.25f && sin(t * 0.8f) > (if (singing) 0.35f else 0.5f)) ||
            (humPhrase && sin(t * 0.6f) > 0.2f) // 口ずさんでいるあいだは、ときどき目を細めて気持ちよさそうに
        val hp = happy.step(if (enjoying || ex.happy > 0.5f) 1f else 0f, 0.12f, 0.6f)
        val b = blinkAmount(nowMs)
        dHappy = hp > 0.5f
        // 眠いとき・疲れているときは、まぶたが少し下がる。寝ているときは閉じる
        val lid = when (m) {
            Mood.ASLEEP -> 1f
            Mood.SLEEPY -> 0.45f
            Mood.TIRED -> 0.35f
            Mood.NORMAL -> 0f
        }
        dEyeL = max(max(b, ex.eyeL), lid)
        dEyeR = max(max(b, ex.eyeR), lid)
        if (m == Mood.ASLEEP) dHappy = false

        // 口：自分の曲は声の大きさ。ほかのアプリの曲は拍に合わせて口ずさみ、歌声が出た瞬間はさらに開く
        val mouthTarget = when {
            singing -> if (live) level else hum
            grooving -> max(hum, min(0.85f, voice * 1.1f))
            m == Mood.ASLEEP -> 0.06f + 0.04f * max(0f, sin(t * 0.9f)) // すうすう
            else -> ex.mouth
        }
        dMouth = clamp(mouth.step(mouthTarget, if (mouthTarget > mouth.x) 0.45f else 0.25f, 0.5f), 0f, 1f)
        dRound = ex.round && !singing
    }

    // ---------- 口ずさみ ----------

    /**
     * 口ずさむ口の開き（0〜1）を返す。
     * 2.5〜5.5 秒くらい口ずさんで、0.7〜2 秒ひと息つく、をくり返す。
     * 口ずさんでいるあいだは、拍ごと（ときどき半拍にも）に「ふん」と口が開いて、すぐ閉じていく。
     * 拍が取れない曲（静かな曲など）では、おぼえた拍の間隔で自分から口ずさむ。
     */
    private fun humming(nowMs: Long, beat: Boolean, on: Boolean): Float {
        if (!on) {
            humOnUntil = 0
            humRestUntil = 0
            humPhrase = false
            syll = 0f
            nextSyll = Long.MAX_VALUE
            return 0f
        }
        if (nowMs >= humOnUntil && nowMs >= humRestUntil) {
            humOnUntil = nowMs + 2500 + Random.nextLong(3000)
            humRestUntil = humOnUntil + 700 + Random.nextLong(1300)
            nextSyll = nowMs
        }
        humPhrase = nowMs < humOnUntil
        syll *= 0.88f
        if (!humPhrase) return syll

        val noBeats = nowMs - lastBeatAt > 1500
        if (noBeats && nextSyll == Long.MAX_VALUE) nextSyll = nowMs
        var fire = false
        if (beat) {
            fire = true
            nextSyll = if (Random.nextFloat() < 0.45f) nowMs + (beatGap / 2).toLong() else Long.MAX_VALUE
        } else if (nowMs >= nextSyll) {
            fire = true
            nextSyll = if (noBeats) nowMs + beatGap.toLong() else Long.MAX_VALUE
        }
        if (fire) syll = max(syll, 0.35f + Random.nextFloat() * 0.4f)
        // 音と音のあいだも、口は少しだけ開いたまま（「ん〜」）
        return 0.1f + syll
    }

    // ---------- 表情 ----------

    private fun startExpr(type: ExprType, ms: Long) {
        val n = now()
        expr = Expr(type, n, n + ms)
    }

    private fun pickIdleExpr(n: Long) {
        val e = expr
        if (e != null && n < e.end) return
        expr = null
        if (n < nextExpr) return
        val idleLong = n - lastActive > 60000 || mood == Mood.SLEEPY || mood == Mood.TIRED
        val r = Random.nextFloat()
        when {
            idleLong && r < 0.35f -> startExpr(ExprType.YAWN, 2600)
            r < 0.45f -> startExpr(ExprType.SMILE, 1400 + Random.nextLong(900))
            r < 0.65f -> startExpr(ExprType.WINK, 650)
            else -> startExpr(ExprType.HUM, 2200 + Random.nextLong(1500))
        }
        nextExpr = n + 8000 + Random.nextLong(12000)
    }

    private class ExState(var eyeL: Float = 0f, var eyeR: Float = 0f, var happy: Float = 0f, var mouth: Float = 0f, var round: Boolean = false)

    private fun exprState(n: Long): ExState {
        val s = ExState()
        val ex = expr ?: return s
        val e = (n - ex.start).toFloat() / (ex.end - ex.start)
        if (e < 0f || e > 1f) return s
        val inout = min(1f, min(e / 0.15f, (1 - e) / 0.15f)) // 出だしと終わりをなめらかに
        when (ex.type) {
            ExprType.SMILE -> {
                s.happy = inout
                s.mouth = 0.45f * inout
            }
            ExprType.WINK -> {
                s.eyeR = min(1f, sin(e * PI.toFloat()) * 1.6f)
                s.mouth = 0.2f * inout
            }
            ExprType.HUM -> s.mouth = (0.12f + 0.18f * abs(sin((n - ex.start) / 160f))) * inout
            ExprType.YAWN -> {
                val k = sin(e * PI.toFloat())
                s.eyeL = min(1f, k * 1.4f)
                s.eyeR = s.eyeL
                s.mouth = k
                s.round = true
            }
            ExprType.SURPRISE -> {
                s.mouth = 0.6f * inout
                s.round = true
            }
        }
        return s
    }

    /** まばたきの閉じ具合（0=開 1=閉）。速く閉じて、ゆっくり開く。たまに2回続ける */
    private fun blinkAmount(n: Long): Float {
        if (blinkStart < 0 && n > nextBlink) {
            blinkStart = n
            doubleBlink = Random.nextFloat() < 0.2f
        }
        if (blinkStart < 0) return 0f
        val e = n - blinkStart
        if (e < 0) return 0f
        if (e < 70) return e / 70f
        if (e < 100) return 1f
        if (e < 240) return 1f - (e - 100) / 140f
        if (doubleBlink) {
            doubleBlink = false
            blinkStart = n + 60
        } else {
            blinkStart = -1
            nextBlink = n + 2200 + Random.nextLong(3800)
        }
        return 0f
    }

    // ---------- 音符 ----------

    private class Note(var x: Float, var y: Float, val vx: Float, val vy: Float, var life: Float, val max: Float, val ch: String, val color: Int)

    private val notes = ArrayList<Note>()
    private var nextNote = 0L
    private val noteColors = intArrayOf(
        Color.HSVToColor(floatArrayOf(200f, 0.6f, 0.85f)),
        Color.HSVToColor(floatArrayOf(330f, 0.6f, 0.9f)),
        Color.HSVToColor(floatArrayOf(45f, 0.75f, 0.95f)),
        Color.HSVToColor(floatArrayOf(160f, 0.6f, 0.8f)),
    )

    private fun updateNotes(n: Long, dt: Float, active: Boolean, sleeping: Boolean = false) {
        if (sleeping && n > nextNote) {
            // 寝ているときは「Z」がふわふわ
            notes += Note(
                x = 0.18f + Random.nextFloat() * 0.1f,
                y = 0f,
                vx = 10f + Random.nextFloat() * 6f,
                vy = -(16f + Random.nextFloat() * 6f),
                life = 0f,
                max = 2.6f,
                ch = if (Random.nextBoolean()) "z" else "Z",
                color = Color.rgb(0x8a, 0x9c, 0xc8),
            )
            nextNote = n + 1300 + Random.nextLong(500)
        }
        if (active && n > nextNote) {
            notes += Note(
                x = (Random.nextFloat() - 0.5f) * 0.7f,
                y = 0f,
                vx = (Random.nextFloat() - 0.5f) * 12f,
                vy = -(28f + Random.nextFloat() * 18f),
                life = 0f,
                max = 1.8f + Random.nextFloat() * 0.8f,
                ch = if (Random.nextBoolean()) "♪" else "♫",
                color = noteColors[Random.nextInt(noteColors.size)],
            )
            nextNote = n + 450 + Random.nextLong(600)
        }
        for (note in notes) {
            note.life += dt
            note.y += note.vy * dt
            note.x += note.vx * dt / 100f
        }
        notes.removeAll { it.life > it.max }
    }

    // ---------- 描画 ----------

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val notePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val noteStroke = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        style = Paint.Style.STROKE
        color = Color.argb(230, 255, 255, 255)
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x4a, 0x3a, 0x44) }
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 255, 255, 255) }
    private val labelBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(120, 0xe0, 0x70, 0x8a)
    }
    private val path = Path()
    private val rect = RectF()
    private val frameRect = android.graphics.Rect()
    private val matrix = Matrix()
    private val pts = FloatArray(2)
    private var drawScale = 1f

    override fun onDraw(canvas: Canvas) {
        val c = cur ?: return
        val img = c.bmp
        val w = width.toFloat()
        val h = height.toFloat()
        val kSize = charHeightPx / 380f
        val scale = charHeightPx / img.height
        val footX = w / 2
        val footY = h - charHeightPx * FOOT_ROOM

        // 足元の影（ジャンプすると小さく薄く）
        fill.color = Color.BLACK
        fill.alpha = (255 * 0.18f * clamp(1 - dHopY / (40 * kSize), 0f, 1f)).roundToInt()
        val shW = img.width * scale * 0.32f * (1 - dHopY / (60 * kSize))
        rect.set(footX - shW, footY - 2 * kSize - 5 * kSize, footX + shW, footY - 2 * kSize + 5 * kSize)
        canvas.drawOval(rect, fill)
        fill.alpha = 255

        matrix.reset()
        matrix.preTranslate(footX, footY - dBounce)
        matrix.preRotate(dSway)
        matrix.preScale(scale * dSx, scale * dSy)
        matrix.preTranslate(-img.width / 2f, -img.height.toFloat())
        drawScale = scale * min(dSx, dSy)

        canvas.save()
        canvas.concat(matrix)
        val v = c.visual
        when {
            // 動く画像：その画像のアニメーションのまま（揺れ・跳ねるだけ足す）
            v.anim != null -> v.anim.draw(canvas)
            // 差分の画像：口が開いているとき・目を閉じているときは、その画像に切り替える
            c.info.kind == KIND_DIFF -> {
                val eyesClosed = dHappy || (dEyeL > 0.6f && dEyeR > 0.6f)
                val frame = when {
                    dMouth > 0.3f && v.mouth != null -> v.mouth
                    eyesClosed && v.closed != null -> v.closed
                    else -> img
                }
                frameRect.set(0, 0, img.width, img.height)
                canvas.drawBitmap(frame, null, frameRect, bmpPaint)
            }
            // 1 枚の画像：まぶたと口を描き足す
            else -> {
                canvas.drawBitmap(img, 0f, 0f, bmpPaint)
                if (dHappy) drawEyes(canvas, c, 1f, 1f, true) else drawEyes(canvas, c, dEyeL, dEyeR, false)
                drawMouth(canvas, c, dMouth, dRound)
            }
        }
        canvas.restore()

        // 頭の位置（音符と吹き出しの出どころ）
        pts[0] = img.width / 2f
        pts[1] = img.height * 0.12f
        matrix.mapPoints(pts)
        val headX = pts[0]
        val headY = max(charHeightPx * 0.12f, pts[1])

        if (notes.isNotEmpty()) drawNotes(canvas, headX, headY, img.width * scale, kSize)
        if (isSpeaking()) speech?.let { drawLabel(canvas, it, headY, speechStyle = true) }
        else MusicState.label?.let { drawLabel(canvas, it, headY) }
        if (updateBadge) {
            // キャラの右上（頭の横）
            pts[0] = img.width * 0.92f
            pts[1] = img.height * 0.1f
            matrix.mapPoints(pts)
            drawBadge(canvas, pts[0], pts[1])
        } else {
            badgeR = 0f
        }
    }

    /** 小さく表示しているときも線や口が見えるように、少しだけ太く・大きくする */
    private fun boost(c: Loaded): Float {
        val shown = c.info.eyeRx * drawScale
        return clamp(6f * density / 2f / shown, 1f, 1.8f)
    }

    private fun drawEyes(canvas: Canvas, c: Loaded, left: Float, right: Float, happyShape: Boolean) {
        val eyes = c.info.eyes ?: return
        if (!c.info.blink) return // もとから目を閉じている子は、まばたきしない
        val skin = c.skin ?: return
        val rx = c.info.eyeRx
        val ry = c.info.eyeRy
        val u = rx / 15f // 目の大きさに合わせた単位（高画質の子は目も大きい）
        for (i in 0..1) {
            val amount = if (i == 0) left else right
            if (amount < 0.02f) continue
            val x = eyes[i].x
            val y = eyes[i].y
            // 目の範囲だけ、上から肌色で覆う（＝まぶたが下りてくる）
            val top = y - ry - 2
            val full = 2 * ry + 4
            val lid = top + full * (if (amount >= 0.97f) 1f else amount * 0.9f)
            canvas.save()
            path.reset()
            rect.set(x - rx - 1.5f, y - ry - 1.5f, x + rx + 1.5f, y + ry + 1.5f)
            path.addOval(rect, Path.Direction.CW)
            canvas.clipPath(path)
            fill.color = skin
            canvas.drawRect(x - rx - 3, top, x + rx + 3, lid, fill)
            canvas.restore()
            // まぶたの線
            stroke.color = c.info.lash
            stroke.strokeWidth = 2 * u * boost(c)
            path.reset()
            if (amount >= 0.97f) {
                if (happyShape) {
                    // にっこり目（∩）
                    path.moveTo(x - rx * 0.8f, y + 3 * u)
                    path.quadTo(x, y - 7 * u, x + rx * 0.8f, y + 3 * u)
                } else {
                    // 閉じた目（‿）
                    path.moveTo(x - rx * 0.85f, y + 1 * u)
                    path.quadTo(x, y + 6 * u, x + rx * 0.85f, y + 1 * u)
                }
            } else {
                path.moveTo(x - rx, lid)
                path.quadTo(x, lid + 2.5f * u, x + rx, lid)
            }
            canvas.drawPath(path, stroke)
        }
    }

    /** open: 開き具合 0〜1。round: あくび・びっくりの丸い口 */
    private fun drawMouth(canvas: Canvas, c: Loaded, open: Float, round: Boolean) {
        val m = c.info.mouth ?: return
        if (open < 0.04f || c.info.eyes == null) return
        // 小さすぎて口が顔からはみ出して見えるときは描かない
        if (c.info.eyeRx * drawScale < 2.5f) return
        val u = c.info.eyeRx / 15f
        val k = u * boost(c)
        val rx = (if (round) 1.6f + open * 2.6f else 1.8f + open * 1.8f) * k
        val ry = (if (round) 1.2f + open * 4.2f else 0.8f + open * 3.4f) * k
        val cy = m.y + ry * 0.35f
        rect.set(m.x - rx, cy - ry, m.x + rx, cy + ry)
        fill.color = Color.rgb(0xa8, 0x45, 0x5b)
        canvas.drawOval(rect, fill)
        stroke.color = Color.rgb(0x5b, 0x2a, 0x33)
        stroke.strokeWidth = 0.9f * k
        canvas.drawOval(rect, stroke)
    }

    private fun drawNotes(canvas: Canvas, headX: Float, headY: Float, width: Float, kSize: Float) {
        val size = max(12f * density, 26f * kSize)
        notePaint.textSize = size
        noteStroke.textSize = size
        noteStroke.strokeWidth = size * 0.14f
        val speed = max(0.7f, kSize)
        for (n in notes) {
            val k = n.life / n.max
            val a = if (k < 0.15f) k / 0.15f else 1 - max(0f, (k - 0.6f) / 0.4f)
            val alpha = (clamp(a, 0f, 1f) * 255).roundToInt()
            val x = headX + n.x * width + sin(n.life * 4) * 4 * speed
            val y = headY + n.y * speed
            noteStroke.alpha = (alpha * 0.9f).roundToInt()
            notePaint.color = n.color
            notePaint.alpha = alpha
            canvas.drawText(n.ch, x, y, noteStroke)
            canvas.drawText(n.ch, x, y, notePaint)
        }
    }

    // ---------- アップデートの「！」 ----------

    private var updateBadge = false
    private var badgeX = 0f
    private var badgeY = 0f
    private var badgeR = 0f
    private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xF2, 0x5C, 0x78) }
    private val badgeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val badgeText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    /** 新しい版があるときは、右上に「！」を出す */
    fun setUpdateBadge(on: Boolean) {
        if (updateBadge == on) return
        updateBadge = on
        invalidate()
    }

    private fun drawBadge(canvas: Canvas, cx: Float, cy: Float) {
        // ときどき、ぴょこっと跳ねて気づいてもらう
        val t = now() % 3000L
        val jump = if (t < 400) sin(t / 400f * PI.toFloat()) * 3f * density else 0f
        val r = max(9f * density, 13f * charHeightPx / 380f)
        val x = min(cx, width - r - 2 * density)
        val y = max(r + 2 * density, cy) - jump
        badgeX = x
        badgeY = y
        badgeR = r
        badgeRing.strokeWidth = r * 0.18f
        canvas.drawCircle(x, y, r, badgeFill)
        canvas.drawCircle(x, y, r, badgeRing)
        badgeText.textSize = r * 1.35f
        val fm = badgeText.fontMetrics
        canvas.drawText("!", x, y - (fm.ascent + fm.descent) / 2, badgeText)
    }

    private fun hitBadge(x: Float, y: Float) = badgeR > 0 && hypot(x - badgeX, y - badgeY) < badgeR * 1.8f

    // ---------- キャラのことば（吹き出し） ----------

    private var speech: String? = null
    private var speechUntil = 0L
    private var speechTap: (() -> Unit)? = null

    /**
     * 頭の上の吹き出しで、ひとこと話す。ms のあいだ出す（長い文は横に流れる）。
     * onTap があれば、吹き出しが出ているあいだにキャラをタップすると呼ばれる（通知を開くなど）。
     */
    fun say(text: String, ms: Long, onTap: (() -> Unit)? = null, surprised: Boolean = false, loops: Int = 0) {
        speech = text
        speechUntil = now() + max(ms, if (loops > 0) scrollMs(text, loops) else 0L)
        labelText = null // 同じ文がつづいても、頭から流しなおす
        speechTap = onTap
        hop()
        if (!MusicState.singing && !MusicState.grooving && mood != Mood.ASLEEP) {
            startExpr(if (surprised) ExprType.SURPRISE else ExprType.SMILE, 1300)
        }
        invalidate()
    }

    fun isSpeaking() = speech != null && now() < speechUntil

    /**
     * 吹き出しに収まらない文を、loops 回流し終わるまでの時間（ms）。収まる文なら 0。
     * 流し方は drawLabel と同じ（2 秒止まる → 左へ流れる → 頭に戻る）。
     */
    private fun scrollMs(text: String, loops: Int): Long {
        if (width <= 0) return 0L
        labelPaint.textSize = 12f * density // ことばの吹き出しの文字の大きさ（drawLabel と同じ）
        val maxW = width - 8f * density * 2 - 4 * density
        val tw = labelPaint.measureText(text)
        if (maxW <= 0 || tw <= maxW) return 0L
        val loop = tw + 32f * density
        val cycle = LABEL_PAUSE_MS + (loop / (LABEL_SPEED_DP * density) * 1000f).toLong()
        // 最後に頭の部分が戻ってきたところを少し見せてから消す
        return cycle * loops + 800
    }

    private fun clearSpeech() {
        speech = null
        speechTap = null
    }

    // 曲名が長いときの横スクロール
    private var labelText: String? = null
    private var labelSince = 0L

    /**
     * 頭の上の吹き出し（曲名）。
     * 収まらないときは、2 秒止まってから左へ流れ、ひと回りしたらまた 2 秒止まる、をくり返す。
     */
    private fun drawLabel(canvas: Canvas, text: String, headY: Float, speechStyle: Boolean = false) {
        labelPaint.textSize = (if (speechStyle) 12f else 11f) * density
        // キャラのことば（通知・あいさつなど）は、あたたかい色の吹き出しにする
        labelBg.color = if (speechStyle) Color.argb(245, 0xFF, 0xF4, 0xDC) else Color.argb(235, 255, 255, 255)
        labelBorder.color = if (speechStyle) Color.argb(200, 0xF0, 0xA8, 0x50) else Color.argb(120, 0xe0, 0x70, 0x8a)
        labelBorder.strokeWidth = density
        val padX = 8f * density
        val maxW = width - padX * 2 - 4 * density
        if (maxW <= 0) return
        val n = now()
        if (text != labelText) {
            labelText = text
            labelSince = n
        }
        val tw = labelPaint.measureText(text)
        val fm = labelPaint.fontMetrics
        val th = fm.descent - fm.ascent
        val boxH = th + (if (speechStyle) 8f else 6f) * density
        val top = max(2 * density, headY - charHeightPx * 0.2f - boxH)
        val cx = width / 2f
        val boxW = min(tw, maxW)
        rect.set(cx - boxW / 2 - padX, top, cx + boxW / 2 + padX, top + boxH)
        canvas.drawRoundRect(rect, boxH / 2, boxH / 2, labelBg)
        canvas.drawRoundRect(rect, boxH / 2, boxH / 2, labelBorder)
        val baseY = top + (boxH - th) / 2 - fm.ascent
        val left = cx - boxW / 2
        if (tw <= maxW) {
            canvas.drawText(text, left, baseY, labelPaint)
            return
        }

        // 流す：本文 → すきま → また本文、と続けて描き、ひと回り（本文＋すきま）でもとの位置に戻る
        val gap = 32f * density
        val loop = tw + gap
        val speed = LABEL_SPEED_DP * density // px/秒
        val cycleMs = LABEL_PAUSE_MS + (loop / speed * 1000f).toLong()
        val e = (n - labelSince) % cycleMs
        val offset = if (e < LABEL_PAUSE_MS) 0f else (e - LABEL_PAUSE_MS) / 1000f * speed
        canvas.save()
        canvas.clipRect(left, top, left + boxW, top + boxH)
        canvas.drawText(text, left - offset, baseY, labelPaint)
        canvas.drawText(text, left - offset + loop, baseY, labelPaint)
        canvas.restore()
    }

    // ---------- 指での操作 ----------
    // タップ：ぴょんと跳ねて、にっこり。ドラッグ：好きな場所へ。長押し：設定を開く

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downRawX = 0f
    private var downRawY = 0f
    private var downWinX = 0
    private var downWinY = 0
    private var dragging = false
    private var longPressed = false
    private val longPress = Runnable {
        if (!dragging && host.hasAction(Gesture.LONG_PRESS)) {
            longPressed = true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            host.onGesture(Gesture.LONG_PRESS)
        }
    }

    // ダブルタップ：1回目のタップから少しのあいだに、近くをもう一度タップしたとき
    private var lastTapAt = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = e.rawX
                downRawY = e.rawY
                downWinX = host.windowX()
                downWinY = host.windowY()
                dragging = false
                longPressed = false
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downRawX
                val dy = e.rawY - downRawY
                if (!dragging && hypot(dx, dy) > slop) {
                    dragging = true
                    removeCallbacks(longPress)
                }
                if (dragging) host.moveWindow(downWinX + dx.roundToInt(), downWinY + dy.roundToInt())
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (dragging) {
                    host.dragEnded()
                } else if (!longPressed && hitBadge(e.x, e.y)) {
                    host.openUpdate()
                    performClick()
                } else if (!longPressed && isSpeaking() && speechTap != null) {
                    // 吹き出し（通知）が出ているときのタップ：その通知を開く
                    val f = speechTap
                    clearSpeech()
                    lastActive = now()
                    f?.invoke()
                    performClick()
                } else if (!longPressed && mood == Mood.ASLEEP && !MusicState.singing && !MusicState.grooving) {
                    // 寝ているところをタップ：はっと起きる
                    lastActive = now()
                    mood = Mood.NORMAL
                    clearSpeech()
                    surprise()
                    host.onWokeUp()
                    performClick()
                } else if (!longPressed) {
                    if (isSpeaking()) clearSpeech() // 吹き出しはタップで閉じる
                    val t = now()
                    val isDouble = t - lastTapAt < ViewConfiguration.getDoubleTapTimeout() &&
                        hypot(e.rawX - lastTapX, e.rawY - lastTapY) < slop * 4
                    lastActive = t
                    if (isDouble && host.hasAction(Gesture.DOUBLE_TAP)) {
                        // 2回目：ウインクして、割り当てた動きをする
                        lastTapAt = 0
                        startExpr(ExprType.WINK, 650)
                        host.onGesture(Gesture.DOUBLE_TAP)
                    } else {
                        lastTapAt = t
                        lastTapX = e.rawX
                        lastTapY = e.rawY
                        hop()
                        if (!MusicState.singing && !MusicState.grooving) startExpr(ExprType.SMILE, 1500)
                    }
                    performClick()
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging) host.dragEnded()
                dragging = false
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    /** アプリを2つ目に開いたときなど、「ここにいるよ」と知らせる */
    /** 写真を撮る瞬間のポーズ */
    fun smile() {
        lastActive = now()
        startExpr(ExprType.SMILE, 1600)
    }

    fun surprise() {
        hop()
        startExpr(ExprType.SURPRISE, 1300)
    }

    companion object {
        private const val STEP = 1f / 60f
        /** キャラの上に空ける高さ（音符・曲名の分。キャラの背の高さに対する割合） */
        const val TOP_ROOM = 0.38f
        const val FOOT_ROOM = 0.05f
        /** 曲名を流す速さ（dp/秒）と、流す前に止まっている時間 */
        private const val LABEL_SPEED_DP = 28f
        private const val LABEL_PAUSE_MS = 2000L
    }
}
