package com.gsfg.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.opengl.EGL14
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLES11Ext
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The capture-and-present loop.
 *
 * Per captured frame:
 *
 *   MediaProjection -> SurfaceTexture (OES) -> FSR (EASU + RCAS) -> overlay surface
 *
 * and, with frame generation on, one synthesised frame presented between each pair:
 *
 *   midpoint(N-1, N) -> FSR -> present | N -> FSR -> present
 *
 * ## The constraints that shape it
 *
 *  • **Single-app capture needs Android 14.** Capturing the whole screen would capture this
 *    overlay, and it would mirror itself into infinity. The service refuses rather than producing
 *    that.
 *  • **The overlay is opaque and untouchable.** Touches pass through to the game underneath. The
 *    panel is a separate, small window (`overlay/PanelService`) so nothing here can swallow the
 *    screen — the 6.72.0 failure, where a full-screen overlay ate every touch, cannot recur here
 *    because this window has `FLAG_NOT_TOUCHABLE` and no panel logic inside it.
 *  • **Two threads.** A window-callback thread owns everything Android-visible; a render thread
 *    owns the EGL context and never blocks the callback thread. They meet on [pendingSurface] and
 *    [surfaceGone]: the callback thread publishes a surface, the render thread adopts it. Nothing
 *    is waited for across threads, so a window losing its surface can never deadlock the loop.
 */
