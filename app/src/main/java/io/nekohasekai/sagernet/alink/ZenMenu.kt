package io.nekohasekai.sagernet.alink

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.widget.LinearLayout
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import io.nekohasekai.sagernet.R

internal class ZenMenu(private val context: Context, private val zen: ZenSurface) {
    data class Entry(
        @param:StringRes val title: Int,
        val glyph: AlinkIcon,
        @param:StringRes val subtitle: Int? = null,
        val open: () -> Unit,
    )

    fun render(body: LinearLayout, sections: List<Entry>, quickAccess: List<Entry>, back: () -> Unit) = with(zen) {
        header(body, context.getString(R.string.zen_stage_menu), context.getString(R.string.zen_menu_subtitle), back)
        body.add(group(R.string.zen_menu_sections, AlinkIcon.MENU, sections), 16)
        body.add(group(R.string.zen_menu_quick, AlinkIcon.INFO, quickAccess), 12)
    }

    fun header(
        body: LinearLayout,
        title: CharSequence,
        subtitle: CharSequence? = null,
        back: () -> Unit,
        action: View? = null,
    ) = with(zen) {
        body.add(row().apply {
            minimumHeight = dp(54)
            addView(iconButton(AlinkIcon.BACK, context.getString(R.string.alink_ref_back), back),
                LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(zen.text(context.getString(R.string.zen_menu_brand), 12, ZenPalette.secondary, true).apply {
                letterSpacing = .1f
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = box(0xeefbf4e9.toInt(), 6)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            if (action != null) {
                addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
                addView(action, LinearLayout.LayoutParams(dp(48), dp(48)))
            }
        })
        body.add(display(title).apply {
            ViewCompat.setAccessibilityHeading(this, true)
        }, 12)
        body.addView(View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(ZenPalette.accent, Color.TRANSPARENT),
            )
        }, LinearLayout.LayoutParams(dp(66), dp(2)).apply { topMargin = dp(8) })
        if (subtitle != null) body.add(text(subtitle, 13, ZenPalette.secondary), 8)
        Unit
    }

    private fun group(@StringRes title: Int, glyph: AlinkIcon, entries: List<Entry>) = with(zen) {
        cardContainer().apply {
            add(row().apply {
                addView(icon(glyph, ZenPalette.ink), LinearLayout.LayoutParams(dp(21), dp(21)))
                addView(display(context.getString(title), 18).apply {
                    ViewCompat.setAccessibilityHeading(this, true)
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
            })
            entries.forEachIndexed { index, entry ->
                add(View(context).apply { setBackgroundColor(0x75cbbbad) }, top = if (index == 0) 9 else 0, height = 1)
                val subtitle = entry.subtitle?.let(context::getString).orEmpty()
                add(card(context.getString(entry.title), subtitle, entry.glyph, click = entry.open).apply {
                    background = RippleDrawable(ColorStateList.valueOf(0x26a72b26), null, box(Color.WHITE, 6))
                    setPadding(0, dp(10), 0, dp(10))
                })
            }
        }
    }
}
