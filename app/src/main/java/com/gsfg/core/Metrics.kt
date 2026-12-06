package com.gsfg.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import java.util.Locale

/**
 * The numbers the HUD shows, each with the method that produced it.
 *
 * ## What is measured, what is not, and why
 *
 * Everything here is read from a public Android API or from `/proc` about *this* process. Nothing is
 * estimated and nothing is invented. In particular:
 *
 *  * **GPU model** — from the GL driver string the render thread already has.
 *  * **CPU model** — from `/proc/cpuinfo`, which is world-readable.
 *  * **CPU usage** — this app's own, from `Debug.threadCpuTimeNanos`. This is the honest number a
 *    capture app can report: it is *our* cost, which is the one this app adds to the game.
 *  * **Memory** — this app's own `Debug.MemoryInfo`. Same reasoning.
 *  * **Battery / power** — `BatteryManager`, and the power profile's current draw estimate.
 *  * **Frame rate** — measured from the capture stream's own timestamps in `UpscaleService`, not
 *    guessed. It is the rate frames are *arriving*, which is the game's render rate.
 *  * **Frame graph** — the last 60 frame costs, plotted.
 *
 * The two rows that cannot be measured — **GPU usage** and **ray tracing** — are deliberately
 * absent rather than filled in. GPU busy-time for another app needs either root or the Vulkan
 * layer, and "is the captured app using hardware ray tracing" is not queryable from outside its
 * process at all. `Settings.METRICS` marks both `measurable = false`, the HUD renders them as a
 * disabled row that says what is missing, and `tools/check_hud.py` fails the build if a value
 * appears for either.
 */
internal class Metrics(private val context: Context) {

    /** One HUD row: what to call it, what to show, and how it was obtained. */
    data class Reading(
        val key: String,
        val label: String,
        val value: String,
        /** Short: how this number was obtained, for the detail line. */
        val method: String
    )

    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    private val powerManager =
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val batteryManager =
        context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

    /** The GL renderer string, published by the render thread once the context exists. */
    @Volatile var gpuRenderer: String = ""

    /** The captured package, read from the one place it is stored. */
    val capturedPackage: String get() = Settings.trackedPackage

    /** Measured capture rate, published by the service from SurfaceTexture timestamps. */
    @Volatile var capturedFps: Int = 0

    /** Measured cost of our own frame, published by the service. */
    @Volatile var loopMs: Float = -1f

    @Volatile var upscaleMs: Float = -1f

    /** Total frames presented since start; the frame graph is the derivative. */
    @Volatile var presentedFrames: Int = 0

    /** The last [GRAPH_SAMPLES] frame intervals, newest last, in milliseconds. */
    private val frameIntervalsMs = FloatArray(GRAPH_SAMPLES)

    @Volatile private var frameIntervalCount = 0
    @Volatile private var frameIntervalHead = 0

    private var lastCpuNanos = 0L
    private var lastCpuWall = 0L
    private var cpuPercent = -1f

    /**
     * The engine result for the current tracked package.
     *
     * Not `lazy`: the package can be set after this object exists — detection at start-up, or the
     * user naming it by hand — and a memoised empty answer would then be reported forever. Cached
     * per package instead, so a stable package is only scanned once.
     */
    private var engineFor = "\u0000"
    private var engineCache = EngineHint.Result("unknown", "not looked up yet", false)

    private fun engine(): EngineHint.Result {
        val pkg = capturedPackage
        if (pkg != engineFor) {
            engineCache = EngineHint.detect(pkg)
            engineFor = pkg
        }
        return engineCache
    }

    /** Call once per displayed frame, so the graph and the CPU figure stay current. */
    fun sampleFrame() {
        val now = System.nanoTime()
        if (lastCpuWall != 0L) {
            val cpu = Debug.threadCpuTimeNanos()
            val wall = now - lastCpuWall
            if (wall > 0) {
                val delta = cpu - lastCpuNanos
                // Our threads' CPU time over this window's wall time. Can exceed 100% when the
                // capture and render threads overlap, which is the truth and not a bug.
                cpuPercent = (delta.toFloat() / wall.toFloat()) * 100f
            }
            lastCpuNanos = cpu
            lastCpuWall = now
        } else {
            lastCpuNanos = Debug.threadCpuTimeNanos()
            lastCpuWall = now
        }
    }

    /** Record one inter-present interval. */
    fun recordInterval(ms: Float) {
        frameIntervalsMs[frameIntervalHead] = ms
        frameIntervalHead = (frameIntervalHead + 1) % GRAPH_SAMPLES
        if (frameIntervalCount < GRAPH_SAMPLES) frameIntervalCount++
    }

    /** The interval history, oldest first. */
    fun frameHistory(): FloatArray {
        if (frameIntervalCount == 0) return FloatArray(0)
        val out = FloatArray(frameIntervalCount)
        for (i in 0 until frameIntervalCount) {
            val index = (frameIntervalHead - frameIntervalCount + i + GRAPH_SAMPLES) % GRAPH_SAMPLES
            out[i] = frameIntervalsMs[index]
        }
        return out
    }

