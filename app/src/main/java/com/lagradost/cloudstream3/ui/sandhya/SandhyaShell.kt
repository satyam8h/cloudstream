package com.lagradost.cloudstream3.ui.sandhya

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.lagradost.cloudstream3.ui.music.SynkaPalette

/**
 * Phase 1a: restyles the existing bottom bar into the Sandhya floating bar, only when the
 * New UI switch is on. Navigation behaviour is untouched: it is the same bar, the same menu
 * and the same listeners, so every tab works exactly as before. Phones only.
 *
 * This is tint only (no backdrop blur yet) and it floats over the screen edge, but the page
 * above it still ends at the bar. Content flowing under the bar comes with the Compose shell.
 */
object SandhyaShell {
    fun skinBottomBar(bar: BottomNavigationView) {
        val dp = bar.resources.displayMetrics.density
        fun px(value: Int) = (value * dp).toInt()

        val spec = SandhyaGlass.spec(GlassStrength.Frosted, blurAvailable = false)
        bar.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 28 * dp
            setColor(spec.fill.toArgb())
            setStroke(px(1), SynkaPalette.WarmWhite.copy(alpha = 0.14f).toArgb())
        }
        bar.outlineProvider = ViewOutlineProvider.BACKGROUND
        bar.clipToOutline = true
        bar.elevation = 0f

        val checked = intArrayOf(android.R.attr.state_checked)
        val other = intArrayOf()
        val tint = ColorStateList(
            arrayOf(checked, other),
            intArrayOf(SynkaPalette.AuroraRose.toArgb(), SynkaPalette.SoftSilver.toArgb())
        )
        bar.itemIconTintList = tint
        bar.itemTextColor = tint
        val rose: Color = SynkaPalette.AuroraRose
        bar.itemActiveIndicatorColor = ColorStateList.valueOf(rose.copy(alpha = 0.18f).toArgb())
        bar.itemRippleColor = ColorStateList.valueOf(rose.copy(alpha = 0.12f).toArgb())

        val inset = px(12)
        (bar.layoutParams as? ViewGroup.MarginLayoutParams)?.let { params ->
            params.setMargins(inset, params.topMargin, inset, inset)
            params.height = px(64)
            bar.layoutParams = params
        }
    }

    /** True when the switch is on and the bar should get the Sandhya look. */
    fun shouldSkin(view: View): Boolean = SandhyaFlags.isNewUiEnabled(view.context)
}
