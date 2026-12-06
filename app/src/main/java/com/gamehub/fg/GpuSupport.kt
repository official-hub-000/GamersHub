package com.gamehub.fg

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Can this device actually run the shim?
 *
 * The shim is GameHub's, and GameHub's optical-flow path is served by XiaoJi's Mesa Turnip fork
 * (`libvulkan_freedreno.so`). `freedreno` is the Adreno driver family. On a Mali device — MediaTek
 * Dimensity, Exynos, Tensor — the shim will load and then fail, or load and do nothing.
 *
 * Rather than let a user find that out by staring at a game that never gets smoother, this reports
 * the GPU family up front and says which side of that line they are on. It reads the renderer string
 * the driver itself reports, so a spoofed `ro.board.platform` cannot fool it.
 */
object GpuSupport {

    /** Result of asking the GL driver who it is. */
    data class Info(
        val renderer: String,
        val vendor: String,
        val version: String,
        val isAdreno: Boolean,
        val isMali: Boolean,
        val vulkanMajorMinor: Pair<Int, Int>?,
        val opticalFlowExtension: Boolean,
    ) {
        /** The one-line verdict this app shows. */
        val verdict: String
            get() = when {
                isAdreno && opticalFlowExtension ->
                    "Adreno with optical-flow support — the GameHub shim's fast path should work."
                isAdreno ->
                    "Adreno, but no optical-flow extension. The shim may fall back or refuse."
                isMali ->
                    "Mali GPU. GameHub's frame generation is built for Adreno (Mesa Turnip / " +
                        "freedreno). Expect it not to work here."
                else -> "Unknown GPU family (${renderer.ifBlank { "unreported" }})."
            }
    }

    /**
     * Probe the GL driver on the main thread and report back.
     *
     * A `GLSurfaceView` is used rather than an EGL detour because it is the only way to get a context
     * guaranteed to be current when the strings are read; reading them without one returns null, and
     * a null renderer string would be reported as "unknown GPU" for every device on earth.
     */
    fun probe(activity: android.app.Activity, onResult: (Info) -> Unit) {
        activity.runOnUiThread {
            val view = GLSurfaceView(activity)
            view.setEGLContextClientVersion(2)
            view.setRenderer(object : GLSurfaceView.Renderer {
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                    val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: ""
                    val vendor = GLES20.glGetString(GLES20.GL_VENDOR) ?: ""
                    val version = GLES20.glGetString(GLES20.GL_VERSION) ?: ""
                    val lower = "$renderer $vendor".lowercase()
                    val info = Info(
                        renderer = renderer,
                        vendor = vendor,
                        version = version,
                        isAdreno = lower.contains("adreno"),
                        isMali = lower.contains("mali"),
                        vulkanMajorMinor = VulkanProbe.version(),
                        opticalFlowExtension = VulkanProbe.hasOpticalFlow(),
                    )
                    activity.runOnUiThread { onResult(info) }
                }

                override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {}
                override fun onDrawFrame(gl: GL10?) {}
            })
            // 1x1 and invisible: this exists to create a context once, not to draw.
            view.layoutParams = android.view.ViewGroup.LayoutParams(1, 1)
            view.visibility = android.view.View.INVISIBLE
            (activity.findViewById<android.view.ViewGroup>(android.R.id.content))
                .addView(view)
        }
    }

    /** The vendor family name, for the report. */
    fun family(info: Info): String = when {
        info.isAdreno -> "Adreno (Qualcomm)"
        info.isMali -> "Mali (Arm)"
        else -> "unknown"
    }
}
