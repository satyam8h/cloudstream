package com.lagradost.cloudstream3.ui.sandhya

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

object SandhyaShapes {
    /** Posters are 2:3 */
    const val POSTER_RATIO = 2f / 3f

    val poster = RoundedCornerShape(14.dp)
    val card = RoundedCornerShape(20.dp)
    val sheetTop = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val tabBar = RoundedCornerShape(28.dp)
    val pill = RoundedCornerShape(50)
}

object SandhyaSpacing {
    val xs = 4.dp
    val s = 8.dp
    val m = 16.dp
    val l = 24.dp
    val xl = 32.dp

    /** The floating tab bar sits this far in from the screen edges */
    val tabBarInset = 12.dp
}

/**
 * Motion uses springs, not fixed-length tweens. Apart from the launch animation and shared
 * element transitions, nothing should take longer than [MAX_UI_MS].
 */
object SandhyaMotion {
    const val LAUNCH_MS = 1200
    const val MAX_UI_MS = 400

    /** Default for movement: settles gently, no visible overshoot */
    fun <T> soft(): SpringSpec<T> =
        spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)

    /** For small things: toggles, chips, press feedback */
    fun <T> snappy(): SpringSpec<T> =
        spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium)
}
