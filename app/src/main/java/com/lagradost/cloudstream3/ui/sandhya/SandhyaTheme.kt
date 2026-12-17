package com.lagradost.cloudstream3.ui.sandhya

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.preference.PreferenceManager

val LocalSandhyaColors = staticCompositionLocalOf { SandhyaColors.Dusk }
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
        LocalSandhyaColors provides SandhyaColors.Dusk,
        LocalGlassSetting provides glassSetting,
        LocalGlassTier provides tier,
        content = content,
    )
}

/**
 * The switch for the new UI, and the user's Glass setting. The new UI stays off by default
 * until it matches the old one (Phase 5), so the old screens keep working until then.
 * There is no settings screen for these yet; Phase 1 adds the entry.
 */
object SandhyaFlags {
    private const val KEY_NEW_UI = "synka_new_ui_enabled"
    private const val KEY_GLASS = "synka_glass_setting"

    private fun prefs(context: Context) =
        PreferenceManager.getDefaultSharedPreferences(context)

    fun isNewUiEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NEW_UI, false)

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
