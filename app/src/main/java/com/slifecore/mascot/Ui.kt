package com.slifecore.mascot

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/**
 * 設定画面の見た目の部品（色・ボタン・カード・チップ）。
 * 色は res/values/colors.xml（明るいとき）と res/values-night/colors.xml（ダークモード）から読む。
 */
class Ui(private val context: Context) {
    val dp = context.resources.displayMetrics.density
    fun px(v: Float) = (v * dp).roundToInt()
    fun px(v: Int) = px(v.toFloat())

    fun color(id: Int) = ContextCompat.getColor(context, id)

    val bg get() = color(R.color.bg)
    val surface get() = color(R.color.surface)
    val surfaceTint get() = color(R.color.surface_tint)
    val line get() = color(R.color.line)
    val text get() = color(R.color.text)
    val textSub get() = color(R.color.text_sub)
    val accent get() = color(R.color.accent)
    val accentSoft get() = color(R.color.accent_soft)
    val onAccent get() = color(R.color.on_accent)
    val ok get() = color(R.color.ok)
    val okSoft get() = color(R.color.ok_soft)
    val warn get() = color(R.color.warn)
    val warnSoft get() = color(R.color.warn_soft)

    val isNight: Boolean
        get() = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun rounded(fill: Int, radiusDp: Float, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = radiusDp * dp
        setColor(fill)
        if (stroke != null) setStroke(px(1), stroke)
    }

    enum class Style { PRIMARY, TONAL, OUTLINE }

    /** まるいボタン。PRIMARY：ピンクの地に白文字、TONAL：うすいピンク、OUTLINE：枠だけ */
    fun button(text: String, style: Style = Style.TONAL, onClick: () -> Unit): Button = Button(context).apply {
        this.text = text
        isAllCaps = false
        stateListAnimator = null
        elevation = 0f
        gravity = Gravity.CENTER
        minHeight = px(if (style == Style.PRIMARY) 52 else 42)
        minimumHeight = minHeight
        minWidth = 0
        minimumWidth = 0
        setPadding(px(16), px(8), px(16), px(8))
        textSize = if (style == Style.PRIMARY) 16f else 14f
        if (style == Style.PRIMARY) setTypeface(typeface, Typeface.BOLD)
        val fill: Int
        val fg: Int
        var stroke: Int? = null
        when (style) {
            Style.PRIMARY -> {
                fill = accent
                fg = onAccent
            }
            Style.TONAL -> {
                fill = accentSoft
                fg = if (isNight) this@Ui.text else accentDark()
            }
            Style.OUTLINE -> {
                fill = Color.TRANSPARENT
                fg = textSub
                stroke = line
            }
        }
        val shape = rounded(fill, 999f, stroke)
        val mask = rounded(Color.WHITE, 999f)
        background = RippleDrawable(ColorStateList.valueOf(Color.argb(40, 0, 0, 0)), shape, mask)
        setTextColor(fg)
        setOnClickListener { onClick() }
    }

    /** 押せないときは、うすくする */
    fun setEnabled(v: View, enabled: Boolean) {
        v.isEnabled = enabled
        v.alpha = if (enabled) 1f else 0.4f
    }

    /** 明るいときのうすいピンクのボタンの文字色（ピンクより少し濃く、読みやすく） */
    private fun accentDark() = Color.rgb(0xC2, 0x4E, 0x6B)

    /** 白い（ダークモードでは暗い）カード */
    fun card(parent: LinearLayout, topMarginDp: Int = 10): LinearLayout {
        val c = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(16), px(18), px(16))
            background = rounded(surface, 22f, line)
            elevation = if (isNight) 0f else 1.5f * dp
        }
        parent.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(topMarginDp)
            leftMargin = px(2)
            rightMargin = px(2)
        })
        return c
    }

    /** 見出し（絵文字＋ことば） */
    fun header(parent: LinearLayout, emoji: String, text: String) {
        parent.addView(TextView(context).apply {
            this.text = "$emoji  $text"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(this@Ui.text)
            setPadding(px(6), px(26), 0, px(2))
        })
    }

    fun title(text: String, sizeSp: Float = 16f) = TextView(context).apply {
        this.text = text
        textSize = sizeSp
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(this@Ui.text)
    }

    fun body(text: String = "", sizeSp: Float = 15f) = TextView(context).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(this@Ui.text)
    }

    fun note(text: String) = TextView(context).apply {
        this.text = text
        textSize = 13f
        setTextColor(textSub)
        setLineSpacing(0f, 1.15f)
        setPadding(0, px(4), 0, px(4))
    }

    /** 小さな丸いラベル（「許可されています」など） */
    fun chip(text: String = "") = TextView(context).apply {
        this.text = text
        textSize = 12f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(px(10), px(3), px(10), px(3))
    }

    fun setChip(chip: TextView, text: String, fg: Int, fill: Int) {
        chip.text = text
        chip.setTextColor(fg)
        chip.background = rounded(fill, 999f)
    }

    /** ボタンを横に並べる（同じ幅で、あいだを少し空ける） */
    fun row(vararg views: View) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, px(4), 0, px(4))
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) leftMargin = px(8)
            })
        }
    }

    fun space(heightDp: Int) = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, px(heightDp))
    }

    fun full(v: View, topDp: Int = 6) = v.also {
        it.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(topDp)
        }
    }
}
