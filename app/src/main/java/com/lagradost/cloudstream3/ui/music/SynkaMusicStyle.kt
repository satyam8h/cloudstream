package com.lagradost.cloudstream3.ui.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import kotlin.math.max

/**
 * The Synka "Aurora glass" look, brought over from synka-studio for the Music tab.
 * Synka blurred the list behind its glass with the haze library; here the glass is a
 * translucent fill with a light top edge, so no new library is needed.
 */
object SynkaPalette {
    val SindoorCrimson = Color(0xFFE63946)
    val Void = Color(0xFF07070B)
    val Ink = Color(0xFF0E0E14)
    val SheetInk = Color(0xFF15151D)
    val WarmWhite = Color(0xFFF5F2EB)
    val SoftSilver = Color(0xFFA7A5AE)
    val AuroraGold = Color(0xFFFFD983)
    val AuroraRose = Color(0xFFF2799B)
    val AuroraRoseLight = Color(0xFFFFB8CA)
    val AuroraViolet = Color(0xFF7B6CFF)
    val AuroraLilac = Color(0xFFC3B6FF)
}

object SynkaGlass {
    val Fill = Color.White.copy(alpha = 0.065f)
    val FillStrong = Color.White.copy(alpha = 0.11f)
    val Hairline = Color.White.copy(alpha = 0.10f)
    val EdgeTop = Color.White.copy(alpha = 0.24f)
    val EdgeBottom = Color.White.copy(alpha = 0.04f)
    val Sheen = Color.White.copy(alpha = 0.05f)
}

@Immutable
data class SynkaColors(
    val background: Color,
    val surface: Color,
    val elevatedSurface: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val activeAccent: Color,
    val activeAccentStrong: Color,
    val masterActiveSwitch: Color,
    val hairline: Color,
    val sheet: Color
)

val LocalSynkaColors = staticCompositionLocalOf {
    SynkaColors(
        background = SynkaPalette.Ink,
        surface = SynkaGlass.Fill,
        elevatedSurface = SynkaGlass.FillStrong,
        primaryText = SynkaPalette.WarmWhite,
        secondaryText = SynkaPalette.SoftSilver,
        activeAccent = SynkaPalette.AuroraRose,
        activeAccentStrong = SynkaPalette.AuroraRoseLight,
        masterActiveSwitch = SynkaPalette.SindoorCrimson,
        hairline = SynkaGlass.Hairline,
        sheet = SynkaPalette.SheetInk
    )
}

/** Frosted glass panel. [strong] is a brighter fill for floating parts like the mini player. */
fun Modifier.synkaGlass(shape: Shape, strong: Boolean = false): Modifier {
    val fill = if (strong) SynkaGlass.FillStrong else SynkaGlass.Fill
    return this.clip(shape)
        .background(if (strong) SynkaPalette.SheetInk.copy(alpha = 0.92f) else Color.Transparent)
        .background(fill)
        .background(Brush.verticalGradient(0f to SynkaGlass.Sheen, 0.55f to Color.Transparent))
        .border(
            width = 1.dp,
            brush = Brush.verticalGradient(listOf(SynkaGlass.EdgeTop, SynkaGlass.EdgeBottom)),
            shape = shape
        )
}

/** Accent fill for selected pills and primary buttons, in the Aurora logo's colours. */
@Suppress("UNUSED_PARAMETER")
fun Modifier.synkaAccentFill(colors: SynkaColors): Modifier = this.background(
    Brush.horizontalGradient(
        listOf(SynkaPalette.AuroraGold, SynkaPalette.AuroraRoseLight, SynkaPalette.AuroraLilac)
    )
)

/** Deep canvas with slow colour glows that the glass panels sit on. */
@androidx.compose.runtime.Composable
fun SynkaAmbientBackground(modifier: Modifier = Modifier) {
    val glows: List<Pair<Color, Offset>> = listOf(
        Color(0xFFE9A84E).copy(alpha = 0.20f) to Offset(0.05f, 0.02f),
        Color(0xFFE0607F).copy(alpha = 0.15f) to Offset(1.05f, 0.36f),
        Color(0xFF5B4CD8).copy(alpha = 0.13f) to Offset(0.18f, 1.02f)
    )
    Canvas(modifier = modifier) {
        drawRect(
            Brush.verticalGradient(listOf(Color(0xFF0D0B10), SynkaPalette.Void, Color(0xFF09080C)))
        )
        val radius = max(size.width, size.height) * 0.62f
        glows.forEach { (color, rel) ->
            val center = Offset(size.width * rel.x, size.height * rel.y)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color, Color.Transparent),
                    center = center,
                    radius = radius
                ),
                radius = radius,
                center = center
            )
        }
    }
}
