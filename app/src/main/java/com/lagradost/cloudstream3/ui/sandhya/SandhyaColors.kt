package com.lagradost.cloudstream3.ui.sandhya

import androidx.compose.foundation.background
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.lagradost.cloudstream3.ui.music.SynkaPalette

/**
 * The Synka "Mor" palette with role names. The raw colours live in [SynkaPalette] so Music and
 * the new screens share one source.
 *
 * Contrast against [canvas] (WCAG, computed): text 15.5, textQuiet 8.2, accent 8.8,
 * destructive 4.9. Text ON destructive is only 3.2, so it carries icons, not text.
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
    /** The one accent (peacock teal): play, selected tab, toggles, links */
    val accent: Color,
    /** Destructive actions and master switches. Icons and large text only. */
    val destructive: Color,
    /** 1 dp borders */
    val hairline: Color,
) {
    companion object {
        val Mor = SandhyaColors(
            canvas = SynkaPalette.Raat,
            ink = SynkaPalette.Ink,
            sheet = SynkaPalette.SheetInk,
            text = SynkaPalette.Chandan,
            textQuiet = SynkaPalette.SoftSilver,
            accent = SynkaPalette.Mor,
            destructive = SynkaPalette.Danger,
            hairline = Color.White.copy(alpha = 0.10f),
        )
    }
}

/** Solid accent fill for the play button and selected pills. Put canvas-coloured text on it. */
fun Modifier.sandhyaAccentFill(): Modifier = this.background(SynkaPalette.Mor)
