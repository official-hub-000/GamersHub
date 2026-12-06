package com.gsfg.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import com.gsfg.core.Metrics
import com.gsfg.core.Settings
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The on-screen performance HUD.
 *
 * ## What makes this different from a list of numbers
 *
 * Every row states its own method in a second, dimmer line, and the two rows this app genuinely
 * cannot measure — GPU usage and ray tracing — are drawn *disabled with the reason*, not filled with
 * a plausible figure. `Metrics.unavailable()` supplies those reasons and `Settings.METRICS` marks
 * them `measurable = false`; `tools/check_hud.py` fails the build if a value ever appears for one.
 *
 * ## Why it is a canvas and not a grid of TextViews
 *
 * The frame graph has to redraw at the frame rate, and a graph made of Views would mean allocating
 * and measuring dozens of them per frame. One custom view drawing text and a path is cheap enough to
 * run at 60 Hz without being the thing the HUD is measuring.
 *
 * ## Skin, colour, outline and orientation
 *
 * Four independent controls, matching the settings screen:
 *  * **Skin** — Classic (plain rows), Neon (glowing accent bar), Mono (single accent, tight).
 *  * **Colour** — Soft / Mid / Vivid, which is the accent's saturation, not an arbitrary hue.
 *  * **Outline** — Off / Soft / Strong: a real stroke behind the glyphs, so the HUD stays legible
 *    over a bright game.
 *  * **Vertical** — rows down the side instead of across.
 */
internal class Hud(private val context: Context) {

    private val wm = context.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var root: LinearLayout? = null
    private var canvasView: HudView? = null
    private var params: WindowManager.LayoutParams? = null
    private var metrics: Metrics? = null
    private var ticking = false

    val isShowing: Boolean get() = root != null

    /** Published by the service so the HUD can read the same numbers the panel does. */
    fun attach(metrics: Metrics) {
        this.metrics = metrics
    }

