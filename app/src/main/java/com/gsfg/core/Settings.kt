package com.gsfg.core

import android.content.Context
import android.content.SharedPreferences

/**
 * Every user-visible knob, in one place, persisted.
 *
 * Kept as a flat object of primitives on purpose. The panel, the HUD and the render loop all read
 * it from different threads, so each field is `@Volatile` and every write goes through
 * [Settings.set] which persists it. A setting that only lived in memory would silently revert on the
 * next service start, which for a control panel is worse than not having the control at all.
 *
 * Defaults are chosen so that the app does something sensible with no configuration: upscaling on,
 * motion interpolation off, HUD off.
 */
internal object Settings {

    const val PREFS = "gsfg.settings"

    // ---- capture / upscaling -------------------------------------------------------------
    @Volatile var upscaling = true
    @Volatile var frameGen = false
    @Volatile var neuralGen = false

    /** Frames synthesised per real frame, minus one: 1 = 2x, 2 = 3x, 3 = 4x. */
    @Volatile var multiplier = 1

    /** Which of the six quality presets is selected, by index into [PRESETS]. */
    @Volatile var preset = 4

    /** RCAS strength in the reference's units: 0 is maximum sharpening, 2 is minimum. */
    @Volatile var rcasStops = 0.35f

    // ---- graphics enhancement ------------------------------------------------------------
    @Volatile var superResolution = true
    @Volatile var crtEffect = false
    @Volatile var hdrToneMap = false

    /** The Graphics Enhancement level, 1..5. Selects a bundle of the effects above. */
    @Volatile var enhancementLevel = 3

    // ---- HUD -----------------------------------------------------------------------------
    @Volatile var hudEnabled = false

    /** 0 = Classic, 1 = Neon, 2 = Mono. */
    @Volatile var hudSkin = 0

    /** 0 = Soft, 1 = Mid, 2 = Vivid. */
    @Volatile var hudColor = 1

    /** 0 = Off, 1 = Soft, 2 = Strong. */
    @Volatile var hudOutline = 1

    /** HUD size as a percentage of its base size. */
    @Volatile var hudScale = 100

    /** HUD window opacity, 20..100 percent. */
    @Volatile var hudOpacity = 80

    @Volatile var hudVertical = false

    /** Corner of the screen the HUD sits in: 0 TL, 1 TR, 2 BL, 3 BR. */
    @Volatile var hudCorner = 1

    /**
     * The package being captured.
     *
     * Persisted because it survives restarts and the user may have set it by hand. Empty means
     * nothing has identified it yet, and the engine detector reports "unknown" rather than guessing.
     */
    @Volatile var trackedPackage = ""

    /**
     * Which metrics are enabled, by key. A missing key means the default, so adding a metric later
     * does not require migrating anyone's saved state.
     */
    @Volatile private var metricMask = 0b1111111111

    /** The six quality presets, named as the panel shows them. */
    val PRESETS = listOf("Eco", "Flow", "Bal", "Boost", "Clear", "Max")

    /**
     * All HUD metrics, in display order, with whether they can actually be measured.
     *
     * The two that cannot are listed rather than hidden. A row that explains why it is unavailable
     * is honest; a row that quietly shows zero, or inventing a number, is not. What they need is
     * either root (to read another process's GPU counters) or a Vulkan swapchain the app does not
     * own, and neither is available to a Play-Store app.
     */
    val METRICS = listOf(
        Metric("gpu_model", "GPU model", true),
        Metric("gpu_usage", "GPU usage", false),
        Metric("cpu_model", "CPU model", true),
        Metric("cpu_usage", "CPU usage", true),
        Metric("power", "Power", true),
        Metric("frame_rate", "Frame rate", true),
        Metric("frame_graph", "Frame graph", true),
        Metric("memory", "Memory used", true),
        Metric("rt", "Ray tracing", false),
        Metric("battery", "Battery", true),
    )

    data class Metric(val key: String, val label: String, val measurable: Boolean)

