package com.slifecore.mascot

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import kotlin.math.min

/**
 * 自分のキャラの「目と口の位置」を、画像をタップして教えてもらうダイアログ。
 * 左の目 → 右の目 → 口 の順にタップする（画面で見て左・右）。
 * 教えてもらうと、まばたきと口パクをするようになる。教えなければ「揺れのみ」。
 *
 * onDone には、決定なら Face、「目と口なしで使う」なら null が渡る。やめたときは呼ばれない。
 */
class FaceMarkDialog(
    private val activity: Activity,
    private val bmp: Bitmap,
    private val onDone: (CustomCharacters.Face?) -> Unit,
) {
    private val ui = Ui(activity)
    private val points = ArrayList<PointF>()
    private lateinit var guide: TextView
    private lateinit var view: MarkView
    private var dialog: AlertDialog? = null

    private val steps = listOf("左の目", "右の目", "口")

    fun show() {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.px(20), ui.px(8), ui.px(20), 0)
        }
        guide = ui.body("", 15f)
        box.addView(guide)
        box.addView(ui.note("まばたきと口パクに使います。目の真ん中をタップしてください（画面で見て左・右）。"))
        view = MarkView()
        box.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.px(340)).apply {
            topMargin = ui.px(8)
        })
        box.addView(ui.full(ui.button("やりなおす", Ui.Style.OUTLINE) {
            points.clear()
            update()
        }, 8))
        update()
        dialog = AlertDialog.Builder(activity)
            .setTitle("目と口の位置")
            .setView(box)
            .setPositiveButton("決定", null)
            .setNeutralButton("目と口なしで使う") { _, _ -> onDone(null) }
            .setNegativeButton("やめる", null)
            .show()
        // 「決定」は、左右の目を教えてもらうまで押せない（押しても閉じない）
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            if (points.size < 2) return@setOnClickListener
            val face = CustomCharacters.Face(points[0], points[1], points.getOrNull(2))
            dialog?.dismiss()
            onDone(face)
        }
        update()
    }

    private fun update() {
        guide.text = if (points.size < steps.size) {
            "${steps[points.size]}をタップしてください（${points.size + 1}/3）" + if (points.size == 2) "\n口が見えないときは、そのまま「決定」" else ""
        } else {
            "できました！「決定」を押してください"
        }
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = points.size >= 2
        if (::view.isInitialized) view.invalidate()
    }

    @SuppressLint("ViewConstructor")
    private inner class MarkView : View(activity) {
        private val m = Matrix()
        private val inv = Matrix()
        private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val bg = Paint().apply { color = ui.surfaceTint }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
        }
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        private val colors = intArrayOf(Color.rgb(0x4a, 0x90, 0xe2), Color.rgb(0x4a, 0x90, 0xe2), Color.rgb(0xe0, 0x50, 0x70))

        override fun onDraw(canvas: Canvas) {
            canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 16 * ui.dp, 16 * ui.dp, bg)
            val s = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
            m.reset()
            m.postScale(s, s)
            m.postTranslate((width - bmp.width * s) / 2, (height - bmp.height * s) / 2)
            m.invert(inv)
            canvas.drawBitmap(bmp, m, bmpPaint)
            val r = 9 * ui.dp
            ring.strokeWidth = 2 * ui.dp
            label.textSize = 10 * ui.dp
            points.forEachIndexed { i, p ->
                val pt = floatArrayOf(p.x, p.y)
                m.mapPoints(pt)
                dot.color = colors[i]
                canvas.drawCircle(pt[0], pt[1], r, dot)
                canvas.drawCircle(pt[0], pt[1], r, ring)
                canvas.drawText(if (i == 2) "口" else if (i == 0) "左" else "右", pt[0], pt[1] + r * 0.4f, label)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP && points.size < 3) {
                val pt = floatArrayOf(e.x, e.y)
                inv.mapPoints(pt)
                if (pt[0] in 0f..bmp.width.toFloat() && pt[1] in 0f..bmp.height.toFloat()) {
                    points += PointF(pt[0], pt[1])
                    update()
                }
            }
            return true
        }
    }
}
