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
 * The Synka "Mor" look (Dec 2026). The colours no longer come from the logo.
 *
 * Raat: a blue-tinted charcoal, not pure black, to avoid OLED smear and harsh contrast.
 * Chandan: a sandalwood off-white for text, not pure white, which glares on dark screens.
 * Mor: one peacock-teal accent. Teal is the colour that sits opposite skin tones, so it
 * frames posters instead of fighting them, and the big streaming apps lead with red, blue
 * or purple-pink, not teal.
 * Danger is functional only (delete, master switches), never decoration.
 *
 * Contrast on Raat (WCAG): Chandan 15.5, SoftSilver 8.2, Mor 8.8. Raat text on Mor 8.8.
 */
object SynkaPalette {
    val Raat = Color(0xFF0D1014)
    val Ink = Color(0xFF14181D)
    val SheetInk = Color(0xFF1B2027)
    val Chandan = Color(0xFFEEE7DC)
    val SoftSilver = Color(0xFFA3ABB4)
    val Mor = Color(0xFF3CC1C7)
    val MorLight = Color(0xFF8FDCDF)
    val Danger = Color(0xFFE5484D)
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
        primaryText = SynkaPalette.Chandan,
        secondaryText = SynkaPalette.SoftSilver,
        activeAccent = SynkaPalette.Mor,
        activeAccentStrong = SynkaPalette.MorLight,
        masterActiveSwitch = SynkaPalette.Danger,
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

/** Solid accent fill for selected pills and primary buttons. Put Raat-coloured text on it. */
fun Modifier.synkaAccentFill(colors: SynkaColors): Modifier = this.background(colors.activeAccent)

/** Deep canvas with slow colour glows that the glass panels sit on. */
@androidx.compose.runtime.Composable
fun SynkaAmbientBackground(modifier: Modifier = Modifier) {
    // Two faint lights, so the canvas has depth without colouring the screen
    val glows: List<Pair<Color, Offset>> = listOf(
        SynkaPalette.Mor.copy(alpha = 0.07f) to Offset(0.08f, 0.0f),
        SynkaPalette.Chandan.copy(alpha = 0.035f) to Offset(0.95f, 1.0f)
    )
    Canvas(modifier = modifier) {
        drawRect(
            Brush.verticalGradient(listOf(Color(0xFF10141A), SynkaPalette.Raat, Color(0xFF0B0E12)))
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
