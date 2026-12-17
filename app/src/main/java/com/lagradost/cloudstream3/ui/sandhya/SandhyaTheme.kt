package com.lagradost.cloudstream3.ui.sandhya

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.preference.PreferenceManager

val LocalSandhyaColors = staticCompositionLocalOf { SandhyaColors.Mor }
val LocalGlassSetting = staticCompositionLocalOf { GlassSetting.Frosted }
val LocalGlassTier = staticCompositionLocalOf { SandhyaGlass.tierFor() }

/** Short way to read the current Sandhya values inside a composable. */
object Sandhya {
    val colors: SandhyaColors
        @Composable @ReadOnlyComposable get() = LocalSandhyaColors.current
}

/** Wraps a screen in the Sandhya look. [glassSetting] normally comes from [SandhyaFlags]. */
@Composable
fun SandhyaTheme(
    glassSetting: GlassSetting = GlassSetting.Frosted,
    tier: GlassTier = SandhyaGlass.tierFor(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalSandhyaColors provides SandhyaColors.Mor,
        LocalGlassSetting provides glassSetting,
        LocalGlassTier provides tier,
        content = content,
    )
}

/**
 * The switch for the new UI, and the user's Glass setting. The new UI is ON by default
 * (Satyam's call, 17 Dec 2026). The only way back to the old UI is the hidden switch in the
 * debug-only Sandhya gallery; release builds have no entry for it.
 */
object SandhyaFlags {
    private const val KEY_NEW_UI = "synka_new_ui_enabled"
    private const val KEY_GLASS = "synka_glass_setting"

    private fun prefs(context: Context) =
        PreferenceManager.getDefaultSharedPreferences(context)

    fun isNewUiEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NEW_UI, true)

    fun setNewUiEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NEW_UI, enabled).apply()
    }

    fun glassSetting(context: Context): GlassSetting {
        val saved = prefs(context).getString(KEY_GLASS, null) ?: return GlassSetting.Frosted
        return GlassSetting.values().firstOrNull { it.name == saved } ?: GlassSetting.Frosted
    }

    fun setGlassSetting(context: Context, setting: GlassSetting) {
        prefs(context).edit().putString(KEY_GLASS, setting.name).apply()
    }
}
