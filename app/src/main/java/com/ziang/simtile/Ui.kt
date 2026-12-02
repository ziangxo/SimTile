package com.ziang.simtile

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * 轻量 UI 工具：全部用 GradientDrawable 代码绘制，零图片资源、零额外布局 XML，
 * 以最小资源占用实现卡片化设计。
 */
object Ui {
    fun dp(c: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()

    /** 圆角矩形 drawable */
    private fun round(c: Context, fill: Int, stroke: Int?, strokePx: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(c, radius).toFloat()
            setColor(ContextCompat.getColor(c, fill))
            if (stroke != null) setStroke(dp(c, strokePx), ContextCompat.getColor(c, stroke))
        }

    /** 白底卡片：浅边框 + 圆角 */
    fun cardBg(c: Context): GradientDrawable = round(c, R.color.white, R.color.card_border, 1, 14)

    /** 主按钮：填充蓝底圆角 */
    fun primaryButton(c: Context): GradientDrawable = round(c, R.color.accent, null, 0, 10)

    /** 次按钮：描边圆角 */
    fun secondaryButton(c: Context): GradientDrawable =
        round(c, R.color.white, R.color.accent, 1, 10)

    /** 状态徽章：绿/灰/橙底圆角小标签 */
    fun badgeBg(c: Context, kind: BadgeKind): GradientDrawable = when (kind) {
        BadgeKind.ON -> round(c, R.color.success_bg, null, 0, 6)
        BadgeKind.OFF -> round(c, R.color.chip_bg, null, 0, 6)
        BadgeKind.WARN -> round(c, R.color.warn_bg, null, 0, 6)
    }

    enum class BadgeKind { ON, OFF, WARN }

    /** 卡片容器 */
    fun card(c: Context): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg(c)
        val p = dp(c, 16)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(c, 12) }
    }

    /** 页内小标题 */
    fun sectionTitle(c: Context, text: String): TextView = TextView(c).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(ContextCompat.getColor(c, R.color.text_primary))
        typeface = Typeface.DEFAULT_BOLD
        val p = dp(c, 18)
        setPadding(0, p, 0, dp(c, 2))
    }

    /** 说明文字 */
    fun hint(c: Context, text: String, sizeSp: Float = 12f): TextView = TextView(c).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(ContextCompat.getColor(c, R.color.text_tertiary))
        setPadding(0, dp(c, 4), 0, 0)
        setLineSpacing(dp(c, 3).toFloat(), 1f)
    }

    /** 主/次按钮统一样式 */
    fun styleButton(c: Context, btn: Button, primary: Boolean) {
        btn.isAllCaps = false
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        btn.background = if (primary) primaryButton(c) else secondaryButton(c)
        btn.setTextColor(ContextCompat.getColor(c, if (primary) R.color.white else R.color.accent))
        val p = dp(c, 10)
        btn.setPadding(p, dp(c, 8), p, dp(c, 8))
        btn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(c, 10) }
    }

    /** 水平状态行：左侧文字 + 右侧徽章 */
    fun statusRow(c: Context, label: String): Pair<LinearLayout, TextView> {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val labelView = TextView(c).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(ContextCompat.getColor(c, R.color.text_primary))
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val badge = badge(c)
        row.addView(labelView)
        row.addView(badge)
        return Pair(row, badge)
    }

    /** 状态徽章 TextView */
    fun badge(c: Context): TextView = TextView(c).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        val h = dp(c, 5)
        setPadding(dp(c, 10), h, dp(c, 10), h)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    fun setBadge(c: Context, badge: TextView, text: String, kind: BadgeKind) {
        badge.text = text
        badge.background = badgeBg(c, kind)
        badge.setTextColor(ContextCompat.getColor(c, when (kind) {
            BadgeKind.ON -> R.color.success
            BadgeKind.OFF -> R.color.text_tertiary
            BadgeKind.WARN -> R.color.warn
        }))
    }

    /** 分隔线 */
    fun divider(c: Context): View = View(c).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 1)
        ).apply { topMargin = dp(c, 14); bottomMargin = dp(c, 2) }
        setBackgroundColor(ContextCompat.getColor(c, R.color.divider))
    }
}
