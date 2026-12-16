package com.lagradost.cloudstream3.ui.synka

import android.content.Context
import android.content.SharedPreferences
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * Synka's sound EQ (Svara) and video grade (Arka) for the app's video players.
 *
 * Holds one shared set of settings, saved between launches, and pushes them to every live
 * [SvaraAudio] processor and to the bound video view. The streaming player and the local
 * player both use CS3IPlayer, so both get the same EQ. The Music tab is left untouched,
 * so lossless music stays bit-exact.
 */
object SynkaFx {
    private const val PREFS = "synka_fx"
    private const val KEY_MASTER = "master_enabled"
    private const val KEY_GRADE = "grade_on"
    private const val KEY_ARKA = "arka"
    private const val KEY_SVARA = "svara"
    private const val KEY_PRESET = "preset_id"

    private var prefs: SharedPreferences? = null

    // Backing state; named apart from setMasterEnabled/setGradeOn to avoid a JVM setter clash
    private var masterState by mutableStateOf(true)
    private var gradeState by mutableStateOf(false)

    val isMasterEnabled: Boolean
        get() = masterState

    /** Video grade is off until the user turns it on or edits a colour, so video looks as before. */
    val isGradeOn: Boolean
        get() = gradeState

    var activeArka by mutableStateOf(ArkaParams())
        private set

    var activeSvara by mutableStateOf(SvaraParams())
        private set

    var activePresetId by mutableStateOf<String?>(SynkaBuiltInPresets.KORA.id)
        private set

    /** The video grade needs AGSL shaders, which Android has from version 13. */
    val canGradeVideo: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private val processors = mutableListOf<WeakReference<SvaraAudio>>()
    private var videoViewRef: WeakReference<View>? = null
    private var shader: Any? = null

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        try {
            masterState = p.getBoolean(KEY_MASTER, true)
            gradeState = p.getBoolean(KEY_GRADE, false)
            p.getString(KEY_ARKA, null)?.let { activeArka = ArkaParams.fromJson(JSONObject(it)) }
            p.getString(KEY_SVARA, null)?.let { activeSvara = SvaraParams.fromJson(JSONObject(it)) }
            activePresetId = p.getString(KEY_PRESET, SynkaBuiltInPresets.KORA.id)
        } catch (_: Exception) {
            // Broken saved settings fall back to flat
            activeArka = ArkaParams()
            activeSvara = SvaraParams()
        }
    }

    /** A new Svara processor for one player's audio sink, already set to the current EQ. */
    fun newAudioProcessor(context: Context): SvaraAudio {
        init(context)
        val processor = SvaraAudio()
        processor.updateParams(activeSvara, bypassed = !isMasterEnabled)
        synchronized(processors) {
            processors.removeAll { it.get() == null }
            processors.add(WeakReference(processor))
        }
        return processor
    }

    fun setMasterEnabled(enabled: Boolean) {
        if (isMasterEnabled == enabled) return
        masterState = enabled
        pushAudio()
        applyGrade()
        save()
    }

    fun setGradeOn(on: Boolean) {
        if (isGradeOn == on) return
        gradeState = on
        applyGrade()
        save()
    }

    fun updateArka(params: ArkaParams, clearPresetSelection: Boolean = true) {
        activeArka = params.normalized()
        if (clearPresetSelection) activePresetId = null
        gradeState = true
        applyGrade()
        save()
    }

    fun updateSvara(params: SvaraParams, clearPresetSelection: Boolean = true) {
        activeSvara = params.normalized()
        if (clearPresetSelection) activePresetId = null
        pushAudio()
        save()
    }

    fun allPresets(): List<SynkaPreset> = SynkaBuiltInPresets.ALL_PRESETS

    fun applyPreset(preset: SynkaPreset) {
        when (preset.domain) {
            PresetDomain.DISPLAY -> {
                activeArka = preset.arka.normalized()
                gradeState = true
            }

            PresetDomain.AUDIO -> activeSvara = preset.svara.normalized()
            PresetDomain.BOTH -> {
                activeArka = preset.arka.normalized()
                activeSvara = preset.svara.normalized()
            }
        }
        activePresetId = preset.id
        pushAudio()
        applyGrade()
        save()
    }

    fun resetToKora() = applyPreset(SynkaBuiltInPresets.KORA)

    /** Call with the player's video surface (a TextureView) so the grade can be drawn on it. */
    fun bindVideoView(view: View?) {
        val old = videoViewRef?.get()
        if (old != null && old !== view) clearGrade(old)
        videoViewRef = view?.let { WeakReference(it) }
        applyGrade()
    }

    fun unbindVideoView(view: View?) {
        val current = videoViewRef?.get()
        if (view == null || current === view) {
            current?.let { clearGrade(it) }
            videoViewRef = null
        }
    }

    private fun pushAudio() {
        val params = activeSvara
        val bypass = !isMasterEnabled
        synchronized(processors) {
            processors.removeAll { it.get() == null }
            processors.forEach { it.get()?.updateParams(params, bypass) }
        }
    }

    private fun applyGrade() {
        val view = videoViewRef?.get() ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (isMasterEnabled && isGradeOn) {
            setGrade(view, activeArka)
        } else {
            clearGrade(view)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun setGrade(view: View, params: ArkaParams) {
        try {
            val runtimeShader = (shader as? RuntimeShader)
                ?: ArkaShader.createRuntimeShader().also { shader = it }
            ArkaShader.bindUniforms(runtimeShader, params)
            view.setRenderEffect(
                RenderEffect.createRuntimeShaderEffect(runtimeShader, ArkaShader.INPUT_SHADER_NAME)
            )
            view.invalidate()
        } catch (_: Throwable) {
            // A device that can't run the shader just shows the video ungraded
            clearGrade(view)
        }
    }

    private fun clearGrade(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.setRenderEffect(null)
            view.invalidate()
        }
    }

    private fun save() {
        val p = prefs ?: return
        p.edit()
            .putBoolean(KEY_MASTER, isMasterEnabled)
            .putBoolean(KEY_GRADE, isGradeOn)
            .putString(KEY_ARKA, activeArka.toJson().toString())
            .putString(KEY_SVARA, activeSvara.toJson().toString())
            .putString(KEY_PRESET, activePresetId)
            .apply()
    }
}
