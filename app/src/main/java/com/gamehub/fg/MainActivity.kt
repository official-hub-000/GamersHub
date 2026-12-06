package com.gamehub.fg

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import java.io.File

/**
 * One screen. Every row is either a control that writes the real control block, or a measurement.
 * Nothing here is decorative, and nothing claims success it did not observe.
 */
class MainActivity : ComponentActivity() {

    private lateinit var status: TextView
    private lateinit var gpuText: TextView
    private lateinit var chainText: TextView
    private lateinit var envText: TextView
    private lateinit var hostRow: LinearLayout
    private lateinit var enabledSwitch: Switch
    private lateinit var flowScaleBar: SeekBar
    private lateinit var flowScaleLabel: TextView
    private lateinit var modelSwitch: Switch
    private lateinit var multLabel: TextView
    private lateinit var readback: TextView

    private var multiplier = 2
    private var gpu: GpuSupport.Info? = null
    private var turnip: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(build())

        val r = ShimInstaller.install(this)
        status.text = if (r.ok) "Shim installed · control block at ${r.controlPath}"
                       else r.message
        refreshChain()
        writeControl()
        GpuSupport.probe(this) { info ->
            gpu = info
            gpuText.text = "${info.family}\n${info.renderer}\n${info.shortVerdict}\n" +
                VulkanProbe.describe(this)
            gpuText.setTextColor(if (info.isAdreno) 0xFFC8E6C9.toInt() else 0xFFFFB4AB.toInt())
            refreshChain()
        }
    }

    private fun build(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF08090C.toInt())
            setPadding(dp(18), dp(28), dp(18), dp(24))
        }

        root.addView(title("GameHub frame generation"))
        root.addView(body("Drives Tencent's own AI frame-generation shim (libGameScopeVK, taken from " +
            "GameHub 6.0.1) using GameHub's own 10-byte control block. Not a reimplementation."))

        status = TextView(this).apply {
            setTextColor(0xFF9AA4B2.toInt()); textSize = 12f
            setPadding(0, dp(12), 0, dp(6))
        }
        root.addView(status)

        // ---- this device
        root.addView(title("This device", 15f))
        gpuText = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 12.5f
            setPadding(0, dp(4), 0, dp(10))
            text = "Reading the GPU…"
        }
        root.addView(gpuText)

        // ---- the chain this app sets
        root.addView(title("Driver chain", 15f))
        chainText = TextView(this).apply {
            setTextColor(0xFFC8E6C9.toInt()); textSize = 11.5f
            setTextIsSelectable(true)
            setPadding(0, dp(4), 0, dp(6))
        }
        root.addView(chainText)

        // ---- controls
        root.addView(title("Frame generation", 15f))
        enabledSwitch = Switch(this).apply {
            text = "Enable AI frame generation"
            isChecked = true
            setOnCheckedChangeListener { _, _ -> writeControl() }
        }
        root.addView(enabledSwitch)
        root.addView(body("Byte 2 of the block. GameHub's compositor reads it every frame.", topPad = 2))

        flowScaleLabel = TextView(this).apply {
            setTextColor(0xFF9AA4B2.toInt()); textSize = 12f
            text = "Motion estimation scale: 100%"
            setPadding(0, dp(10), 0, 0)
        }
        root.addView(flowScaleLabel)
        flowScaleBar = SeekBar(this).apply {
            max = 80
            progress = 80
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    flowScaleLabel.text = "Motion estimation scale: ${20 + p}%"
                    if (fromUser) writeControl()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(flowScaleBar)
        root.addView(body("Float32 at bytes 4-7, clamped 0.2-1.0 by the shim's own reader. " +
            "Lower trades precision for GPU time.", topPad = 0))

        modelSwitch = Switch(this).apply {
            text = "Clear model (sharper, more GPU)"
            setOnCheckedChangeListener { _, _ -> writeControl() }
        }
        root.addView(modelSwitch)
        root.addView(body("Byte 8: 0 = standard, 1 = clear.", topPad = 2))

        val multRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        multRow.addView(body("Multiplier", topPad = 12))
        multLabel = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 13f
            text = "  2x"
            setPadding(0, dp(12), 0, 0)
        }
        multRow.addView(multLabel)
        root.addView(multRow)
        root.addView(Button(this).apply {
            text = "Cycle multiplier"
            isAllCaps = false
            setOnClickListener {
                multiplier = if (multiplier >= 4) 2 else multiplier + 1
                multLabel.text = "  ${multiplier}x"
                writeControl()
            }
        })
        root.addView(body("Byte 9. GameHub ships 2x; 3x and 4x are what the field accepts, not " +
            "what GameHub itself renders.", topPad = 0))

        readback = TextView(this).apply {
            setTextColor(0xFFFFD180.toInt()); textSize = 11.5f
            setTextIsSelectable(true)
            setPadding(0, dp(10), 0, dp(4))
        }
        root.addView(readback)

        // ---- run a game
        root.addView(title("Hand it to a game", 15f))
        root.addView(body("A Vulkan ICD is chosen by the environment a process starts with. This app " +
            "can set that for a process it starts, and cannot for a game started from the home " +
            "screen — Android has no API for that without root.", topPad = 4))
        envText = TextView(this).apply {
            setTextColor(0xFFC8E6C9.toInt()); textSize = 11f
            setTextIsSelectable(true)
            setPadding(0, dp(6), 0, dp(6))
        }
        root.addView(envText)
        hostRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(hostRow)

        // ---- limits
        root.addView(title("What this cannot do", 15f))
        root.addView(body(
            "• It cannot inject into a game the home screen launches. Same limit GameHub has; it is " +
            "why GameHub runs games inside its own container.\n" +
            "• It cannot work on a Mali GPU. Motion estimation on Android exists only in Turnip " +
            "(Adreno).\n" +
            "• It cannot supply the X11/xcb libraries the shim links against. They are not part of " +
            "Android, so the shim can be installed but not loaded by a plain Android process.\n" +
            "• It cannot redistribute the shim. It is Tencent's file from GameHub 6.0.1.",
            topPad = 4))

        // ---- log
        root.addView(Button(this).apply {
            text = "Show launch log"
            isAllCaps = false
            setOnClickListener {
                val log = Launcher.readLog(this@MainActivity)
                envText.text = if (log.isBlank()) "The log is empty — nothing launched yet." else log
            }
        })

        return ScrollView(this).apply { addView(root) }
    }

    private fun writeControl() {
        val path = Paths.control(this)
        val ok = ControlBlock.write(
            path,
            enabledSwitch.isChecked,
            (20 + flowScaleBar.progress) / 100f,
            if (modelSwitch.isChecked) 1 else 0,
            multiplier,
        )
        // Read back from the file rather than echoing what was written: the point of this row is to
        // show what a consumer would actually see, including the shim's clamping.
        val c = ControlBlock.read(path)
        readback.text = when {
            !ok -> "Could not write the control block at $path"
            c == null -> "Wrote the control block but could not read it back."
            else -> "Read back from ${path.name}: enabled=${if (c.enabled) 1 else 0}, " +
                "scale=${"%.2f".format(c.flowScale)}, model=${c.model}, mult=${c.multiplier}x, " +
                "fpsLimit(bytes 0-1, untouched)=${c.fpsLimit}"
        }
    }

    private fun refreshChain() {
        turnip = Drivers.turnipPath()
        val hosts = Launcher.installedHosts(this)
        val env = Launcher.environment(this, turnip)

        val (verdict, canRun) = Drivers.verdict(this, gpu, turnip, hosts.map { it.pkg to it.label })
        chainText.text = verdict
        chainText.setTextColor(if (canRun) 0xFFC8E6C9.toInt() else 0xFFFFB4AB.toInt())

        envText.text = env.joinToString("\n")

        hostRow.removeAllViews()
        if (hosts.isEmpty()) {
            hostRow.addView(body("No host installed. Termux, Winlator, GameHub, GameNative or " +
                "Bannerlator is needed to carry the environment into a game."))
        } else {
            hosts.forEach { h ->
                hostRow.addView(Button(this).apply {
                    text = "Hand to ${h.label}"
                    isAllCaps = false
                    setOnClickListener {
                        val r = Launcher.launch(this@MainActivity, h, turnip)
                        status.text = r.message
                    }
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        }
        hostRow.addView(Button(this).apply {
            text = "Re-check this device"
            isAllCaps = false
            setOnClickListener { refreshChain() }
        })
    }

    private fun title(t: String, size: Float = 21f) = TextView(this).apply {
        text = t; setTextColor(Color.WHITE); textSize = size
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun body(t: String, topPad: Int = 0) = TextView(this).apply {
        text = t; setTextColor(0xFF9AA4B2.toInt()); textSize = 12.5f
        setPadding(0, dp(topPad), 0, dp(4))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
