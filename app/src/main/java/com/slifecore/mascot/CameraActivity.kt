package com.slifecore.mascot

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaActionSound
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * キャラといっしょに写真を撮る画面。
 * カメラの映像の上にキャラを立たせ、撮るとキャラを重ねた写真を「フォト」（Pictures/スマホマスコット）に保存する。
 *
 * - 前・後ろのカメラ、キャラの大きさ（下のバー）と場所（ドラッグ）、撮る瞬間のポーズ、タイマーを変えられる
 * - 写る範囲は 3:4（縦）。画面に見えているとおりに写る（前のカメラは鏡のように左右反転して保存する）
 * - この画面を開いているあいだ、画面の上のキャラ（常駐）は引っこめる
 */
class CameraActivity : AppCompatActivity(), MascotView.Host {

    private lateinit var prefs: Prefs
    private lateinit var ui: Ui
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    private lateinit var root: FrameLayout
    private lateinit var preview: PreviewView
    private lateinit var mascot: MascotView
    private lateinit var countdown: TextView
    private lateinit var shutter: Button
    private lateinit var timerButton: Button
    private lateinit var poseButton: Button
    private lateinit var flash: View
    private lateinit var lastButton: Button

    private var imageCapture: ImageCapture? = null
    private var provider: ProcessCameraProvider? = null
    private var busy = false
    private val sound = MediaActionSound()

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startCamera() else {
            Toast.makeText(this, "カメラを使う許可がないと撮れません", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    /** Android 9 以前は、写真を保存するのに許可がいる */
    private val askStorage = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) Toast.makeText(this, "写真を保存する許可がないと、保存できません", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        ui = Ui(this)
        setContentView(buildUi())
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            askCamera.launch(Manifest.permission.CAMERA)
        }
        if (Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            askStorage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    override fun onResume() {
        super.onResume()
        // 画面の上のキャラ（常駐）は、この画面のあいだだけ引っこめる
        MascotService.send(this, MascotService.ACTION_TEMP_HIDE)
        mascot.start()
    }

    override fun onPause() {
        super.onPause()
        mascot.stop()
        MascotService.send(this, MascotService.ACTION_TEMP_SHOW)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        worker.shutdown()
        sound.release()
        super.onDestroy()
    }

    // ---------- 画面 ----------

    private fun buildUi(): View {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(preview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        mascot = MascotView(this, this)
        val info = Characters.current(this)
        mascot.setCharacter(info, Characters.loadVisual(this, info))
        mascot.setCharHeight(prefs.camSizeDp * ui.dp)
        root.addView(mascot, FrameLayout.LayoutParams(mascot.desiredWidth(), mascot.desiredHeight()))

        flash = View(this).apply {
            setBackgroundColor(Color.WHITE)
            alpha = 0f
        }
        root.addView(flash, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        countdown = TextView(this).apply {
            textSize = 96f
            setTextColor(Color.WHITE)
            setShadowLayer(12f, 0f, 0f, Color.argb(160, 0, 0, 0))
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        root.addView(countdown, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 上：とじる・カメラの切り替え
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.px(12), ui.px(8), ui.px(12), ui.px(8))
        }
        top.addView(chip("✕ とじる") { finish() })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        lastButton = chip("🖼 見る") { openLast() }.apply { visibility = View.GONE }
        top.addView(lastButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = ui.px(8)
        })
        top.addView(chip("🔄 カメラ") {
            prefs.camFront = !prefs.camFront
            startCamera()
        })
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // 下：大きさのバー・タイマー・シャッター・ポーズ
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.px(16), ui.px(8), ui.px(16), ui.px(16))
            setBackgroundColor(Color.argb(90, 0, 0, 0))
        }
        val sizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sizeRow.addView(TextView(this).apply {
            text = "キャラの大きさ"
            setTextColor(Color.WHITE)
            textSize = 13f
        })
        sizeRow.addView(SeekBar(this).apply {
            max = CAM_SIZE_MAX - CAM_SIZE_MIN
            progress = prefs.camSizeDp - CAM_SIZE_MIN
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    prefs.camSizeDp = p + CAM_SIZE_MIN
                    resizeMascot()
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bottom.addView(sizeRow)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.px(8), 0, 0)
        }
        timerButton = chip("") { cycleTimer() }
        poseButton = chip("") { cyclePose() }
        shutter = Button(this).apply {
            text = "📸"
            textSize = 26f
            stateListAnimator = null
            background = ui.rounded(Color.WHITE, 999f)
            setOnClickListener { onShutter() }
        }
        controls.addView(timerButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        controls.addView(shutter, LinearLayout.LayoutParams(ui.px(76), ui.px(76)).apply {
            leftMargin = ui.px(12)
            rightMargin = ui.px(12)
        })
        controls.addView(poseButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bottom.addView(controls)
        bottom.addView(TextView(this).apply {
            text = "キャラはドラッグで動かせます"
            setTextColor(Color.argb(200, 255, 255, 255))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, ui.px(6), 0, 0)
        })
        root.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        renderButtons()

        // 画面の端（ステータスバー・ナビゲーションバー）に重ならないように
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            top.setPadding(ui.px(12), ui.px(8) + b.top, ui.px(12), ui.px(8))
            bottom.setPadding(ui.px(16), ui.px(8), ui.px(16), ui.px(16) + b.bottom)
            insets
        }
        // 大きさが決まったら、キャラを前の場所（初めてなら右下）に置く
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeMascot() }
        return root
    }

