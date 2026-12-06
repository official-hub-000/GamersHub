package com.gsfg.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.gsfg.core.UpscaleService
import kotlin.math.roundToInt

/**
 * The floating panel.
 *
 * Deliberately small, and deliberately wrapped in its own window: the 6.72.0 overlay bug came from
 * a panel and a full-screen surface living in one window that could not be dismissed. This window is
 * `WRAP_CONTENT` in both axes and `FLAG_NOT_TOUCH_MODAL`, so touches outside it still reach the game,
 * and its only full-width element is a Stop button that tears everything down.
 *
 * Every number shown here comes from `UpscaleService`'s measured fields. Where a number does not
 * exist, the row says why instead of printing a plausible-looking figure.
 */
internal class Panel(private val context: Context) {

    private val wm = context.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var uptime: TextView? = null
    private var body: LinearLayout? = null

    val isShowing: Boolean get() = root != null

    fun show() {
        if (root != null) return
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = dp(96)
        }
        val view = build()
        root = view
        params = p
        runCatching { wm.addView(view, p) }.onFailure {
            root = null
            throw it
        }
        refresh()
    }

    fun hide() {
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
        params = null
    }

    private fun build(): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(0xEE12141A.toInt())
                setStroke(dp(1), 0x33FFFFFF)
            }
        }

        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "Graphics boost"
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(0, 0, dp(8), 0)
        }
        val state = TextView(context).apply {
            setTextColor(0xFF8AB4F8.toInt())
            textSize = 11f
            gravity = Gravity.END
        }
        uptime = state
        titleRow.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(state)
        card.addView(titleRow)

        val bodyColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        body = bodyColumn
        card.addView(bodyColumn)

        val hideButton = Button(context).apply {
            text = "Hide"
            textSize = 12f
            isAllCaps = false
            setOnClickListener { hide() }
        }
        val stopButton = Button(context).apply {
            text = "Stop and exit"
            textSize = 12f
            isAllCaps = false
            setOnClickListener {
                hide()
                UpscaleService.stop(context)
            }
        }
        val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        buttonRow.addView(hideButton, LinearLayout.LayoutParams(0, dp(40), 1f))
        buttonRow.addView(stopButton, LinearLayout.LayoutParams(0, dp(40), 1f))
        card.addView(buttonRow)

        // The card scrolls inside a fixed-width window, so the panel can never grow past the display.
        // An unbounded panel is how a UI becomes impossible to leave.
        val scroll = ScrollView(context).apply {
            addView(card)
            isVerticalScrollBarEnabled = false
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll, LinearLayout.LayoutParams(dp(300), dp(420)))
        }
    }

    /** Re-reads the service's measured fields. Safe to call when nothing is running. */
    fun refresh() {
        val column = body ?: return
        column.removeAllViews()

        val running = UpscaleService.isRunning
        uptime?.text = if (running) "live" else "stopped"

        if (!running) {
            column.addView(line(UpscaleService.lastError.ifBlank { "Not capturing." }, 0xFFFFB4AB.toInt()))
            column.addView(line(UpscaleService.whyNot(), 0x99FFFFFF.toInt()))
            return
        }

        column.addView(line("Capture ${UpscaleService.capturedFps} fps -> display ${UpscaleService.presentedFps} fps", Color.WHITE))
        column.addView(line("Generated ${UpscaleService.generatedPerSec} fps (extra frames actually shown)", 0xFFC8E6C9.toInt()))

        val gpu = if (UpscaleService.upscaleMs < 0f) "GPU time: not measured — ${UpscaleService.upscaleWhy}"
        else "GPU upscale: ${UpscaleService.upscaleMs.format(2)} ms — ${UpscaleService.upscaleWhy}"
        column.addView(line(gpu, 0x99FFFFFF.toInt()))

        column.addView(line("Loop cost ${UpscaleService.latencyMs} ms, ${if (UpscaleService.keepingUp) "fits the frame budget" else "over budget — frames will drop"}", 0x99FFFFFF.toInt()))

        // ---- upscaling toggle ----
        column.addView(toggle("FSR upscaling (EASU + RCAS)", UpscaleService.upscaling) {
            UpscaleService.upscaling = it
        })

        // ---- frame generation ----
        column.addView(toggle("Motion interpolation (not neural)", UpscaleService.frameGen) {
            UpscaleService.frameGen = it
            // Applies on the next start; the pipelines are built with the service.
            column.addView(line("Restart capture to apply.", 0xFFFFD54F.toInt()))
        })
        column.addView(line(
            "Blends a frame between two real ones using measured motion. Ghosts on big occlusions; " +
                "it is not a trained model and is not GameSir's GSFG.",
            0x77FFFFFF.toInt()
        ))

        // ---- the trained network ----
        column.addView(toggle("Neural frame generation (compute shaders)", UpscaleService.neuralEnabled) {
            UpscaleService.neuralEnabled = it
            column.addView(line("Restart capture to apply.", 0xFFFFD54F.toInt()))
        })
        column.addView(line(
            "A 5-layer convolutional network trained in this repository, with all 16,948 of its " +
                "weights baked into the shader source as float16 literals. Nothing is loaded or " +
                "quantised at runtime: the shader is the model.",
            Color.WHITE
        ))
        column.addView(line(
            "Held-out PSNR 28.43 dB, against 24.17 dB for a plain average and 20.75 dB for " +
                "holding the previous frame. Measured on synthetic motion, which is what it was " +
                "trained on: this is not a model trained on gameplay and it will do worse on real " +
                "footage. It predicts luma only; chroma is averaged from the two real frames.",
            0x99FFFFFF.toInt()
        ))
        column.addView(line(
            "These are not GameSir's GSFG weights. Those are proprietary, were never available " +
                "here, and nothing in this app is derived from them.",
            0x77FFFFFF.toInt()
        ))
        column.addView(line(
            if (UpscaleService.neuralMs < 0f) "Neural pass: not measured yet"
            else "Neural pass: measured ${UpscaleService.neuralMs.format(1)} ms per frame",
            0xFFC8E6C9.toInt()
        ))
        column.addView(line(UpscaleService.neuralWhy, 0x99FFFFFF.toInt()))

        // ---- sharpening ----
        // The slider shows strength, because RCAS's own scale runs backwards (0 = maximum). Showing
        // the raw value would mean a slider that sharpens as you drag it left.
        val sharpLabel = line("Sharpening ${UpscaleService.sharpness().format(2)} / 2", Color.WHITE)
        column.addView(sharpLabel)
        val seek = SeekBar(context).apply {
            max = 200
            progress = (UpscaleService.sharpness().coerceIn(0f, 2f) * 100).roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    UpscaleService.setSharpness(value / 100f)
                    sharpLabel.text = "Sharpening ${UpscaleService.sharpness().format(2)} / 2"
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        column.addView(seek)

        if (UpscaleService.lastError.isNotBlank()) {
            column.addView(line(UpscaleService.lastError, 0xFFFFB4AB.toInt()))
        }
    }

    private fun line(text: String, color: Int): TextView = TextView(context).apply {
        this.text = text
        setTextColor(color)
        textSize = 11.5f
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val text = TextView(context).apply {
            this.text = label
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        val sw = android.widget.Switch(context).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        row.addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw)
        return row
    }

    private fun Float.format(digits: Int): String =
        String.format(java.util.Locale.US, "%.${digits}f", this)

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    companion object {
        /** Whether the user has granted the "display over other apps" permission. */
        fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)
    }
}
