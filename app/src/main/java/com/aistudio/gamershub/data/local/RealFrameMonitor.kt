package com.aistudio.gamershub.data.local

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Window
import com.aistudio.gamershub.data.model.RealFrameStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * Measures real hardware compositor FPS, GPU command/swap duration, CPU draw time,
 * and jank frames using Android's Window.OnFrameMetricsAvailableListener (API 24+)
 * with a Choreographer fallback on older devices.
 */
object RealFrameMonitor {
    private val _stats = MutableStateFlow(RealFrameStats())
    val stats: StateFlow<RealFrameStats> = _stats.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val history = ArrayDeque<Float>(40)

    private var lastVsyncNs = 0L
    private var windowAccumNs = 0L
    private var windowFrameCount = 0
    private var totalFrameCount = 0
    private var jankCount = 0
    private var gpuDurationSumNs = 0L
    private var totalDurationSumNs = 0L
    private var cpuDurationSumNs = 0L

    fun attach(activity: Activity): () -> Unit {
        val window = activity.window ?: return {}
        val displayHz = currentDisplayHz(activity)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropCountSinceLastInvocation ->
                if (metrics == null) return@OnFrameMetricsAvailableListener
                val vsyncNs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP)
                } else {
                    System.nanoTime()
                }
                val totalNs = metrics.getMetric(FrameMetrics.TOTAL_DURATION).coerceAtLeast(0L)
                val gpuNs = (metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) +
                    metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)).coerceAtLeast(0L)
                val cpuNs = (metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) +
                    metrics.getMetric(FrameMetrics.ANIMATION_DURATION) +
                    metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) +
                    metrics.getMetric(FrameMetrics.DRAW_DURATION) +
                    metrics.getMetric(FrameMetrics.SYNC_DURATION)).coerceAtLeast(0L)

                val activeHz = currentDisplayHz(activity)
                val budgetNs = (1_000_000_000f / activeHz.coerceAtLeast(30f)).toLong()
                if (totalNs > budgetNs + 2_000_000L || dropCountSinceLastInvocation > 0) {
                    jankCount++
                }

                if (lastVsyncNs > 0L && vsyncNs > lastVsyncNs) {
                    val dtNs = (vsyncNs - lastVsyncNs).coerceAtMost(250_000_000L)
                    windowAccumNs += dtNs
                    windowFrameCount++
                    totalFrameCount++
                    gpuDurationSumNs += gpuNs
                    totalDurationSumNs += totalNs
                    cpuDurationSumNs += cpuNs

                    if (windowAccumNs >= 450_000_000L && windowFrameCount > 0) {
                        publishWindow(activeHz)
                    }
                }
                lastVsyncNs = vsyncNs
            }
            window.addOnFrameMetricsAvailableListener(listener, mainHandler)

            // Also keep a lightweight Choreographer heartbeat so idle screens update FPS smoothly
            val cb = object : Choreographer.FrameCallback {
                private var active = true
                private var prevTick = 0L
                override fun doFrame(frameTimeNanos: Long) {
                    if (!active) return
                    if (prevTick > 0L && windowFrameCount == 0) {
                        val dt = (frameTimeNanos - prevTick).coerceIn(1_000_000L, 250_000_000L)
                        windowAccumNs += dt
                        windowFrameCount++
                        totalFrameCount++
                        if (windowAccumNs >= 500_000_000L) {
                            publishWindow(currentDisplayHz(activity))
                        }
                    }
                    prevTick = frameTimeNanos
                    Choreographer.getInstance().postFrameCallback(this)
                }
                fun stop() { active = false }
            }
            Choreographer.getInstance().postFrameCallback(cb)

            return {
                cb.stop()
                runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
            }
        } else {
            val cb = object : Choreographer.FrameCallback {
                private var active = true
                private var prevTick = 0L
                override fun doFrame(frameTimeNanos: Long) {
                    if (!active) return
                    if (prevTick > 0L) {
                        val dt = (frameTimeNanos - prevTick).coerceIn(1_000_000L, 250_000_000L)
                        windowAccumNs += dt
                        windowFrameCount++
                        totalFrameCount++
                        if (windowAccumNs >= 450_000_000L) {
                            publishWindow(displayHz)
                        }
                    }
                    prevTick = frameTimeNanos
                    Choreographer.getInstance().postFrameCallback(this)
                }
                fun stop() { active = false }
            }
            Choreographer.getInstance().postFrameCallback(cb)
            return { cb.stop() }
        }
    }

    private fun publishWindow(displayHz: Float) {
        val frames = windowFrameCount.coerceAtLeast(1)
        val rawFps = (frames * 1_000_000_000f / windowAccumNs.coerceAtLeast(1L).toFloat())
            .coerceIn(1f, displayHz.coerceAtLeast(60f))
        val avgFrameMs = if (totalDurationSumNs > 0L) {
            (totalDurationSumNs / frames.toFloat()) / 1_000_000f
        } else {
            1000f / rawFps
        }
        val gpuMs = (gpuDurationSumNs / frames.toFloat()) / 1_000_000f
        val cpuMs = (cpuDurationSumNs / frames.toFloat()) / 1_000_000f
        val budgetMs = (1000f / displayHz.coerceAtLeast(30f)).coerceAtLeast(4f)
        val gpuPct = ((gpuMs / budgetMs) * 100f).roundToInt().coerceIn(0, 100)
        val cpuPct = ((cpuMs / budgetMs) * 100f).roundToInt().coerceIn(0, 100)

        history.addLast(rawFps)
        while (history.size > 32) history.removeFirst()

        _stats.value = RealFrameStats(
            currentFps = rawFps,
            avgFrameMs = avgFrameMs,
            gpuFrameMs = gpuMs,
            gpuPipelineLoadPct = gpuPct,
            cpuFramePct = cpuPct,
            displayRefreshHz = displayHz,
            jankFrames = jankCount,
            totalFrames = totalFrameCount,
            fpsHistory = history.toList()
        )

        windowAccumNs = 0L
        windowFrameCount = 0
        gpuDurationSumNs = 0L
        totalDurationSumNs = 0L
        cpuDurationSumNs = 0L
    }

    private fun currentDisplayHz(activity: Activity): Float {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager?.defaultDisplay
        }
        return display?.refreshRate ?: 60f
    }
}