    private fun chip(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 14f
        setTextColor(Color.WHITE)
        stateListAnimator = null
        background = ui.rounded(Color.argb(110, 0, 0, 0), 999f)
        setPadding(ui.px(14), ui.px(6), ui.px(14), ui.px(6))
        minHeight = ui.px(40)
        minimumHeight = ui.px(40)
        setOnClickListener { onClick() }
    }

    private fun renderButtons() {
        timerButton.text = if (prefs.camTimer == 0) "⏱ すぐ" else "⏱ ${prefs.camTimer}秒"
        poseButton.text = when (prefs.camPose) {
            CAM_POSE_JUMP -> "ジャンプ"
            CAM_POSE_NONE -> "そのまま"
            else -> "にっこり"
        }
    }

    private fun cycleTimer() {
        val list = TIMERS
        prefs.camTimer = list[(list.indexOf(prefs.camTimer) + 1).mod(list.size)]
        renderButtons()
    }

    private fun cyclePose() {
        val list = listOf(CAM_POSE_SMILE, CAM_POSE_JUMP, CAM_POSE_NONE)
        prefs.camPose = list[(list.indexOf(prefs.camPose) + 1).mod(list.size)]
        renderButtons()
    }

    // ---------- 写る範囲とキャラの場所 ----------

    /** 写る範囲（3:4）。プレビューの中に、縦横の比をたもって入れた四角 */
    private fun contentRect(): RectF {
        val w = preview.width.toFloat()
        val h = preview.height.toFloat()
        if (w <= 0 || h <= 0) return RectF()
        val s = min(w / 3f, h / 4f)
        val cw = 3f * s
        val ch = 4f * s
        return RectF((w - cw) / 2, (h - ch) / 2, (w + cw) / 2, (h + ch) / 2)
    }

    private fun resizeMascot() {
        mascot.setCharHeight(prefs.camSizeDp * ui.dp)
        val lp = mascot.layoutParams
        lp.width = mascot.desiredWidth()
        lp.height = mascot.desiredHeight()
        mascot.layoutParams = lp
        root.post { moveWindow(mascot.x.roundToInt(), mascot.y.roundToInt()) }
    }

    private var placed = false

    private fun placeMascot() {
        val r = contentRect()
        if (r.isEmpty || placed) return
        placed = true
        val w = mascot.desiredWidth()
        val h = mascot.desiredHeight()
        val x = if (prefs.camX < 0) r.right - w else r.left + prefs.camX * r.width()
        val y = if (prefs.camY < 0) r.bottom - h else r.top + prefs.camY * r.height()
        moveWindow(x.roundToInt(), y.roundToInt())
    }

    // MascotView.Host：この画面では、キャラの「ウィンドウ」はこの View そのもの
    override fun windowX() = mascot.x.roundToInt()
    override fun windowY() = mascot.y.roundToInt()