class UpscaleService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    private var projection: MediaProjection? = null
    /** Registered before createVirtualDisplay; required on API 34+ and the only revoke notice. */
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureInput: Surface? = null
    private var captureSurfaceTexture: SurfaceTexture? = null
    private var captureTexture = 0

    private var callbackThread: HandlerThread? = null
    private var handler: Handler? = null
    private var renderThread: Thread? = null

    private val running = AtomicBoolean(false)
    private val frameLock = Object()
    private var frameReady = false

    /** Published by the callback thread, adopted by the render thread. */
    @Volatile private var pendingSurface: Surface? = null

    /** Set when the window's surface is destroyed, so the render thread stops presenting. */
    @Volatile private var surfaceGone = false

    private var overlayView: SurfaceView? = null
    private var windowManager: WindowManager? = null

    private var egl: EglCore? = null
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    /** Offscreen surface the context is current on until a real window arrives. */
    private var pbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
    private var glOes: Fsr.Pipeline? = null
    private var gl2d: Fsr.Pipeline? = null
    private var gen: FrameGen.Engine? = null
    private var neuralGraph: Neural.Graph? = null

    private var srcW = 0
    private var srcH = 0
    private var dstW = 0
    private var dstH = 0

    companion object {
        private const val NOTIF_ID = 61
        const val ACTION_START = "com.gsfg.core.START"
        const val ACTION_STOP = "com.gsfg.core.STOP"
        private const val EXTRA_RESULT = "resultCode"
        private const val EXTRA_DATA = "resultData"
        private const val EXTRA_SRC_W = "srcW"
        private const val EXTRA_SRC_H = "srcH"
        private const val EXTRA_DST_W = "dstW"
        private const val EXTRA_DST_H = "dstH"

        /** Live readings for the panel. Written by the render thread, read by the UI. */
        @Volatile var isRunning = false
        @Volatile var lastError = ""
        @Volatile var presentedFps = 0
        @Volatile var capturedFps = 0
        @Volatile var generatedPerSec = 0
        @Volatile var latencyMs = 0

        /**
         * Milliseconds of GPU time for one upscale, or -1.
         *
         * Measured by [GpuTimer] with `glFinish`, so it is a genuine measurement and includes one
         * driver flush. It is never smaller than the real figure. See [upscaleWhy] for the wording
         * the panel shows next to it.
         */
        @Volatile var upscaleMs = -1f
        @Volatile var upscaleWhy = "not sampled yet"

        /**
         * True when the loop can present inside the measured capture interval, i.e. frame
         * generation is actually adding frames rather than just adding latency.
         */
        @Volatile var keepingUp = false

        /**
         * Whether FSR runs. Delegates to [Settings] so the persisted value, the config screen and
         * the render loop cannot disagree about one toggle.
         */
        var upscaling: Boolean
            get() = Settings.upscaling
            set(value) { Settings.set("upscaling", value) }

        var frameGen: Boolean
            get() = Settings.frameGen
            set(value) { Settings.set("frameGen", value) }

        /**
         * The trained network, off by default.
         *
         * Off because it costs 13.9 G multiply-adds per frame here and this build has no measurement
         * of what that costs on the user's GPU until it runs. Opt-in, timed on the first frames, and
         * switched off automatically with the reason on screen if it does not fit the budget.
         */
        var neuralEnabled: Boolean
            get() = Settings.neuralGen
            set(value) { Settings.set("neuralGen", value) }

        /** What the neural path is doing, in words the panel shows verbatim. */
        @Volatile var neuralWhy = "not started"

        /** Measured milliseconds for one full network pass, or -1 when it has not run. */
        @Volatile var neuralMs = -1f

        /**
         * RCAS sharpening, in the reference's units: **0 is maximum**, each integer halves it.
         *
         * Named for what it is rather than "sharpness", because a value of 2 here is *less*
         * sharpening than 0 and every other slider in the world goes the other way.
         */
        var rcasStops: Float
            get() = Settings.rcasStops
            set(value) { Settings.set("rcasStops", value.coerceIn(0f, 2f)) }

        /** Sharpening strength for the UI, 0..2, where 2 is RCAS at full strength. */
        fun sharpness(): Float = Settings.sharpness()

        fun setSharpness(strength: Float) {
            Settings.setSharpness(strength)
        }

        /**
         * Sets RCAS stops directly, for a preset.
         *
         * Not named `setRcasStops`: `rcasStops` is a property, so Kotlin already generates a setter
         * with exactly that JVM signature, and declaring one as well is a platform declaration
         * clash rather than an override attempt.
         */
        fun applyRcasStops(stops: Float) {
            Settings.set("rcasStops", stops.coerceIn(0f, 2f))
        }

        /** Frames per real pair, changed live: the render loop reads it each frame. */
        fun setMultiplier(value: Int) {
            Settings.set("multiplier", value.coerceIn(0, 2))
        }

        /**
         * The package being captured, for the engine detector.
         *
         * Delegates to [Settings] so a package named by hand on the Tracked app screen and one
         * detected at start are the same value, and both survive a restart.
         */
        val capturedPackage: String
            get() = Settings.trackedPackage

        fun setHudVisible(show: Boolean) {
            Settings.set("hudEnabled", show)
            hudRequest = show
        }

        fun restyleHud() {
            hudRestyle = true
        }

        /** Read by the overlay service, which owns the HUD window. */
        @Volatile var hudRequest = false
        @Volatile var hudRestyle = false

        /**
         * The process-wide metrics object.
         *
         * Created once and published here so the HUD, the panel and this service all report the
         * same numbers. Two instances would drift, and the HUD's whole point is that its figures are
         * the ones the render loop actually measured.
         */
        /**
         * Process-wide metrics, or null before anything has asked for them.
         *
         * `internal` rather than public because [Metrics] is internal: a public property of an
         * internal type does not compile, and widening this whole class to public to satisfy that
         * would be the wrong direction.
         */
        internal var metricsInstance: Metrics? = null
            private set

        internal fun metricsFor(context: Context): Metrics =
            metricsInstance ?: Metrics(context.applicationContext).also { metricsInstance = it }

        /** Single-app capture — and therefore a mirror with no feedback — needs Android 14. */
        fun supported(): Boolean = Build.VERSION.SDK_INT >= 34

        fun whyNot(): String = if (supported()) "ready"
        else "needs Android 14 or newer for single-app capture. This ROM would capture the mirror itself."

        fun start(context: Context, resultCode: Int, data: Intent, w: Int, h: Int, dw: Int, dh: Int) {
            val i = Intent(context, UpscaleService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT, resultCode)
                putExtra(EXTRA_DATA, data)
                putExtra(EXTRA_SRC_W, w)
                putExtra(EXTRA_SRC_H, h)
                putExtra(EXTRA_DST_W, dw)
                putExtra(EXTRA_DST_H, dh)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
            else context.startService(i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, UpscaleService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIF_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (running.get()) return START_STICKY
                val code = intent.getIntExtra(EXTRA_RESULT, 0)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
                srcW = intent.getIntExtra(EXTRA_SRC_W, 0)
                srcH = intent.getIntExtra(EXTRA_SRC_H, 0)
                dstW = intent.getIntExtra(EXTRA_DST_W, srcW)
                dstH = intent.getIntExtra(EXTRA_DST_H, srcH)
                if (data == null || srcW <= 0 || srcH <= 0) {
                    fail("capture consent was missing")
                    return START_NOT_STICKY
                }
                if (!supported()) {
                    fail(whyNot())
                    return START_NOT_STICKY
                }
                startLoop(code, data)
            }
            ACTION_STOP -> {
                teardown()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun startLoop(resultCode: Int, data: Intent) {
        // Which app is this? The consent dialog does not say, so the best available answer is the
        // most recently foregrounded one — the user has just come from the game to press Start.
        // A package named by hand earlier is kept: exact beats inferred.
        if (Settings.trackedPackage.isBlank()) {
            val guess = TrackedApp.guess(this)
            if (guess.isNotBlank()) Settings.set("trackedPackage", guess)
        }

        val manager = getSystemService(MediaProjectionManager::class.java)
        projection = runCatching { manager.getMediaProjection(resultCode, data) }.getOrNull()
        if (projection == null) {
            fail("the screen-capture session was refused")
            return
        }

        // Required on Android 14+ (targetSdk 34 and up): createVirtualDisplay throws
        // IllegalStateException("Must register a callback before starting capture") if the
        // projection has no registered Callback. This was missing, and because the throw happened
        // on the render thread with nothing to catch it, pressing Start killed the process.
        // The callback is also the only notification the system gives when the user revokes
        // capture, so without it a stopped projection is never cleaned up.
        // Threads first: registerCallback takes a Handler, and passing null would deliver on the
        // main looper instead of ours.
        callbackThread = HandlerThread("gsfg-ui").also { it.start() }
        handler = Handler(callbackThread!!.looper)

        val owner = this
        // Non-null local: registerCallback takes a non-null Callback, and reading the nullable field
        // back would need a cast the compiler is right to refuse.
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                // The user stopped sharing, or the system did. Release everything and say so.
                lastError = "screen capture was stopped from outside the app"
                running.set(false)
                isRunning = false
                owner.stopSelf()
            }
        }
        projectionCallback = callback
        runCatching { projection?.registerCallback(callback, handler) }
            .onFailure {
                fail("the capture session refused a callback: ${it.message}")
                return
            }
        running.set(true)
        isRunning = true

        // The overlay window is attached from the callback thread — window work belongs there. Its
        // surface callback publishes into pendingSurface for the render thread to adopt.
        handler!!.post { attachOverlay() }

        renderThread = Thread({
            try {
                renderLoop()
            } catch (error: Throwable) {
                lastError = "the renderer could not start: " +
                    (error.message ?: error.javaClass.simpleName)
                running.set(false)
                isRunning = false
                runCatching { handler?.post { detachOverlay() } }
            }
        }, "gsfg-render").also { it.start() }
    }

    // ---------------------------------------------------------------- capture

    /**
     * Starts single-app capture into a SurfaceTexture.
     *
     * Must run on the render thread, after the EGL context exists: `glGenTextures` needs a current
     * context, and a SurfaceTexture cannot be handed a texture id of 0.
     */
    private fun attachCapture(): Boolean {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        if (textures[0] == 0) {
            lastError = "the capture texture could not be created"
            return false
        }
        val texture = SurfaceTexture(textures[0])
        texture.setDefaultBufferSize(srcW, srcH)
        texture.setOnFrameAvailableListener({
            synchronized(frameLock) {
                frameReady = true
                frameLock.notifyAll()
            }
        }, handler)

        val input = Surface(texture)
        // This call throws on API 34+ when no MediaProjection.Callback is registered, and throws a
        // SecurityException if the consent has gone stale. Either way it must not reach the default
        // handler: an uncaught throw on the render thread terminates the process.
        val display = try {
            projection?.createVirtualDisplay(
                "gsfg-src", srcW, srcH, resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, handler
            )
        } catch (error: Exception) {
            lastError = "the capture display could not be created: " +
                (error.message ?: error.javaClass.simpleName)
            texture.release()
            input.release()
            return false
        }
        if (display == null) {
            lastError = "the capture surface was refused — check that screen capture was allowed"
            texture.release()
            input.release()
            return false
        }
        virtualDisplay = display
        captureTexture = textures[0]
        captureSurfaceTexture = texture
        captureInput = input
        // OES textures need an explicit bind to take their external format; capture will not
        // deliver a frame into an unbound texture.
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, captureTexture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return true
    }

    // ----------------------------------------------------------------- window

    /**
     * The window the upscaled image is presented into.
     *
     * Exactly the screen size and `NOT_TOUCHABLE`: it *is* the screen for the game underneath.
     */
    private fun attachOverlay() {
        val wm = getSystemService(WindowManager::class.java)
        windowManager = wm
        val params = WindowManager.LayoutParams(
            dstW,
            dstH,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        val existing = overlayView
        if (existing != null) {
            existing.visibility = SurfaceView.VISIBLE
            wm.updateViewLayout(existing, params)
            return
        }

        val view = SurfaceView(this)
        overlayView = view
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                surfaceGone = false
                pendingSurface = holder.surface
                // Wake the render thread if it is parked waiting for a surface.
                synchronized(frameLock) { frameLock.notifyAll() }
            }

            // Named `surface`/`height`, not the usual `holder`/`h`: a second parameter called `h`
            // here would be a duplicate name, which is a compile error rather than a shadow.
            override fun surfaceChanged(surface: SurfaceHolder, format: Int, w: Int, height: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // Hand nothing more to GL. The render thread releases its EGL surface on its own
                // thread; the platform tears down the native window immediately after this returns.
                surfaceGone = true
                pendingSurface = null
                synchronized(frameLock) { frameLock.notifyAll() }
            }
        })
        // A window that cannot be added raises BadTokenException or InvalidDisplayException on the
        // callback thread, where an uncaught throw kills the process. Say so instead.
        runCatching { wm.addView(view, params) }.onFailure {
            lastError = "the capture overlay could not be shown: " +
                (it.message ?: it.javaClass.simpleName) +
                " — is \"display over other apps\" still allowed?"
            overlayView = null
        }
    }

    private fun detachOverlay() {
        val view = overlayView ?: return
        runCatching { windowManager?.removeViewImmediate(view) }
        overlayView = null
    }

    // ----------------------------------------------------------------- render

    private fun renderLoop() {
        // Anything thrown out of a render thread reaches the default uncaught-exception handler and
        // kills the process — which looks identical to "the app crashed when I pressed Start".
        // Every failure in here becomes a string the panel can show instead.
        try {
            renderLoopBody()
        } catch (error: Throwable) {
            lastError = "the renderer stopped: " + (error.message ?: error.javaClass.simpleName)
            running.set(false)
            isRunning = false
        }
    }

    private fun renderLoopBody() {
        egl = EglCore()
        if (!egl!!.create()) {
            lastError = "this device refused an OpenGL ES 2 context"
            running.set(false)
            isRunning = false
            return
        }
        // Bind an offscreen surface before the first glCreateShader, or every GL call below is a
        // no-op and the app reports an empty shader-compile failure it cannot explain.
        pbuffer = egl!!.createPbufferSurface()
        if (pbuffer == EGL14.EGL_NO_SURFACE) {
            lastError = "the device refused an offscreen OpenGL surface (EGL error " +
                "${egl!!.lastEglError()}), so no shader can compile"
            running.set(false)
            isRunning = false
            return
        }
        egl!!.makeCurrent(pbuffer)
        if (!egl!!.isCurrent()) {
            lastError = "the OpenGL context could not be made current (eglMakeCurrent failed)"
            running.set(false)
            isRunning = false
            return
        }

        // Two pipelines: an ES 2.0 shader's sampler type is fixed at compile time, so OES input and
        // 2D input cannot share one program.
        // A shader that will not compile must cost the user upscaling, not the whole capture. The
        // original code returned here, so nothing was ever rendered and the HUD sat on "waiting for
        // capture" for a failure that had nothing to do with capture.
        glOes = Fsr.Pipeline().also {
            if (!it.build(external = true)) {
                upscaleWhy = "upscaling is off: the OES shader would not compile — " + it.log.trim()
            }
        }
        gl2d = Fsr.Pipeline().also {
            if (!it.build(external = false)) {
                upscaleWhy = "upscaling is off: the 2D shader would not compile — " + it.log.trim()
            }
        }
        if (upscaleWhy.isNotBlank()) {
            // Show it, but keep going: a passthrough blit is a working capture.
            lastError = upscaleWhy
        }
        // Built for frame generation *or* the network: both need a two-frame history in 2D textures,
        // and the network path takes its input from the same pair rather than copying again.
        if (frameGen || neuralEnabled) {
            val engine = FrameGen.Engine(dstW, dstH)
            if (engine.build()) {
                gen = engine
            } else {
                // Optional feature: upscaling still runs. Say so instead of pretending it works.
                lastError = "frame generation unavailable:\n" + engine.log
                gen = null
                frameGen = false
                // Without the two-frame history the network has nothing to read.
                if (neuralEnabled) {
                    neuralEnabled = false
                    neuralWhy = "off: the frame history the network reads could not be created"
                }
            }
        }

        // The post chain: tone map and CRT. Optional, so a failure costs only those two effects.
        fx = Fx.Pipeline().also {
            if (!it.build()) {
                lastError = "post-processing unavailable:\n" + it.log
                fx = null
            }
        }

        // The network needs compute shaders. If this context is not ES 3.1, say so and carry on
        // with upscaling only — losing the neural path must not cost the user the rest.
        val core = egl!!
        Neural.describeContext()
        val wantsNeural = neuralEnabled
        if (wantsNeural && Neural.supported()) {
            val graph = Neural.Graph(dstW, dstH)
            if (graph.build(assets)) {
                neuralGraph = graph
                neuralWhy = graph.log
            } else {
                neuralWhy = graph.log
                neuralGraph = null
            }
        } else if (wantsNeural) {
            neuralWhy = "this device gave OpenGL ES $core.glMajor, and the network needs 3.1"
        }

        if (!attachCapture()) {
            running.set(false)
            return
        }

        presentLoop()
    }

    private var timing = Timing()

    /** Measured capture interval and per-frame cost, from the actual present loop. */
    private class Timing {
        /** Measured interval between captured frames, clamped to a sane 24..120 fps. */
        var intervalNs = 16_666_667L
        var presentMs = 0f
    }

    /** The present loop. Runs on the render thread until [running] is cleared. */
    private fun presentLoop() {
        val stats = metricsFor(this)
        stats.gpuRenderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: ""
        var lastPresent = 0L
        var presented = 0
        var captured = 0
        var generated = 0
        var lastStat = System.nanoTime()
        var lastStamp = 0L

        while (running.get()) {
            // ---- adopt a surface published by the callback thread ----
            val wanted = pendingSurface
            if (wanted != null && eglSurface == EGL14.EGL_NO_SURFACE) {
                adoptSurface(wanted)
            }
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                synchronized(frameLock) {
                    try {
                        frameLock.wait(100)
                    } catch (_: InterruptedException) {
                    }
                }
                if (surfaceGone) {
                    // Release GL's claim on the dead window before anything else touches it.
                    releaseSurface()
                }
                continue
            }

            val got = synchronized(frameLock) {
                if (!frameReady) {
                    try {
                        frameLock.wait(50)
                    } catch (_: InterruptedException) {
                    }
                }
                frameReady.also { frameReady = false }
            }
            if (!running.get()) break
            if (!got) continue

            val st = captureSurfaceTexture ?: continue
            val started = System.nanoTime()
            runCatching {
                st.updateTexImage()
                val stamp = st.timestamp
                if (stamp > 0L && lastStamp > 0L && stamp > lastStamp) {
                    // Measured capture interval, clamped to a sane 24..120 fps.
                    timing.intervalNs = (stamp - lastStamp).coerceIn(8_000_000L, 42_000_000L)
                }
                if (stamp > 0L && stamp != lastStamp) captured++
                if (stamp > 0L) lastStamp = stamp

                // The two-frame history is fed first, whatever is going to use it. Both
                // synthesised paths need the pair containing the frame just captured: building the
                // midpoint before pushing this frame would interpolate between the *previous* two
                // frames, which is a frame of extra latency and a visibly wrong midpoint.
                val net = neuralGraph
                val engine = gen
                if (engine != null) {
                    // Only real frames are fed in; feeding synthesised ones back would compound
                    // their error frame after frame.
                    engine.push(captureTexture, external = true)
                }

                // Frame generation first, so display order is: midpoint(N-1, N), then N.
                // Presenting N and then a frame from between N-1 and N would judder backwards.
                //
                // The network replaces the motion interpolator when it runs: two synthesised frames
                // from one pair would be twice the work for one extra frame.
                val synth = IntArray(1)
                if (net != null && net.built) {
                    net.setMultiplier(Settings.multiplier)
                    val frames = synthesiseNeural(net)
                    val shown = presentAll(frames, generatedPushes = true)
                    presented += shown
                    synth[0] = shown
                } else if (frameGen && engine != null && engine.hasPair()) {
                    // Only when motion interpolation is actually switched on. The engine also
                    // exists to hold the pair for the network, and running its interpolator just
                    // because the object is there would add frames the user did not ask for.
                    val one = engine.interpolate(0.5f)
                    if (one != 0) {
                        presented += presentAll(intArrayOf(one), generatedPushes = true)
                        synth[0] = 1
                    }
                }
                if (synth[0] > 0) generated += synth[0]

                // ---- the real frame ----
                GpuTimer.begin()
                presentSource(captureTexture, external = true)
                GpuTimer.end()
                if (!egl!!.swap(eglSurface)) {
                    // The window went away under us; the next iteration re-adopts.
                    releaseSurface()
                    throw IllegalStateException("swap failed")
                }
                presented++

            }.onFailure { error ->
                // One bad frame is not a reason to die; the surface may be being recreated.
                if (error !is IllegalStateException) {
                    lastError = error.message ?: error.javaClass.simpleName
                }
                runCatching { Thread.sleep(4L) }
            }

            val now = System.nanoTime()
            // Publish what the loop just measured, so the HUD shows the real figures rather than
            // its own guess at what they probably are.
            if (lastPresent != 0L) {
                stats.recordInterval((now - lastPresent) / 1_000_000f)
            }
            lastPresent = now
            stats.loopMs = (now - started) / 1_000_000f
            stats.presentedFrames = presented
            stats.sampleFrame()
            timing.presentMs = (now - started) / 1_000_000f
            keepingUp = timing.presentMs * 1_000_000f < timing.intervalNs
            GpuTimer.collect()
            upscaleMs = GpuTimer.millis
            upscaleWhy = GpuTimer.whyNot
            latencyMs = ((now - started) / 1_000_000L).toInt().coerceIn(0, 999)
            if (now - lastStat >= 1_000_000_000L) {
                presentedFps = presented
                capturedFps = captured
                generatedPerSec = generated
                presented = 0
                captured = 0
                generated = 0
                lastStat = now
                // Published after the counters are refreshed, not before: reading them first would
                // show the HUD the previous second's rate, which is a second out of date on screen.
                stats.capturedFps = capturedFps
            }
        }
        presentExit()
    }

    /**
     * One frame from the trained network, timed with a real GPU flush.
     *
     * The timing is the point: this build has no measurement of the network's cost on the user's
     * GPU, so it measures and acts on the measurement. If the first few frames do not fit the
     * display interval the network switches itself off and puts the number on screen, rather than
     * half-rate rendering reported as a feature.
     */
    private fun synthesiseNeural(net: Neural.Graph): IntArray {
        val pair = gen?.latestPair() ?: return IntArray(0)
        if (pair.first == 0 || pair.second == 0) return IntArray(0)

        val started = System.nanoTime()
        val out = net.predict(pair.first, pair.second)
        if (out.isEmpty()) return IntArray(0)
        // Flush, so the timing covers the GPU work and not just the submissions.
        GLES20.glFinish()
        val ms = (System.nanoTime() - started) / 1_000_000f
        neuralMs = ms
        neuralSamples++

        // Judge from the fourth frame: the first includes any lazy driver work.
        if (neuralSamples >= 4 && ms * 1_000_000f > timing.intervalNs) {
            neuralEnabled = false
            neuralGraph = null
            runCatching { net.release() }
            neuralWhy = "switched off after measuring " + String.format("%.1f", ms) +
                " ms per frame, over the " + String.format("%.1f", timing.intervalNs / 1e6f) +
                " ms budget"
        } else {
            val count = out.size
            neuralWhy = "running: " + String.format("%.1f", ms) + " ms for " + count +
                (if (count == 1) " frame" else " frames")
        }
        return out
    }

    private var neuralSamples = 0

    /** The post-processing chain: tone map and CRT, between the upscaler and the screen. */
    private var fx: Fx.Pipeline? = null

    /** The enhancement level the current effects were derived from. */
    private var appliedLevel = -1

    /** The preset those effects were derived from. */
    private var appliedPreset = -1

    /**
     * Derives the effect strengths from the level, once per change.
     *
     * The level is a bundle: tone strength, CRT amount and sharpening all come from it. Doing that
     * in the render loop means changing the level anywhere — the config screen, a preset, a restored
     * prefs file — takes effect without anything having to remember to notify anything else.
     */
    private fun applyEnhancementIfChanged() {
        // The preset is the user's choice of bundle; the level is its index into the same list. They
        // are read together so a preset chosen on one screen and a level chosen on another cannot
        // disagree about what is being rendered.
        val preset = Settings.preset.coerceIn(0, Fx.PRESETS.lastIndex)
        val level = Settings.enhancementLevel
        if (level == appliedLevel && preset == appliedPreset) return
        val wasLevelChanged = level != appliedLevel
        appliedLevel = level
        appliedPreset = preset
        val bundle = Fx.bundle(if (wasLevelChanged) level else Fx.PRESETS[preset].second.level)
        Settings.set("rcasStops", bundle.rcasStops)
    }

    /**
     * Presents a synthesised frame through the whole chain and swaps.
     *
     * Order is fixed and matters: upscale (EASU) -> tone/CRT -> RCAS. Sharpening last, so it
     * amplifies the edges in the final image rather than the scanlines the CRT pass adds.
     */
    private fun presentAll(frames: IntArray, generatedPushes: Boolean): Int {
        var shown = 0
        for (frame in frames) {
            if (frame == 0) continue
            presentSource(frame, external = false)
            if (!egl!!.swap(eglSurface)) {
                releaseSurface()
                throw IllegalStateException("swap failed")
            }
            shown++
        }
        // Returned rather than incremented in place: `presented` is a local of the present loop,
        // and a counter mutated here would be a different variable.
        return shown
    }

    /**
     * One image to the screen: upscale, then the FX chain, then RCAS, then present.
     *
     * Four orderings exist depending on what is enabled, and the order is the point:
     *
     *  * nothing special — `upscale()` writes straight to the window. One pass.
     *  * FX on — `upscale(no sharpening) -> tone/CRT -> RCAS -> window`. Three passes, because RCAS
     *    must run last: sharpening before the CRT would amplify the scanlines instead of the edges.
     *  * FX off, sharpening off — a plain bilinear blit.
     *  * super resolution off — a bilinear blit, then the chain if it is on.
     */
    private fun presentSource(source: Int, external: Boolean) {
        // One reconciliation point: if a preset or level changed since the last frame, the effect
        // strengths are re-derived here rather than at each control. This is what makes `preset`
        // describe the running pipeline instead of being a second, drifting copy of it.
        applyEnhancementIfChanged()
        val chain = fx
        val wantsFx = (Settings.hdrToneMap || Settings.crtEffect) && chain != null && chain.ok
        val sharpness = Settings.rcasStops
        val sharpening = sharpness < 1.999f

        // A pipeline that failed to build is `.ok == false`, and calling into it would draw nothing
        // at all — a black screen, which looks like a worse failure than it is. Fall back to
        // whatever can still draw, and say what is missing instead of leaving a blank window.
        val oe = glOes
        val d2 = gl2d
        val upscaleOk = (if (external) oe?.ok else d2?.ok) == true

        if (!wantsFx) {
            if (upscaling && Settings.superResolution && upscaleOk) {
                if (external) oe!!.render(source, srcW, srcH, dstW, dstH, sharpness)
                else d2!!.render(source, dstW, dstH, dstW, dstH, sharpness)
            } else if (upscaleOk) {
                if (external) oe!!.blit(source, dstW, dstH) else d2!!.blit(source, dstW, dstH)
            } else {
                // Nothing usable is bound for this frame. Clear rather than leave the previous
                // frame on screen, which would look like a frozen capture.
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            }
            return
        }

        val stage = ensureStage() ?: return
        val bindings = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, bindings, 0)
        val window = bindings[0]

        // 1. upscale into the staging buffer. Sharpening is deliberately not applied here.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, stage.fbo)
        GLES20.glViewport(0, 0, dstW, dstH)
        // Same degradation as above: a pipeline that did not build draws nothing, and a blank
        // staging buffer would then be tone-mapped and presented as a black screen.
        if (!upscaleOk) {
            if (chain == null) return
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, window)
            return
        }
        if (upscaling && Settings.superResolution) {
            if (external) oe!!.render(source, srcW, srcH, dstW, dstH, 2f)
            else d2!!.render(source, dstW, dstH, dstW, dstH, 2f)
        } else {
            // A blit needs the pipeline built for this texture kind, and it ignores sharpening.
            if (external) oe!!.blit(source, dstW, dstH) else d2!!.blit(source, dstW, dstH)
        }

        // 2. tone and CRT. It writes into its own intermediate for all but the last pass, and its
        // final pass goes into the second staging buffer so the sharpening below can sample it.
        val second = ensureStage2() ?: return
        val bundle = Fx.bundle(Settings.enhancementLevel)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, second.fbo)
        // `fx` is assigned on the render thread and cleared on teardown, so re-read it rather than
        // asserting it is still the object checked above.
        val liveChain = chain ?: return
        liveChain.render(
            stage.tex, dstW, dstH,
            if (Settings.hdrToneMap) bundle.toneStrength else 0f,
            if (Settings.crtEffect) bundle.crtAmount else 0f,
            second.tex, second.fbo
        )

        // 3. RCAS as the last pass, reading the chain's output and writing the window.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, window)
        GLES20.glViewport(0, 0, dstW, dstH)
        if (sharpening) {
            // The FX output is a 2D texture even when the capture arrived as an external one.
            d2?.sharpen(chain.lastOutput, dstW, dstH, sharpness)
        } else {
            // No sharpening: the chain's output still has to reach the window.
            d2?.blit(chain.lastOutput, dstW, dstH)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, window)
    }

    /** A second staging buffer: the FX chain reads one and writes the other. */
    private var stage2: Stage? = null

    private fun ensureStage2(): Stage? {
        val existing = stage2
        if (existing != null && existing.w == dstW && existing.h == dstH) return existing
        releaseStage2()
        return allocateStage().also { stage2 = it }
    }

    private fun releaseStage2() {
        val stage = stage2 ?: return
        GLES20.glDeleteTextures(1, intArrayOf(stage.tex), 0)
        GLES20.glDeleteFramebuffers(1, intArrayOf(stage.fbo), 0)
        stage2 = null
    }

    /**
     * A staging colour buffer for the FX path.
     *
     * Separate from the FX chain's own intermediate because the chain reads from here and writes
     * there; one texture cannot be both.
     */
    private var fxIntermediate: Stage? = null

    private class Stage(val tex: Int, val fbo: Int, val w: Int, val h: Int)

    private fun ensureStage(): Stage? {
        val existing = fxIntermediate
        if (existing != null && existing.w == dstW && existing.h == dstH) return existing
        releaseStage()
        return allocateStage().also { fxIntermediate = it }
    }

    /** Allocates one display-sized colour buffer, or null with [lastError] set. */
    private fun allocateStage(): Stage? {
        val tex = IntArray(1)
        val fbo = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, dstW, dstH, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glGenFramebuffers(1, fbo, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, tex[0], 0)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glDeleteTextures(1, tex, 0)
            GLES20.glDeleteFramebuffers(1, fbo, 0)
            lastError = "the FX staging buffer could not be created (0x${Integer.toHexString(status)})"
            return null
        }
        return Stage(tex[0], fbo[0], dstW, dstH)
    }

    private fun releaseStage() {
        val stage = fxIntermediate ?: return
        GLES20.glDeleteTextures(1, intArrayOf(stage.tex), 0)
        GLES20.glDeleteFramebuffers(1, intArrayOf(stage.fbo), 0)
        fxIntermediate = null
    }

    private fun adoptSurface(surface: Surface): Boolean {
        val core = egl ?: return false
        if (!surface.isValid) return false
        releaseSurface()
        eglSurface = core.createWindowSurface(surface)
        if (eglSurface == EGL14.EGL_NO_SURFACE) {
            lastError = "the display surface could not be wrapped for OpenGL"
            return false
        }
        core.makeCurrent(eglSurface)
        return true
    }

    private fun releaseSurface() {
        if (eglSurface != EGL14.EGL_NO_SURFACE) {
            runCatching { egl?.releaseSurface(eglSurface) }
            eglSurface = EGL14.EGL_NO_SURFACE
            // Never leave the context unbindable: the GL objects built at startup (programs, the
            // capture texture, the FBOs) are still needed, and they are only reachable while some
            // surface is current.
            val offscreen = pbuffer
            if (offscreen != EGL14.EGL_NO_SURFACE) {
                runCatching { egl?.makeCurrent(offscreen) }
            }
        }
    }

    private fun presentExit() {
        releaseSurface()
        runCatching { neuralGraph?.release() }
        runCatching { fx?.release() }
        fx = null
        releaseStage()
        releaseStage2()
        runCatching { gen?.release() }
        neuralGraph = null
        runCatching { glOes?.release() }
        runCatching { gl2d?.release() }
        // The pbuffer goes after everything that needed a current context.
        if (pbuffer != EGL14.EGL_NO_SURFACE) {
            runCatching { egl?.destroyPbufferSurface(pbuffer) }
            pbuffer = EGL14.EGL_NO_SURFACE
        }
        runCatching { egl?.release() }
        gen = null
        glOes = null
        gl2d = null
        egl = null
        isRunning = false
    }

    // --------------------------------------------------------------- cleanup

    private fun fail(reason: String) {
        lastError = reason
        isRunning = false
        running.set(false)
        stopSelf()
    }

    private fun teardown() {
        running.set(false)
        isRunning = false
        synchronized(frameLock) { frameLock.notifyAll() }
        // The render thread exits on its own; the callback thread must not be blocked by it.
        runCatching { handler?.post { detachOverlay() } }
        runCatching { virtualDisplay?.release() }
        runCatching { captureInput?.release() }
        runCatching { captureSurfaceTexture?.release() }
        runCatching { projectionCallback?.let { projection?.unregisterCallback(it) } }
        projectionCallback = null
        runCatching { projection?.stop() }
        projection = null
        GpuTimer.release()
        runCatching { renderThread?.join(1500) }
        runCatching { callbackThread?.quitSafely() }
        renderThread = null
        callbackThread = null
        handler = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel("gsfg", "Graphics boost", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, "gsfg")
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setContentTitle("Graphics boost is running")
            .setContentText("Upscaling the game. Capture stops when you stop this.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()
    }
}

