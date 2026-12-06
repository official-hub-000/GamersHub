package com.gamehub.fg

import android.app.Activity
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.view.View
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Which GPU is actually in this device.
 *
 * Read from the GL driver's own renderer string, so a spoofed `ro.board.platform` cannot fool it.
 * This matters because the shim's motion estimation calls `VK_NV_optical_flow`, and the only driver
 * on Android that implements it is XiaoJi's Mesa Turnip fork — Adreno only. On Mali the shim loads,
 * fails to create its interpolation backend, logs one line, and quietly does nothing.
 */
object GpuSupport {

    data class Info(
        val renderer: String,
        val vendor: String,
        val isAdreno: Boolean,
        val isMali: Boolean,
        val probed: Boolean = true,
    ) {
        val family: String
            get() = when {
                !probed -> "could not be read"
                isAdreno -> "Adreno (Qualcomm)"
                isMali -> "Mali (Arm)"
                renderer.contains("PowerVR", true) -> "PowerVR (Imagination)"
                renderer.contains("Xclipse", true) -> "Xclipse (Samsung/AMD)"
                else -> "unrecognised"
            }

        /** One sentence the user can act on. */
        val shortVerdict: String
            get() = when {
                !probed -> "The GL driver returned no context, so the GPU family is unknown. " +
                    "Frame generation cannot be claimed to work without this."
                isAdreno -> "Adreno — the hardware family Turnip supports."
                isMali -> "Mali — Turnip does not support this GPU, so frame generation cannot run."
                else -> "Not an Adreno GPU, so Turnip cannot drive it."
            }
    }

    /**
     * Create a GL context once and read the strings.
     *
     * A `GLSurfaceView` rather than a bare EGL detour, because the strings are only valid while a
     * context is current, and a null renderer string would be reported as "unknown GPU" everywhere.
     */
    fun probe(activity: Activity, onResult: (Info) -> Unit) {
        // The screenshot of this build showed "Reading the GPU..." forever: if GLSurfaceView fails
        // to create a context the renderer callback never runs and the screen waits for a result
        // that cannot arrive. Deliver exactly one answer, and an honest "unavailable" one when the
        // context does not come up.
        var delivered = false
        val deliver: (Info) -> Unit = { info ->
            if (!delivered) {
                delivered = true
                onResult(info)
            }
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            deliver(Info("", "", false, false, probed = false))
        }, 2500)
        activity.runOnUiThread {
            val view = GLSurfaceView(activity)
            view.setEGLContextClientVersion(2)
            view.setRenderer(object : GLSurfaceView.Renderer {
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                    val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: ""
                    val vendor = GLES20.glGetString(GLES20.GL_VENDOR) ?: ""
                    val lower = "$renderer $vendor".lowercase()
                    val info = Info(
                        renderer = renderer,
                        vendor = vendor,
                        isAdreno = lower.contains("adreno"),
                        isMali = lower.contains("mali"),
                    )
                    activity.runOnUiThread {
                        view.visibility = View.GONE
                        deliver(info)
                    }
                }

                override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {}
                override fun onDrawFrame(gl: GL10?) {}
            })
            // 1x1 and invisible: this exists to create a context once, not to draw.
            view.layoutParams = android.view.ViewGroup.LayoutParams(1, 1)
            view.visibility = View.INVISIBLE
            activity.findViewById<android.view.ViewGroup>(android.R.id.content).addView(view)
        }
    }
}