    override fun moveWindow(x: Int, y: Int) {
        val r = contentRect()
        if (r.isEmpty) return
        // 半分までは、写る範囲からはみ出してもよい（端に寄せて撮れるように）
        val w = mascot.width.takeIf { it > 0 } ?: mascot.desiredWidth()
        val h = mascot.height.takeIf { it > 0 } ?: mascot.desiredHeight()
        mascot.x = x.toFloat().coerceIn(r.left - w / 2f, r.right - w / 2f)
        mascot.y = y.toFloat().coerceIn(r.top - h / 2f, r.bottom - h / 2f)
    }

    override fun dragEnded() {
        val r = contentRect()
        if (r.isEmpty) return
        prefs.camX = (mascot.x - r.left) / r.width()
        prefs.camY = (mascot.y - r.top) / r.height()
    }

    override fun hasAction(g: Gesture) = false
    override fun onGesture(g: Gesture) {}
    override fun openUpdate() {}
    override fun onWokeUp() {}

    // ---------- カメラ ----------

    private fun startCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val p = try {
                future.get()
            } catch (e: Exception) {
                Log.w(TAG, "camera provider", e)
                Toast.makeText(this, "カメラを開けませんでした", Toast.LENGTH_LONG).show()
                return@addListener
            }
            provider = p
            val selector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            val pv = Preview.Builder().setResolutionSelector(selector).build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            val cap = ImageCapture.Builder()
                .setResolutionSelector(selector)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()
            imageCapture = cap
            var front = prefs.camFront
            val wanted = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            val has = try {
                p.hasCamera(wanted)
            } catch (e: Exception) {
                false
            }
            val cam = if (has) wanted else {
                // その向きのカメラがない端末では、もう片方を使う
                front = !front
                if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            }
            usingFront = front
            try {
                p.unbindAll()
                p.bindToLifecycle(this, cam, pv, cap)
            } catch (e: Exception) {
                Log.w(TAG, "bind", e)
                Toast.makeText(this, "カメラを開けませんでした", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private var usingFront = true

    // ---------- 撮る ----------

    private fun onShutter() {
        if (busy) return
        busy = true
        shutter.isEnabled = false
        val seconds = prefs.camTimer
        if (seconds <= 0) pose() else tick(seconds)
    }

    /** タイマー：キャラが「3…」「2…」と数える */
    private fun tick(n: Int) {
        if (n <= 0) {
            countdown.visibility = View.GONE
            pose()
            return
        }
        countdown.text = n.toString()
        countdown.visibility = View.VISIBLE
        mascot.say("$n…", 900)
        handler.postDelayed({ tick(n - 1) }, 1000)
    }

    /** 撮る瞬間のポーズをとってから撮る（ジャンプは、いちばん高いところで） */
    private fun pose() {
        when (prefs.camPose) {
            CAM_POSE_JUMP -> {
                mascot.hop()
                handler.postDelayed({ capture() }, 190)
            }
            CAM_POSE_SMILE -> {
                mascot.smile()
                handler.postDelayed({ capture() }, 220)
            }
            else -> capture()
        }
    }

    private fun capture() {
        val cap = imageCapture
        if (cap == null) {
            done()
            return
        }
        // いまのキャラの姿を、撮った写真に重ねるために描いておく
        val r = contentRect()
        val layer = snapshotMascot(r)
        val front = usingFront
        try {
            sound.play(MediaActionSound.SHUTTER_CLICK)
        } catch (e: Exception) {
            // 音が出せない端末
        }
        flash.alpha = 0.8f
        flash.animate().alpha(0f).setDuration(250).start()
        cap.takePicture(worker, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val uri = try {
                    val photo = compose(image, front, layer)
                    save(photo)
                } catch (e: Exception) {
                    Log.w(TAG, "compose", e)
                    null
                } finally {
                    image.close()
                }
                handler.post { saved(uri) }
            }

            override fun onError(e: ImageCaptureException) {
                Log.w(TAG, "takePicture", e)
                handler.post {
                    Toast.makeText(this@CameraActivity, "撮れませんでした", Toast.LENGTH_SHORT).show()
                    done()
                }
            }
        })
    }