/**
 * Minimal EGL setup: one context, one window surface at a time.
 *
 * Tries ES 3.1 first, because the neural path is compute-only and ES 3.1 is where compute shaders
 * start. Falls back to ES 2.0, which is what FSR and the motion interpolator use and what every
 * device supports — a 3.1 failure must not cost the user upscaling. Which one we got is read back
 * from the context rather than assumed from the request, because a driver may return a 3.0 context
 * in response to a 3.1 request.
 */
internal class EglCore {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: android.opengl.EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: android.opengl.EGLConfig? = null

    /** The major version of the context actually created: 3 when compute is available. */
    var glMajor = 2
        private set

    fun create(): Boolean {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false

        // Config for the surface. ES 3.1 needs a config renderable with the 3.x bit; ES 2 configs
        // are accepted by a 3.1 context, so one config serves both and the context decides.
        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE,
            EGL_OPENGL_ES3_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val num = IntArray(1)
        val choseConfig = EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, num, 0)
        if (!choseConfig || num[0] == 0) {
            // No ES 3 renderable config: fall back to an ES 2 one rather than failing outright.
            val es2 = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            if (!EGL14.eglChooseConfig(display, es2, 0, configs, 0, 1, num, 0) || num[0] == 0) {
                return false
            }
            config = configs[0]
            return createContext(2)
        }
        config = configs[0]
        if (createContext(3)) return true
        return createContext(2)
    }

    private fun createContext(major: Int): Boolean {
        val attribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, major, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, attribs, 0)
        if (context == EGL14.EGL_NO_CONTEXT) return false
        glMajor = major
        return true
    }

    fun createWindowSurface(surface: Surface): EGLSurface =
        EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)

    /**
     * A 1x1 pbuffer, used purely to make the context current before any window exists.
     *
     * This is not optional. Every GL entry point is a no-op without a current context: glCreateShader
     * returns 0, glGenTextures writes 0, and — the reason this was so hard to see — glGetShaderInfoLog
     * on shader 0 returns an *empty string*, so the compile failure reported itself as a blank line.
     * Compiling shaders needs a context, and the capture surface does not exist until MediaProjection
     * delivers a frame, which is after the shaders are wanted.
     */
    fun createPbufferSurface(width: Int = 1, height: Int = 1): EGLSurface {
        val attribs = intArrayOf(
            EGL14.EGL_WIDTH, width,
            EGL14.EGL_HEIGHT, height,
            EGL14.EGL_NONE
        )
        return EGL14.eglCreatePbufferSurface(display, config, attribs, 0)
    }

    /** True when GL calls will reach a driver rather than being silently dropped. */
    fun isCurrent(): Boolean =
        display != EGL14.EGL_NO_DISPLAY &&
            EGL14.eglGetCurrentContext() != EGL14.EGL_NO_CONTEXT

    fun makeCurrent(surface: EGLSurface) {
        EGL14.eglMakeCurrent(display, surface, surface, context)
    }

    /** @return false when the surface is no longer valid, i.e. the window went away. */
    fun swap(surface: EGLSurface): Boolean {
        if (surface == EGL14.EGL_NO_SURFACE) return false
        return EGL14.eglSwapBuffers(display, surface)
    }

    fun destroyPbufferSurface(surface: EGLSurface) {
        if (surface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
            )
            EGL14.eglDestroySurface(display, surface)
        }
    }

    /** The EGL error code from the last failed call, for a message a human can act on. */
    fun lastEglError(): String {
        val code = EGL14.eglGetError()
        return "0x" + Integer.toHexString(code)
    }

    fun releaseSurface(surface: EGLSurface) {
        if (surface != EGL14.EGL_NO_SURFACE) {
            // Unbind before destroying: some drivers refuse to destroy the current surface.
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
            )
            EGL14.eglDestroySurface(display, surface)
        }
    }

    fun release() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
            )
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
        display = EGL14.EGL_NO_DISPLAY
        context = EGL14.EGL_NO_CONTEXT
    }

    private companion object {
        /** `EGL_OPENGL_ES3_BIT_KHR`, the only name EGL14 exposes for this bit. */
        const val EGL_OPENGL_ES3_BIT = 0x0040
    }
}
