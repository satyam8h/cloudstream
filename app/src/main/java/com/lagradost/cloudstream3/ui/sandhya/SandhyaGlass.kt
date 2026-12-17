package com.lagradost.cloudstream3.ui.sandhya

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.ui.music.SynkaGlass
import com.lagradost.cloudstream3.ui.music.SynkaPalette

/** How strong a glass panel is meant to be. */
enum class GlassStrength { Clear, Frosted, Solid }

/** The user's "Glass" setting. [Off] makes every panel solid. */
enum class GlassSetting { Clear, Frosted, Off }

/** What the phone can do: Android 13+ everything, Android 12 blur only, below that no blur. */
enum class GlassTier { Full, Blur, Scrim }

/** The look of one panel. [blurRadius] is applied once a backdrop blur is wired (Phase 1). */
@Immutable
data class GlassSpec(
    val strength: GlassStrength,
    val fill: Color,
    val edgeTop: Color,
    val edgeBottom: Color,
    val blurRadius: Dp,
)

object SandhyaGlass {
    /**
     * Flipped to true in Phase 1, when a backdrop blur library is added. Until then every panel
     * is tint only, which is the harder case for legibility, so what is tuned now stays safe.
     */
    const val BACKDROP_BLUR_WIRED = false

    fun tierFor(sdk: Int = Build.VERSION.SDK_INT): GlassTier = when {
        sdk >= 33 -> GlassTier.Full
        sdk >= 31 -> GlassTier.Blur
        else -> GlassTier.Scrim
    }

    fun blurAvailable(tier: GlassTier): Boolean = BACKDROP_BLUR_WIRED && tier != GlassTier.Scrim

    /**
     * Picks the strength actually drawn. Off means Solid. A Frosted setting caps Clear at
     * Frosted. Without blur, Clear becomes Frosted, because a light tint with no blur lets
     * text behind the panel show through.
     */
    fun resolve(
        requested: GlassStrength,
        setting: GlassSetting,
        blurAvailable: Boolean,
    ): GlassStrength {
        if (setting == GlassSetting.Off) return GlassStrength.Solid
        var strength = requested
        if (strength == GlassStrength.Clear && (setting == GlassSetting.Frosted || !blurAvailable)) {
            strength = GlassStrength.Frosted
        }
        return strength
    }

    /**
     * Tint values are starting points (Clear about 30%, Frosted about 65%) and are tuned on a
     * real phone in daylight. Frosted without blur is a near-opaque scrim (92%).
     */
    fun spec(strength: GlassStrength, blurAvailable: Boolean): GlassSpec = when (strength) {
        GlassStrength.Clear -> GlassSpec(
            strength, SynkaPalette.Ink.copy(alpha = 0.30f),
            SynkaGlass.EdgeTop, SynkaGlass.EdgeBottom, 12.dp,
        )
        GlassStrength.Frosted -> GlassSpec(
            strength, SynkaPalette.SheetInk.copy(alpha = if (blurAvailable) 0.65f else 0.92f),
            SynkaGlass.EdgeTop, SynkaGlass.EdgeBottom, 28.dp,
        )
        GlassStrength.Solid -> GlassSpec(
            strength, SynkaPalette.SheetInk,
            SynkaGlass.Hairline, SynkaGlass.Hairline, 0.dp,
        )
    }
}

/** The look for a panel of the [requested] strength, after the user's setting and the device tier. */
@Composable
fun rememberGlass(requested: GlassStrength): GlassSpec {
    val setting = LocalGlassSetting.current
    val tier = LocalGlassTier.current
    return remember(requested, setting, tier) {
        val blur = SandhyaGlass.blurAvailable(tier)
        SandhyaGlass.spec(SandhyaGlass.resolve(requested, setting, blur), blur)
    }
}

/** Draws a glass panel: clipped to [shape], filled, with a light top edge. */
fun Modifier.sandhyaSurface(shape: Shape, spec: GlassSpec): Modifier = this
    .clip(shape)
    .background(spec.fill)
    .border(
        width = 1.dp,
        brush = Brush.verticalGradient(listOf(spec.edgeTop, spec.edgeBottom)),
        shape = shape,
    )