    fun metricEnabled(key: String): Boolean {
        val index = METRICS.indexOfFirst { it.key == key }
        if (index < 0) return false
        return (metricMask shr index) and 1 == 1
    }

    fun setMetric(key: String, on: Boolean) {
        val index = METRICS.indexOfFirst { it.key == key }
        if (index < 0) return
        metricMask = if (on) metricMask or (1 shl index) else metricMask and (1 shl index).inv()
    }

    /** How many extra frames to synthesise per real frame. */
    fun extraFrames(): Int = multiplier.coerceIn(0, 2) + 1

    // ---- persistence ---------------------------------------------------------------------

    private var prefs: SharedPreferences? = null

    /** Bind to storage and load. Call once, before anything reads a setting. */
    fun load(context: Context) {
        val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = store
        upscaling = store.getBoolean("upscaling", upscaling)
        frameGen = store.getBoolean("frameGen", frameGen)
        neuralGen = store.getBoolean("neuralGen", neuralGen)
        multiplier = store.getInt("multiplier", multiplier)
        preset = store.getInt("preset", preset)
        rcasStops = store.getFloat("rcasStops", rcasStops)
        superResolution = store.getBoolean("superResolution", superResolution)
        crtEffect = store.getBoolean("crtEffect", crtEffect)
        hdrToneMap = store.getBoolean("hdrToneMap", hdrToneMap)
        enhancementLevel = store.getInt("enhancementLevel", enhancementLevel)
        hudEnabled = store.getBoolean("hudEnabled", hudEnabled)
        hudSkin = store.getInt("hudSkin", hudSkin)
        hudColor = store.getInt("hudColor", hudColor)
        hudOutline = store.getInt("hudOutline", hudOutline)
        hudScale = store.getInt("hudScale", hudScale)
        hudOpacity = store.getInt("hudOpacity", hudOpacity)
        hudVertical = store.getBoolean("hudVertical", hudVertical)
        hudCorner = store.getInt("hudCorner", hudCorner)
        trackedPackage = store.getString("trackedPackage", trackedPackage) ?: ""
        metricMask = store.getInt("metricMask", 0b1111111111)
    }

    /** Persist one key. Called after each change rather than on exit: the process can die. */
    fun set(key: String, value: Any) {
        when (value) {
            is Boolean -> {
                when (key) {
                    "upscaling" -> upscaling = value
                    "frameGen" -> frameGen = value
                    "neuralGen" -> neuralGen = value
                    "superResolution" -> superResolution = value
                    "crtEffect" -> crtEffect = value
                    "hdrToneMap" -> hdrToneMap = value
                    "hudEnabled" -> hudEnabled = value
                    "hudVertical" -> hudVertical = value
                }
                prefs?.edit()?.putBoolean(key, value)?.apply()
            }
            is Int -> {
                when (key) {
                    "multiplier" -> multiplier = value
                    "preset" -> preset = value
                    "enhancementLevel" -> enhancementLevel = value
                    "hudSkin" -> hudSkin = value
                    "hudColor" -> hudColor = value
                    "hudOutline" -> hudOutline = value
                    "hudScale" -> hudScale = value
                    "hudOpacity" -> hudOpacity = value
                    "hudCorner" -> hudCorner = value
                    "metricMask" -> metricMask = value
                }
                prefs?.edit()?.putInt(key, value)?.apply()
            }
            is String -> {
                if (key == "trackedPackage") trackedPackage = value
                prefs?.edit()?.putString(key, value)?.apply()
            }
            is Float -> {
                if (key == "rcasStops") rcasStops = value
                prefs?.edit()?.putFloat(key, value)?.apply()
            }
        }
    }

    /** Sharpening strength for the UI: 2 = maximum, matching a slider that grows to the right. */
    fun sharpness(): Float = 2f - rcasStops

    fun setSharpness(strength: Float) {
        set("rcasStops", (2f - strength).coerceIn(0f, 2f))
    }
}
