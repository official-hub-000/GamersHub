package com.gsfg.core

import android.opengl.GLES20

/**
 * Measures how long the GPU actually spends on the upscale.
 *
 * ## Why this is not a timer query
 *
 * `GL_EXT_disjoint_timer_query` is the correct way to time GPU work, and this code cannot call it.
 * The Java OpenGL binding that ships with Android (`android.opengl.GLES20` / `GLES30`) exposes no
 * `glGenQueriesEXT`, and `EGL14.eglGetProcAddress` returns a raw function pointer that Java cannot
 * invoke without JNI — which this project does not have. Guessing at times and printing them would
 * be exactly the invented-number problem this app refuses to commit, so instead:
 *
 * ## What it does instead
 *
 * Once every [EVERY] frames it inserts `glFinish()` before and after the draw calls and times the
 * wall clock between them. `glFinish` blocks until the GPU has retired the work, so the interval
 * contains the real GPU cost plus one driver flush. That is a **superset** of the true figure, not an
 * estimate — the number shown is never smaller than the GPU's real time, and [whyNot] says so.
 *
 * Sampling keeps the stall off the frame path: 29 frames in 30 run untouched.
 */
internal object GpuTimer {

    /** Run the measurement on one frame in this many. */
    const val EVERY = 30

    /** How many samples the reported median covers. */
    private const val WINDOW = 15

    /** Milliseconds for the measured span, or -1 when nothing has been sampled yet. */
    @Volatile
    var millis: Float = -1f
        private set

    /** Why [millis] is -1, or what it includes when it is not. */
    @Volatile
    var whyNot: String = "not sampled yet"
        private set

    private var counter = 0
    private var sampling = false
    private var startNs = 0L
    private var collected = false
    private val samples = FloatArray(WINDOW)
    private var sampleCount = 0
    private var next = 0

    /** Call immediately before the draw calls to be timed. */
    fun begin() {
        counter++
        sampling = counter % EVERY == 0
        if (sampling) {
            // Drain anything still in flight from the previous frame first, otherwise the span
            // would include the previous frame's tail and read high.
            GLES20.glFinish()
            startNs = System.nanoTime()
        }
    }

    /** Call immediately after them. */
    fun end() {
        if (!sampling) return
        GLES20.glFinish()
        val ns = System.nanoTime() - startNs
        samples[next] = ns / 1_000_000f
        next = (next + 1) % WINDOW
        if (sampleCount < WINDOW) sampleCount++
        collected = true
        whyNot = "glFinish-sampled, 1 frame in $EVERY (a timer query would need JNI)"
    }

    /** Publishes the median of the recent samples. Call once per frame. */
    fun collect() {
        if (!collected || sampleCount == 0) return
        val copy = samples.copyOf(sampleCount)
        copy.sort()
        millis = copy[sampleCount / 2]
    }

    fun release() {
        millis = -1f
        whyNot = "stopped"
        sampleCount = 0
        next = 0
        collected = false
    }
}
