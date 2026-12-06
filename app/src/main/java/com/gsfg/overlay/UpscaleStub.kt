package com.gsfg.overlay

import android.content.Context
import com.gsfg.core.Fx
import com.gsfg.core.Settings
import com.gsfg.core.UpscaleService

/**
 * The small surface the config screen uses to talk to the running service.
 *
 * Exists so the UI never reaches into the service's fields directly. A screen that set a service
 * field without telling the render loop would look like it worked and change nothing, which is the
 * failure this indirection exists to make impossible to write by accident.
 *
 * Named for what it is: a thin adapter, not a stub of unimplemented behaviour. Every method here
 * has an effect.
 */
internal object UpscaleStub {

    fun start(context: Context) {
        // The Activity owns the projection consent dialog; the service cannot raise it itself.
        (context as? com.gsfg.MainActivity)?.requestCapture()
        if (context !is com.gsfg.MainActivity) {
            // From the overlay there is no activity to ask for consent, so this is a no-op with a
            // reason rather than a silent failure.
            UpscaleService.lastError =
                "start the capture from the app's main screen: the consent dialog needs an Activity"
        }
    }

    fun stop(context: Context) {
        UpscaleService.stop(context)
    }

    /** The render loop reads this on the next frame, so no restart is needed. */
    fun applyMultiplier(multiplier: Int) {
        UpscaleService.setMultiplier(multiplier)
    }

    /**
     * Apply a preset to the settings the renderer actually reads.
     *
     * A preset is a bundle, so choosing one must move every control it stands for. Leaving any of
     * them behind would mean the preset's name described a state the pipeline was not in.
     */
    fun applyPreset(index: Int) {
        val preset = Fx.PRESETS[index.coerceIn(0, Fx.PRESETS.lastIndex)].second
        Settings.set("preset", index.coerceIn(0, Fx.PRESETS.lastIndex))
        Settings.set("rcasStops", preset.rcasStops)
        Settings.set("enhancementLevel", preset.level)
        Settings.set("hdrToneMap", preset.toneStrength > 0.001f)
        Settings.set("crtEffect", preset.crtAmount > 0.001f)
        Settings.set("superResolution", preset.superResolution)
    }

    fun hudVisibility(show: Boolean) {
        UpscaleService.setHudVisible(show)
    }

    fun hudRestyle() {
        UpscaleService.restyleHud()
    }

    fun capturedPackage(): String = UpscaleService.capturedPackage

    /** Surface a message on the running service's error line, which the panel already shows. */
    fun report(message: String) {
        UpscaleService.lastError = message
    }

    /** Name the tracked app by hand: exact, unlike detection. */
    fun setTrackedPackage(name: String) {
        Settings.set("trackedPackage", name)
    }
}
