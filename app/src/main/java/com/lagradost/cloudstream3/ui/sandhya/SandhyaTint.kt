package com.lagradost.cloudstream3.ui.sandhya

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import com.lagradost.cloudstream3.ui.music.SynkaPalette
import kotlin.math.pow

/** WCAG relative luminance of an opaque colour. */
fun relativeLuminance(color: Color): Float {
    fun channel(v: Float): Float =
        if (v <= 0.03928f) v / 12.92f else ((v + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
    return 0.2126f * channel(color.red) + 0.7152f * channel(color.green) + 0.0722f * channel(color.blue)
}

/**
 * WCAG contrast ratio of [foreground] on [background], from 1.0 to 21.0.
 * A translucent foreground is first composited over the background.
 */
fun contrastRatio(foreground: Color, background: Color): Float {
    val fg = foreground.compositeOver(background)
    val a = relativeLuminance(fg)
    val b = relativeLuminance(background)
    val lighter = maxOf(a, b)
    val darker = minOf(a, b)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/** A background colour made from artwork, and how much of the artwork colour it contains. */
data class ArtworkTint(val color: Color, val mix: Float, val contrast: Float)

/**
 * Mixes one colour from a title's or track's artwork into the dark canvas.
 *
 * The mix never goes above [maxMix] (25%), and is reduced step by step until the text colour
 * keeps at least [minContrast] (4.5, the WCAG AA level for body text) on the result.
 */
fun artworkTint(
    artwork: Color,
    base: Color = SynkaPalette.Void,
    text: Color = SynkaPalette.WarmWhite,
    maxMix: Float = 0.25f,
    minContrast: Float = 4.5f,
): ArtworkTint {
    val opaqueArtwork = artwork.copy(alpha = 1f)
    var mix = maxMix.coerceIn(0f, 0.25f)
    var result = lerp(base, opaqueArtwork, mix)
    while (mix > 0f && contrastRatio(text, result) < minContrast) {
        mix = (mix - 0.025f).coerceAtLeast(0f)
        result = lerp(base, opaqueArtwork, mix)
    }
    return ArtworkTint(result, mix, contrastRatio(text, result))
}