    /** キャラの姿（と、写る範囲の中での場所）。写真の大きさに合わせて、くっきり描く */
    private class Layer(val bmp: Bitmap, val fx: Float, val fy: Float, val fw: Float, val fh: Float)

    private fun snapshotMascot(r: RectF): Layer? {
        if (r.isEmpty || mascot.width <= 0 || mascot.height <= 0) return null
        val k = 3f // 画面より細かく描く（写真は画面より大きいので）
        val bmp = Bitmap.createBitmap((mascot.width * k).roundToInt(), (mascot.height * k).roundToInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(k, k)
        try {
            mascot.draw(c)
        } catch (e: Exception) {
            Log.w(TAG, "snapshot", e)
            return null
        }
        return Layer(
            bmp,
            (mascot.x - r.left) / r.width(),
            (mascot.y - r.top) / r.height(),
            mascot.width / r.width(),
            mascot.height / r.height(),
        )
    }

    /** 撮った写真を、画面で見えている向き・範囲（3:4）にして、キャラを重ねる */
    private fun compose(image: ImageProxy, front: Boolean, layer: Layer?): Bitmap {
        val src = image.toBitmap()
        val m = Matrix()
        m.postRotate(image.imageInfo.rotationDegrees.toFloat())
        if (front) m.postScale(-1f, 1f) // 前のカメラは、画面と同じく鏡のように
        var photo = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        // 3:4 に切りそろえる（カメラによっては 3:4 にならないため）
        val want = 3f / 4f
        val ratio = photo.width.toFloat() / photo.height
        if (kotlin.math.abs(ratio - want) > 0.01f) {
            photo = if (ratio > want) {
                val w = (photo.height * want).roundToInt()
                Bitmap.createBitmap(photo, (photo.width - w) / 2, 0, w, photo.height)
            } else {
                val h = (photo.width / want).roundToInt()
                Bitmap.createBitmap(photo, 0, (photo.height - h) / 2, photo.width, h)
            }
        }
        val out = if (photo.isMutable) photo else photo.copy(Bitmap.Config.ARGB_8888, true)
        if (layer != null) {
            val c = Canvas(out)
            val dst = RectF(
                layer.fx * out.width,
                layer.fy * out.height,
                (layer.fx + layer.fw) * out.width,
                (layer.fy + layer.fh) * out.height,
            )
            c.drawBitmap(layer.bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        return out
    }

    /** 「フォト」に保存する（Pictures/スマホマスコット） */
    private fun save(photo: Bitmap): Uri? {
        val name = "mascot_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        }
        if (Build.VERSION.SDK_INT >= 29) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + ALBUM)
            values.put(MediaStore.Images.Media.IS_PENDING, 1)
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            contentResolver.openOutputStream(uri)?.use { photo.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            return uri
        }
        // Android 9 以前
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ALBUM)
        dir.mkdirs()
        val f = File(dir, name)
        f.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        @Suppress("DEPRECATION")
        values.put(MediaStore.Images.Media.DATA, f.absolutePath)
        return contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    }

    private fun saved(uri: Uri?) {
        done()
        if (uri == null) {
            Toast.makeText(this, "写真を保存できませんでした", Toast.LENGTH_LONG).show()
            return
        }
        mascot.say("いい写真！📸", 2500)
        Toast.makeText(this, "「フォト」の「$ALBUM」に保存しました", Toast.LENGTH_SHORT).show()
        lastSaved = uri
        lastButton.visibility = View.VISIBLE
    }

    private var lastSaved: Uri? = null

    private fun done() {
        busy = false
        shutter.isEnabled = true
        countdown.visibility = View.GONE
    }

    /** 最後に撮った写真を見る */
    private fun openLast() {
        val uri = lastSaved ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            Log.w(TAG, "view", e)
        }
    }

    companion object {
        private const val TAG = "CameraActivity"
        const val ALBUM = "スマホマスコット"
        val TIMERS = listOf(0, 3, 10)
        const val CAM_SIZE_MIN = 100
        const val CAM_SIZE_MAX = 420
    }
}
