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

/**
 * One screen, and every row on it is either measured or explicitly unavailable.
 *
 * This app exists to drive GameHub's own frame-generation shim on a device where GameHub itself may
 * not be installed. It does four things and says plainly which of them it cannot do:
 *
 *  1. installs the shim and its ICD manifest into a place the Vulkan loader can reach
 *  2. writes GameHub's 10-byte control block
 *  3. reports the GPU family and whether the shim's optical-flow path can engage
 *  4. hands the environment to a host that can pass it to a game
 */
class MainActivity : ComponentActivity() {

    private lateinit var status: TextView
    private lateinit var gpuText: TextView
    private lateinit var envText: TextView
    private lateinit var enabledSwitch: Switch
    private lateinit var flowScaleBar: SeekBar
    private lateinit var flowScaleLabel: TextView
    private lateinit var modelSwitch: Switch
    private lateinit var multLabel: TextView
    private var multiplier = 2

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(build())
        val r = ShimInstaller.install(this)
        status.text = if (r.ok) "Shim installed to ${r.shimPath}" else r.message
        refreshGpu()
        refreshEnv()
        writeControl()
    }

    private fun build(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF08090C.toInt())
            setPadding(dp(18), dp(28), dp(18), dp(18))
        }

        root.addView(title("GameHub frame generation"))
        root.addView(body("Runs GameHub's own AI frame-generation shim (libGameScopeVK) on this " +
            "device, using GameHub's control-block format."))

        // ---- status
        status = TextView(this).apply {
            setTextColor(0xFF9AA4B2.toInt()); textSize = 12f
            setPadding(0, dp(12), 0, dp(8))
        }
        root.addView(status)

        // ---- GPU verdict
        root.addView(title("This device", 15f))
        gpuText = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 12.5f
            setPadding(0, dp(4), 0, dp(12))
        }
        root.addView(gpuText)

        // ---- controls
        root.addView(title("Frame generation", 15f))

        enabledSwitch = Switch(this).apply {
            text = "Enable AI frame generation"
            isChecked = true
            setOnCheckedChangeListener { _, _ -> writeControl() }
        }
        root.addView(enabledSwitch)

        flowScaleLabel = TextView(this).apply {
            setTextColor(0xFF9AA4B2.toInt()); textSize = 12f
            text = "Motion estimation scale: 100%"
        }
        root.addView(flowScaleLabel)
        flowScaleBar = SeekBar(this).apply {
            max = 80
            progress = 80
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val pct = 20 + p
                    flowScaleLabel.text = "Motion estimation scale: $pct%"
                    if (fromUser) writeControl()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(flowScaleBar)

        modelSwitch = Switch(this).apply {
            text = "Clear model (sharper, more GPU)"
            setOnCheckedChangeListener { _, _ -> writeControl() }
        }
        root.addView(modelSwitch)

        val multRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        multRow.addView(body("Multiplier", topPad = 10))
        multLabel = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 13f
            text = "  2x"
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

        // ---- environment
        root.addView(title("Run a game", 15f))
        root.addView(body("A Vulkan ICD is chosen by the environment a process starts with. This " +
            "app can set that for any host it launches, and cannot set it for a game started from " +
            "the home screen — Android gives no API for that without root.", topPad = 4))
        envText = TextView(this).apply {
            setTextColor(0xFFC8E6C9.toInt()); textSize = 11.5f
            setTextIsSelectable = true
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(envText)
        root.addView(Button(this).apply {
            text = "Re-check installed hosts"
            isAllCaps = false
            setOnClickListener { refreshEnv() }
        })

        // ---- honest limits
        root.addView(title("What this cannot do", 15f))
        root.addView(body("• It cannot put the shim inside a game that the home screen launches. " +
            "Same limit GameHub has; it is why GameHub runs games itself.\n" +
            "• It cannot run the shim on a Mali GPU. The shim's optical-flow path is served by " +
            "Mesa Turnip (freedreno), which is Adreno only.\n" +
            "• It cannot redistribute the shim. It is Tencent's file, shipped in GameHub 6.0.1's " +
            "firmware, and this app bundles it under the terms the source repo documented.",
            topPad = 4))

        return ScrollView(this).apply { addView(root) }
    }

    private fun writeControl() {
        val ok = ControlBlock.write(
            Paths.control(this),
            enabledSwitch.isChecked,
            (20 + flowScaleBar.progress) / 100f,
            if (modelSwitch.isChecked) 1 else 0,
            multiplier,
        )
        if (!ok) status.text = "Could not write the control block at ${Paths.control(this)}"
    }

    private fun refreshGpu() {
        gpuText.text = "Reading the GPU…"
        GpuSupport.probe(this) { info ->
            val c = ControlBlock.read(Paths.control(this))
            gpuText.text = buildString {
                append("GPU: ${info.renderer.ifBlank { "unreported" }}\n")
                append("Family: ${GpuSupport.family(info)} · ${VulkanProbe.describe()}\n")
                append("\n${info.verdict}")
                if (c != null) {
                    append("\n\nControl block now says: enabled=${c.enabled}, " +
                        "scale=${(c.flowScale * 100).toInt()}%, model=${c.model}, " +
                        "mult=${c.multiplier}x")
                }
            }
            gpuText.setTextColor(
                if (info.isMali) 0xFFFFB4AB.toInt() else 0xFFFFFFFF.toInt()
            )
        }
    }

    private fun refreshEnv() {
        val hosts = Launcher.installedHosts(this)
        envText.text = if (hosts.isEmpty()) {
            "No host found. Install Winlator, Termux or GameHub to pass the environment on."
        } else {
            Launcher.environment(this).joinToString("\n")
        }
        // Replace the button row's action target with one per host.
        val row = (envText.parent as LinearLayout)
        row.removeAllViews()
        envText.let { row.addView(it) }
        hosts.forEach { h ->
            row.addView(Button(this).apply {
                text = "Open ${h.label}"
                isAllCaps = false
                setOnClickListener {
                    val r = Launcher.launch(this@MainActivity, h)
                    status.text = r.message
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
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
