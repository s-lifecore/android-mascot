package com.slifecore.mascot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import kotlin.math.roundToInt

/**
 * キャラを画像の一覧から選ぶダイアログ。
 * グループごとに見出しを付け、4 列で並べる。いまの子は枠で囲み、開いたときにその子の位置までスクロールする。
 * onPicked には選んだ子の key（「ランダム」を押したときは null）が渡る。
 */
class CharacterImagePicker(
    private val context: Context,
    private val currentKey: String,
    private val onPicked: (String?) -> Unit,
) {
    private val dp = context.resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    @Volatile private var closed = false

    private fun px(v: Float) = (v * dp).roundToInt()

    fun show() {
        val scroll = ScrollView(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12f), px(4f), px(12f), px(8f))
        }
        scroll.addView(root)

        root.addView(Button(context).apply {
            text = "ランダム（すべての子から）"
            isAllCaps = false
            setOnClickListener { pick(null) }
        })

        val thumbH = px(THUMB_DP)
        val jobs = ArrayList<Pair<CharacterInfo, ImageView>>()
        var currentCell: View? = null

        for (group in Characters.groups(context)) {
            root.addView(TextView(context).apply {
                text = group
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ACCENT)
                setPadding(px(4f), px(14f), 0, px(4f))
            })
            val members = Characters.members(context, group)
            for (rowStart in members.indices step COLS) {
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                for (i in rowStart until rowStart + COLS) {
                    val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(px(3f), px(3f), px(3f), px(3f))
                    }
                    if (i >= members.size) {
                        row.addView(Space(context), lp)
                        continue
                    }
                    val info = members[i]
                    val (cell, image) = cell(info, thumbH, info.key == currentKey)
                    if (info.key == currentKey) currentCell = cell
                    jobs += info to image
                    row.addView(cell, lp)
                }
                root.addView(row)
            }
        }

        dialog = AlertDialog.Builder(context)
            .setTitle("画像で選ぶ")
            .setView(scroll)
            .setNegativeButton("閉じる", null)
            .setOnDismissListener { closed = true }
            .show()

        // いまの子が見えるところまでスクロールする
        currentCell?.let { c ->
            scroll.post {
                val r = Rect()
                c.getDrawingRect(r)
                root.offsetDescendantRectToMyCoords(c, r)
                scroll.scrollTo(0, (r.top - px(40f)).coerceAtLeast(0))
            }
        }

        // 画像は裏で順番に読み込む（60 人分を一度に読むと、開くのが遅くなるため）
        Thread {
            for ((info, image) in jobs) {
                if (closed) break
                val bmp: Bitmap = Characters.loadThumbnail(context, info, thumbH) ?: continue
                main.post { if (!closed) image.setImageBitmap(bmp) }
            }
        }.start()
    }

    private fun pick(key: String?) {
        dialog?.dismiss()
        onPicked(key)
    }

    private fun cell(info: CharacterInfo, thumbH: Int, selected: Boolean): Pair<View, ImageView> {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(4f), px(6f), px(4f), px(6f))
            background = GradientDrawable().apply {
                cornerRadius = 12 * dp
                if (selected) {
                    setColor(Color.argb(40, 0xE0, 0x70, 0x8A))
                    setStroke(px(2f), ACCENT)
                } else {
                    setColor(Color.argb(14, 0xE0, 0x70, 0x8A))
                }
            }
            isClickable = true
            isFocusable = true
            contentDescription = info.menuLabel
            setOnClickListener { pick(info.key) }
        }
        val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, thumbH)
        }
        box.addView(image)
        box.addView(TextView(context).apply {
            text = info.label
            textSize = 10f
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, px(4f), 0, 0)
            if (selected) setTypeface(typeface, Typeface.BOLD)
        })
        return box to image
    }

    companion object {
        private const val COLS = 4
        private const val THUMB_DP = 96f
        private const val ACCENT = 0xFFE0708A.toInt()
    }
}
