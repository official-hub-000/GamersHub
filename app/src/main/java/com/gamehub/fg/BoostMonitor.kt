package com.gamehub.fg

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.view.Choreographer

/**
 * What the booster can measure about itself, and the only CPU-side levers a normal app owns.
 *
 * ## Why the numbers are measured this way
 *
 * A frame counter driven by `Choreographer` counts frames this app's window receives. It is not the
 * game's fps — the game runs in another process and Android exposes no cross-process frame counter to
 * a third-party app. Presenting it as "your game's fps" would be a fabrication. What it honestly shows
 * is the display pipeline this app is attached to, which is the same pipeline the game presents
 * through, so it is labelled as that and not as the game's rate.
 *
 * `PowerManager.getCurrentThermalStatus()` is a real system value (Android 11+) and is the single most
 * useful number for a booster: it is the device telling you it is about to downclock. A profile that
 * raises work while thermal status is already SEVERE makes the game slower, not faster.
 *
 * ## The levers
 *
 * `THREAD_PRIORITY_URGENT_DISPLAY` biases the scheduler toward our render thread.
 * `PerformanceHintManager` (Android 12+) lets us declare a frame deadline so the kernel can pick a
 * frequency for the *duration* of the work instead of guessing. Both apply only to this app's threads —
 * they cannot raise another process's priority, and this class does not claim they do.
 */
class BoostMonitor(private val activity: Activity) {

    private val handler = Handler(Looper.getMainLooper())
    private var frames = 0
    private var windowStart = 0L
    private var running = false
    private var session: Any? = null // PerformanceHintManager.Session, kept untyped to avoid API checks
    private var thread = Thread.currentThread()

    /** Latest measured display-side frame rate, or null before the first window closes. */
    var displayFps: Double? = null
        private set

    var thermalStatus: Int = PowerManager.THERMAL_STATUS_NONE
        private set

    fun thermalLabel(): String = when (thermalStatus) {
        PowerManager.THERMAL_STATUS_NONE -> "none"
        PowerManager.THERMAL_STATUS_LIGHT -> "light"
        PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
        PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE — the device is throttling"
        PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL — clocks are being cut hard"
        PowerManager.THERMAL_STATUS_EMERGENCY,
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "emergency — the device is about to shut down"
        else -> "unknown"
    }

    /**
     * Start counting and raise this app's thread priority if the profile asked for it.
     *
     * The thermal listener is registered only above API 29, which is this app's minSdk, so it always is.
     */
    fun start(aggressive: Boolean, onTick: () -> Unit) {
        if (running) return
        running = true
        thread = Thread.currentThread()

        val pm = activity.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.let { p ->
            thermalStatus = p.currentThermalStatus
            try {
                p.addThermalStatusListener(activity.mainExecutor) { status ->
                    thermalStatus = status
                    onTick()
                }
            } catch (_: Exception) {
            }
        }

        if (aggressive) {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
            } catch (_: Exception) {
            }
            startPerformanceHint()
        }

        windowStart = System.nanoTime()
        frames = 0
        Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!running) return
                frames++
                val elapsed = (System.nanoTime() - windowStart) / 1e9
                if (elapsed >= 1.0) {
                    displayFps = frames / elapsed
                    frames = 0
                    windowStart = System.nanoTime()
                    onTick()
                }
                Choreographer.getInstance().postFrameCallback(this)
            }
        })
    }

    /**
     * Declare a 120 Hz frame deadline to the platform.
     *
     * This is the documented way an app asks for frequencies sized to its work; it is advisory, and
     * the platform ignores it under thermal pressure, which is correct behaviour and why the thermal
     * row exists next to it.
     */
    private fun startPerformanceHint() {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            val mgrClass = Class.forName("android.os.PerformanceHintManager")
            val mgr = activity.getSystemService(mgrClass)
            if (mgr == null) {
                // Older signatures expose it through getSystemService(String).
                val viaString = activity.getSystemService("performance_hint")
                if (viaString == null) return
                val create = viaString.javaClass.getMethod("createHintSession", IntArray::class.java, Long::class.javaPrimitiveType)
                session = create.invoke(viaString, intArrayOf(Process.myTid()), 8_000_000L)
                return
            }
            val create = mgrClass.getMethod("createHintSession", IntArray::class.java, Long::class.javaPrimitiveType)
            session = create.invoke(mgr, intArrayOf(Process.myTid()), 8_000_000L)
        } catch (_: Exception) {
            // Advisory only. A device that does not implement it simply does not get it.
        }
    }

    /** Restore the default priority so the app does not leave the device biased after it is closed. */
    fun stop() {
        running = false
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
        } catch (_: Exception) {
        }
        try {
            session?.javaClass?.getMethod("close")?.invoke(session)
        } catch (_: Exception) {
        }
        session = null
        handler.removeCallbacksAndMessages(null)
    }
}