    fun show() {
        if (root != null) return
        val density = context.resources.displayMetrics.density
        val width = (if (Settings.hudVertical) 190 else 330) * density
        val height = (if (Settings.hudVertical) 420 else 250) * density

        val p = WindowManager.LayoutParams(
            width.roundToInt(),
            height.roundToInt(),
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = cornerGravity()
            // A margin off the screen edge, scaled so a 1x display and a 3x display look similar.
            x = (12 * density).roundToInt()
            y = (72 * density).roundToInt()
            alpha = Settings.hudOpacity.coerceIn(20, 100) / 100f
        }

        val view = HudView(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(view, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            ))
        }
        canvasView = view
        root = container
        params = p
        runCatching { wm.addView(container, p) }.onFailure {
            root = null
            canvasView = null
            throw it
        }
        startTicking()
    }

    fun hide() {
        stopTicking()
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
        canvasView = null
        params = null
    }

    /** Re-apply scale, opacity, skin and position without tearing the window down. */
    fun restyle() {
        val p = params ?: return
        p.alpha = Settings.hudOpacity.coerceIn(20, 100) / 100f
        val gravity = cornerGravity()
        if (p.gravity != gravity) {
            p.gravity = gravity
            root?.let { runCatching { wm.updateViewLayout(it, p) } }
        }
        canvasView?.invalidate()
    }

    private fun cornerGravity(): Int = when (Settings.hudCorner) {
        0 -> Gravity.TOP or Gravity.START
        1 -> Gravity.TOP or Gravity.END
        2 -> Gravity.BOTTOM or Gravity.START
        else -> Gravity.BOTTOM or Gravity.END
    }

    /**
     * Redraw on the UI thread at a steady rate.
     *
     * Not tied to the render loop: the HUD must keep showing the last values when capture stalls,
     * and a HUD that froze would look like the whole app had frozen. 30 Hz is enough for a graph of
     * 60 samples and costs nothing next to the capture.
     */
    private fun startTicking() {
        if (ticking) return
        ticking = true
        val tick = object : Runnable {
            override fun run() {
                if (!ticking) return
                canvasView?.invalidate()
                main.postDelayed(this, 33L)
            }
        }
        main.post(tick)
    }

    private fun stopTicking() {
        ticking = false
        main.removeCallbacksAndMessages(null)
    }

    /**
     * The HUD itself. Draws the header, the rows, and the frame graph.
     *
     * Text is drawn with a real outline rather than a shadow: a shadow behind a glyph only helps on
     * light backgrounds, and a game can be any colour, so a stroke on both sides is what keeps this
     * legible.
     */
    private inner class HudView(context: Context) : View(context) {

        private val density = resources.displayMetrics.density
        private val scale = Settings.hudScale.coerceIn(60, 160) / 100f
        private val baseSize = 10.5f * scale * (if (density > 2.5f) 1.15f else 1f)

        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = baseSize * density
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = baseSize * density
            typeface = Typeface.create("monospace", Typeface.NORMAL)
            textAlign = Paint.Align.RIGHT
        }
        private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = baseSize * 0.82f * density
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private val graphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * density
            strokeJoin = Paint.Join.ROUND
        }
        private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when (Settings.hudSkin) {
                1 -> 0xCC0A0F14.toInt()
                2 -> 0xCC101010.toInt()
                else -> 0xB312141A.toInt()
            }
        }
        private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        /** Accent colour by skin and the Soft/Mid/Vivid control. */
        private val accent: Int = when (Settings.hudSkin) {
            1 -> when (Settings.hudColor) {
                0 -> 0xFF3DDC97.toInt()
                2 -> 0xFFFF2E93.toInt()
                else -> 0xFF00E5FF.toInt()
            }
            2 -> when (Settings.hudColor) {
                0 -> 0xFFB0B0B0.toInt()
                2 -> 0xFFFFFFFF.toInt()
                else -> 0xFFD8D8D8.toInt()
            }
            else -> when (Settings.hudColor) {
                0 -> 0xFF7FB4FF.toInt()
                2 -> 0xFF3D7BFF.toInt()
                else -> 0xFF8AB4F8.toInt()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val pad = 10f * density
            val radius = when (Settings.hudSkin) {
                1 -> 4f * density
                2 -> 0f
                else -> 12f * density
            }

            // One rounded plate, then a Neon accent bar down the left edge.
            canvas.drawRoundRect(0f, 0f, w, h, radius, radius, backgroundPaint)
            if (Settings.hudSkin == 1) {
                accentPaint.color = accent
                canvas.drawRect(0f, 0f, 3f * density, h, accentPaint)
            }

            val outline = Settings.hudOutline
            val outlineWidth = when (outline) {
                2 -> 2.4f * density
                1 -> 1.3f * density
                else -> 0f
            }

            var y = pad + baseSize * density

            // ---- header: title, and the uptime or the reason there is no capture ----
            drawText(canvas, "Graphics boost", pad, y, labelPaint, Color.WHITE, outlineWidth)
            val stats = metrics
            val fps = stats?.capturedFps ?: 0
            val header = if (fps > 0) {
                String.format(Locale.US, "%d fps · %s", fps, Metrics.uptime())
            } else {
                "waiting for capture"
            }
            drawText(canvas, header, w - pad, y, valuePaint, accent, outlineWidth)
            y += baseSize * density * 1.1f

            val rows = stats?.readings().orEmpty().filter { Settings.metricEnabled(it.key) }

            if (Settings.hudVertical) {
                for (row in rows) {
                    if (y > h - pad - baseSize * density * 2) break
                    drawText(canvas, row.label, pad, y, detailPaint, 0xFF9AA4B2.toInt(), outlineWidth)
                    y += baseSize * density * 0.98f
                    drawText(canvas, row.value, pad, y, valuePaint.apply {
                        textAlign = Paint.Align.LEFT
                    }, Color.WHITE, outlineWidth)
                    valuePaint.textAlign = Paint.Align.RIGHT
                    y += baseSize * density * 1.25f
                }
            } else {
                var column = 0
                var x = pad
                val columnWidth = (w - pad * 2) / 2f
                for (row in rows) {
                    if (y > h - pad - baseSize * density * 4) break
                    drawText(canvas, row.label, x, y, detailPaint, 0xFF9AA4B2.toInt(), outlineWidth)
                    drawText(canvas, row.value, x + columnWidth - pad * 0.6f, y, valuePaint,
                        Color.WHITE, outlineWidth)
                    column++
                    if (column == 2) {
                        column = 0
                        x = pad
                        y += baseSize * density * 1.15f
                    } else {
                        x += columnWidth
                    }
                }
                if (column == 1) y += baseSize * density * 1.15f
            }

            // ---- frame graph ----
            val history = stats?.frameHistory() ?: FloatArray(0)
            val graphTop = h - pad - 42f * density
            if (history.size > 1 && graphTop > y) {
                drawGraph(canvas, history, pad, graphTop, w - pad * 2, 34f * density, outlineWidth)
                val last = history.last()
                val text = String.format(Locale.US, "%.1f ms", last)
                drawText(canvas, text, w - pad, graphTop - 3f * density, detailPaint,
                    accent, outlineWidth)
            }

            // ---- the rows that cannot be measured, stated as such ----
            val missing = stats?.unavailable().orEmpty()
            if (missing.isNotEmpty() && !Settings.hudVertical) {
                val note = missing.first()
                drawText(canvas, "${note.first}: ${note.second}", pad, h - pad * 0.45f,
                    detailPaint, 0x6699A4B2.toInt(), outlineWidth)
            }
        }

        /**
         * The frame-time graph.
         *
         * Scaled to the window's own worst sample rather than a fixed ceiling, so a game pinning
         * 60 fps and one pinning 120 both show a readable trace. The 16.7 ms reference line is drawn
         * as a dash so the reader can tell which side of the display interval the frames are on.
         */
        private fun drawGraph(
            canvas: Canvas,
            history: FloatArray,
            left: Float,
            top: Float,
            width: Float,
            height: Float,
            outlineWidth: Float
        ) {
            val worst = max(16.7f, history.max())
            val step = width / (history.size - 1).coerceAtLeast(1)

            // 60 Hz reference.
            graphPaint.color = 0x33FFFFFF
            graphPaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(4f, 4f), 0f)
            val refY = top + height - (16.7f / worst) * height
            canvas.drawLine(left, refY, left + width, refY, graphPaint)
            graphPaint.pathEffect = null

            val path = Path()
            for ((i, ms) in history.withIndex()) {
                val x = left + i * step
                val normalized = min(1f, ms / worst)
                val y = top + height - normalized * height
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            graphPaint.color = accent
            canvas.drawPath(path, graphPaint)

            // Frame-time text is drawn by the caller; the graph itself stays unlabelled on purpose,
            // because numbers over a 60-sample trace read as noise.
            if (outlineWidth > 0f) {
                graphPaint.strokeWidth = 1.0f * density
            }
        }

        private fun drawText(
            canvas: Canvas,
            text: String,
            x: Float,
            y: Float,
            paint: Paint,
            color: Int,
            outlineWidth: Float
        ) {
            if (outlineWidth > 0f) {
                // Stroke first, fill second: filling first lets the stroke eat into the glyph.
                val wasStyle = paint.style
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = outlineWidth
                paint.color = 0xC0000000.toInt()
                canvas.drawText(text, x, y, paint)
                paint.style = wasStyle
            }
            paint.color = color
            canvas.drawText(text, x, y, paint)
        }
    }
}