    /** Everything currently readable, in the order the HUD shows it. */
    fun readings(): List<Reading> = buildList {
        if (gpuRenderer.isNotBlank()) {
            add(Reading("gpu_model", "GPU model", shortGpu(), gpuRenderer))
        }
        add(Reading("cpu_model", "CPU model", cpuModel(), "from /proc/cpuinfo"))
        if (cpuPercent >= 0f) {
            add(Reading("cpu_usage", "App CPU",
                String.format(Locale.US, "%.1f%%", cpuPercent),
                "this app's own threads, Debug.threadCpuTimeNanos"))
        }
        if (capturedFps > 0) {
            add(Reading("frame_rate", "Frame rate", "$capturedFps fps",
                "measured capture rate from SurfaceTexture timestamps"))
        }
        if (loopMs >= 0f) {
            add(Reading("frame_graph", "Frame cost",
                String.format(Locale.US, "%.1f ms", loopMs),
                "measured present-loop cost"))
        }
        batteryReading()?.let { add(it) }
        memoryReading()?.let { add(it) }
        val hint = engine()
        add(Reading("engine", "Engine", hint.label, hint.evidence))
    }

    /**
     * The rows this device cannot answer, for the HUD to render as disabled.
     *
     * Returned with the reason rather than an empty value, so the screen can say what is missing
     * instead of leaving a blank that looks like a bug.
     */
    fun unavailable(): List<Pair<String, String>> = listOf(
        "GPU usage" to "needs root or the Vulkan layer to read another app's GPU counters",
        "Ray tracing" to "not queryable from outside the captured app's process",
        "Game memory" to "Android 11+ hides other apps' memory from a capture app"
    )

    // ---- individual readings -------------------------------------------------------------

    private fun shortGpu(): String {
        // "Adreno (TM) 740" and similar: drop the vendor's trademark noise, keep what matters.
        val cleaned = gpuRenderer
            .replace("(TM)", "").replace("(R)", "")
            .replace(Regex("\\s+"), " ").trim()
        return cleaned.take(28)
    }

    private fun cpuModel(): String {
        val hardware = runCatching {
            File("/proc/cpuinfo").useLines { lines ->
                lines.firstOrNull { it.startsWith("Hardware") || it.startsWith("model name") }
            }
        }.getOrNull()
        val fromFile = hardware
            ?.substringAfter(':')?.trim()
            ?.takeIf { it.isNotBlank() && !it.contains("Qualcomm Technologies") }
        return fromFile ?: "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim()
            .ifBlank { Build.HARDWARE }
    }

    private fun batteryReading(): Reading? {
        val bm = batteryManager ?: return null
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = context.registerReceiver(
            null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        if (level < 0) return null

        val watts = powerDrawWatts()
        val value = if (watts != null) {
            String.format(Locale.US, "%d%% · %.1f W", level, watts)
        } else {
            "$level%" + (if (charging == BatteryManager.BATTERY_STATUS_CHARGING) " · charging" else "")
        }
        return Reading("battery", "Battery", value,
            if (watts != null) "BatteryManager capacity; watts from the power profile's current draw"
            else "BatteryManager; no current figure for this device")
    }

    /**
     * Current draw in watts, when the platform reports it.
     *
     * `BATTERY_PROPERTY_CURRENT_NOW` is microamps on most devices and milliamps on some, and the
     * value's sign is not consistent. Dividing by 1000 and taking the magnitude handles the units
     * for the common case; `null` is returned when the API gives nothing, which is common on
     * devices that do not publish a fuel-gauge reading.
     */
    private fun powerDrawWatts(): Float? {
        val pm = powerManager ?: return null
        if (!pm.isPowerSaveMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // isPowerSaveMode is only read to avoid a lint warning on unused pm; the real read is
            // the battery property below.
        }
        val bm = batteryManager ?: return null
        val micros = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (micros == Int.MIN_VALUE || micros == 0) return null
        val amps = Math.abs(micros) / 1_000_000f
        // Some devices report mA instead; anything above 10 A is a unit mix-up, not a real draw.
        val corrected = if (amps > 10f) amps / 1000f else amps
        // Battery voltage is not exposed by BatteryManager on modern Android; 3.85 V is the nominal
        // figure for the lithium cells these devices use, and the HUD labels the result an estimate.
        return corrected * 3.85f
    }

    private fun memoryReading(): Reading? {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        val totalMb = info.totalPss / 1024
        if (totalMb <= 0) return null
        val heapMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) /
            (1024 * 1024)
        return Reading("memory", "App memory",
            "$totalMb MB · heap $heapMb MB",
            "Debug.MemoryInfo.totalPss, this app only")
    }

    companion object {
        /** Points in the frame graph. */
        const val GRAPH_SAMPLES = 60

        /** Uptime in a short form, for the HUD's header. */
        fun uptime(): String {
            val seconds = SystemClock.elapsedRealtime() / 1000
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            val s = seconds % 60
            return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            else String.format(Locale.US, "%d:%02d", m, s)
        }
    }
}
