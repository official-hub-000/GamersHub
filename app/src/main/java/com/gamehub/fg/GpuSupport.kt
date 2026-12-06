package com.gamehub.fg

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import java.io.File

/**
 * Which GPU is in this device, read from the driver itself.
 *
 * ## Why this does not use GLSurfaceView
 *
 * The first two builds did, and on the user's phone the row stayed at "could not be read" forever.
 * The cause is structural: `GLSurfaceView` only creates an EGL context when its **window surface**
 * exists, and a helper view added `INVISIBLE` at 1x1 never gets one. Nothing was wrong with the GPU;
 * the probe was waiting for a surface that could not arrive.
 *
 * ## What it does instead
 *
 * `EGL14` with a **pbuffer** surface, which needs no window at all: create a display, bind GLES, pick
 * an ES2 config, make a 1x1 off-screen surface current, and read `GL_RENDERER` / `GL_VENDOR`. This is
 * the standard headless probe and it is deterministic.
 *
 * If even that fails (a broken EGL implementation, or one that refuses pbuffers), the family is
 * inferred from the driver libraries actually installed on the device. That is weaker evidence than a
 * renderer string, so it is reported as such — but it still beats showing "unknown" on a phone whose
 * `/vendor/lib64/egl` says `libGLES_mali.so` in plain letters.
 */
object GpuSupport {

    data class Info(
        val renderer: String,
        val vendor: String,
        val isAdreno: Boolean,
        val isMali: Boolean,
        /** How the family was determined, so the screen never passes off a guess as a reading. */
        val source: Source,
    ) {
        enum class Source {
            /** `GL_RENDERER` from a live EGL context. The strongest evidence available. */
            RENDERER_STRING,
            /** Inferred from the vendor EGL/Vulkan driver files. Real, but indirect. */
            DRIVER_FILES,
            /** Nothing worked. */
            NONE,
        }

        val probed: Boolean get() = source != Source.NONE

        val family: String
            get() = when {
                !probed -> "could not be read"
                isAdreno -> "Adreno (Qualcomm)"
                isMali -> "Mali (Arm)"
                renderer.contains("PowerVR", true) -> "PowerVR (Imagination)"
                renderer.contains("Xclipse", true) -> "Xclipse (Samsung/AMD)"
                else -> renderer.ifBlank { "unrecognised" }
            }

        /** One sentence the user can act on. */
        val shortVerdict: String
            get() = when {
                !probed -> "The GPU family could not be determined on this device."
                isAdreno -> "Adreno — the hardware family Turnip supports."
                isMali -> "Mali — Turnip does not support this GPU, so frame generation cannot run."
                else -> "Not an Adreno GPU, so Turnip cannot drive it."
            }

        /** How to read the row. */
        val provenance: String
            get() = when (source) {
                Source.RENDERER_STRING -> "from the GL renderer string"
                Source.DRIVER_FILES -> "from the driver files on this device (no GL context)"
                Source.NONE -> "no reading available"
            }
    }

    /** Directories where Android keeps vendor graphics drivers. */
    private val DRIVER_DIRS = listOf(
        "/vendor/lib64/egl", "/vendor/lib64/hw", "/vendor/lib64",
        "/system/lib64/egl", "/system/lib64",
    )

    /** Run the probe off the main thread; it takes a few milliseconds and never blocks on a window. */
    fun probe(onResult: (Info) -> Unit) {
        val thread = Thread {
            val info = probeNow()
            onResult(info)
        }
        thread.name = "gpu-probe"
        thread.isDaemon = true
        thread.start()
    }

    fun probeNow(): Info {
        val fromEgl = viaEgl()
        if (fromEgl != null) return fromEgl
        val fromFiles = viaDriverFiles()
        if (fromFiles != null) return fromFiles
        return Info("", "", false, false, Info.Source.NONE)
    }

    /**
     * Read the renderer string from a 1x1 pbuffer context.
     *
     * Every step is torn down in `finally`; a leaked display or context here would be worse than a
     * wrong answer, because it would break the next probe.
     */
    private fun viaEgl(): Info? {
        var display: EGLDisplay? = null
        var context: EGLContext? = null
        var surface: EGLSurface? = null
        return try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return null
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null

            if (!EGL14.eglBindAPI(EGL14.EGL_OPENGL_ES_API)) return null

            val attribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, numConfigs, 0)) return null
            if (numConfigs[0] <= 0) return null
            val config = configs[0] ?: return null

            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
            )
            if (context == EGL14.EGL_NO_CONTEXT) return null

            surface = EGL14.eglCreatePbufferSurface(
                display, config,
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
            )
            if (surface == EGL14.EGL_NO_SURFACE) return null

            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null

            val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: ""
            val vendor = GLES20.glGetString(GLES20.GL_VENDOR) ?: ""
            if (renderer.isBlank() && vendor.isBlank()) return null
            classify(renderer, vendor, Info.Source.RENDERER_STRING)
        } catch (_: Throwable) {
            null
        } finally {
            try {
                if (display != null && display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(
                        display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT,
                    )
                    if (surface != null && surface != EGL14.EGL_NO_SURFACE) {
                        EGL14.eglDestroySurface(display, surface)
                    }
                    if (context != null && context != EGL14.EGL_NO_CONTEXT) {
                        EGL14.eglDestroyContext(display, context)
                    }
                    EGL14.eglTerminate(display)
                }
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Infer the family from the driver libraries, which are world-readable.
     *
     * A MediaTek/Arm device has `libGLES_mali.so`; a Qualcomm one has `libGLESv2_adreno.so`. Seeing the
     * file is not the same as a successful context, which is why [Info.source] records the difference
     * and the screen says where the answer came from.
     */
    private fun viaDriverFiles(): Info? {
        val names = buildList {
            DRIVER_DIRS.forEach { dir ->
                File(dir).listFiles()?.forEach { add(it.name.lowercase()) }
            }
        }
        if (names.isEmpty()) return null
        val mali = names.any { it.contains("mali") }
        val adreno = names.any { it.contains("adreno") }
        return when {
            adreno && !mali -> Info("Adreno (driver files)", "Qualcomm", true, false, Info.Source.DRIVER_FILES)
            mali && !adreno -> Info("Mali (driver files)", "Arm", false, true, Info.Source.DRIVER_FILES)
            else -> null
        }
    }

    private fun classify(renderer: String, vendor: String, source: Info.Source): Info {
        val lower = "$renderer $vendor".lowercase()
        return Info(
            renderer = renderer,
            vendor = vendor,
            isAdreno = lower.contains("adreno"),
            isMali = lower.contains("mali"),
            source = source,
        )
    }
}
