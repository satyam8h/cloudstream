package com.lagradost.cloudstream3.ui.sandhya

import androidx.compose.foundation.background
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.lagradost.cloudstream3.ui.music.SynkaPalette

/**
 * Sandhya ("dusk"): near-black canvas, warm white type, and one sky gradient taken from the
 * Synka Aurora logo. The raw colours live in [SynkaPalette] so Music and the new screens
 * share one source; this class gives them role names.
 *
 * Contrast against [canvas] (WCAG, computed): text 18.0, textQuiet 8.3, accent 7.6,
 * destructive 4.8. White text ON destructive is only 3.7, so it carries icons, not small text.
 */
@Immutable
data class SandhyaColors(
    /** App background, the deepest layer */
    val canvas: Color,
    /** Cards and rows */
    val ink: Color,
    /** Sheets and dialogs */
    val sheet: Color,
    /** Primary text */
    val text: Color,
    /** Secondary text */
    val textQuiet: Color,
    /** The one solid accent: selected tab, toggles, links */
    val accent: Color,
    /** Destructive actions and master switches. Icons and large text only. */
    val destructive: Color,
    /** 1 dp borders */
    val hairline: Color,
) {
    companion object {
        val Dusk = SandhyaColors(
            canvas = SynkaPalette.Void,
            ink = SynkaPalette.Ink,
            sheet = SynkaPalette.SheetInk,
            text = SynkaPalette.WarmWhite,
            textQuiet = SynkaPalette.SoftSilver,
            accent = SynkaPalette.AuroraRose,
            destructive = SynkaPalette.SindoorCrimson,
            hairline = Color.White.copy(alpha = 0.10f),
        )
    }
}

/**
 * The dusk gradient (gold, rose, lilac). Used only for the play button, the played part of
 * the scrubber and the Now Playing ring. Nowhere else, or it stops meaning "play".
 */
val SandhyaDusk: Brush = Brush.horizontalGradient(
    listOf(SynkaPalette.AuroraGold, SynkaPalette.AuroraRoseLight, SynkaPalette.AuroraLilac)
)

/** Fills a shape with the dusk gradient. Put dark text (canvas colour) on top. */
fun Modifier.sandhyaDuskFill(): Modifier = this.background(SandhyaDusk)
