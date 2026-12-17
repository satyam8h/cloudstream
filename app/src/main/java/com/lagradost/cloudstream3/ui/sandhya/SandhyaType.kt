package com.lagradost.cloudstream3.ui.sandhya

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Type scale. UI text uses the system sans (fast, covers every script). Display text uses the
 * system serif for now; a bundled serif and a matching Devanagari serif are chosen after
 * samples are seen on a phone and licences are checked. Titles that come from extensions
 * should use [body] or [title], never [display].
 */
object SandhyaType {
    val display = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp,
    )
    val title = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    )
    val body = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
    )
    val bodyStrong = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    )
    val caption = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    )

    /** Times and counts. Tabular figures so digits do not jitter while they change. */
    val numeric = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum",
    )
}
