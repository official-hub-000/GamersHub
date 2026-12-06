package com.gamehub.fg

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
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
 * Three tabs, and every row on them is either a control that changes a real file or process, or a
 * number that was measured. Nothing is decorative.
 *
 *  * **Frame gen** — GameHub's shim and its 10-byte control block.
 *  * **Boost** — the emulation-layer environment (DXVK, Box64, Wine, Mesa) and this device's thermal
 *    state, with the levers a normal app cannot pull named on the screen.
 *  * **Run** — hands the combined environment to a host that can carry it into a game.
 */
class MainActivity : ComponentActivity() {

    private lateinit var status: TextView
    private lateinit var content: LinearLayout
    private lateinit var tabButtons: List<Button>

    // frame gen
    private lateinit var gpuText: TextView
    private lateinit var chainText: TextView
    private lateinit var enabledSwitch: Switch
    private lateinit var flowScaleBar: SeekBar
    private lateinit var flowScaleLabel: TextView
    private lateinit var modelSwitch: Switch
    private lateinit var multLabel: TextView
    private lateinit var readback: TextView

    // boost
    private lateinit var boostProfileText: TextView
    private lateinit var boostEnvText: TextView
    private lateinit var boostLiveText: TextView
    private lateinit var boostLimitsText: TextView
    private lateinit var monitor: BoostMonitor
    private var profile: BoostEngine.Profile = BoostEngine.PERFORMANCE

    // run
    private lateinit var envText: TextView
    private lateinit var hostRow: LinearLayout

    private var multiplier = 2
    private var gpu: GpuSupport.Info? = null
    private var turnip: File? = null
    private var tab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(build())

        val r = ShimInstaller.install(this)
        status.text = if (r.ok) "Shim installed · ${r.controlPath}" else r.message
        writeControl()
        showTab(0)

        GpuSupport.probe { info ->
            runOnUiThread {
                gpu = info
                applyGpu()
                refreshChain()
            }
        }
    }

    // ---- shells -------------------------------------------------------------------------------

    private fun build(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF08090C.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), 0)
        }
        header.addView(TextView(this).apply {
            text = "GameHub frame generation"
            setTextColor(Color.WHITE); textSize = 22f
        })
        status = TextView(this).apply {
            setTextColor(0xFF9AA4B2.toInt()); textSize = 11.5f
            setPadding(0, dp(6), 0, dp(8))
        }
        header.addView(status)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), 0, dp(12), dp(6))
        }
        val labels = listOf("Frame gen", "Boost", "Run")
        tabButtons = labels.mapIndexed { i, label ->
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                setOnClickListener { showTab(i) }
            }.also { b -> bar.addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
        }
        header.addView(bar)

        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(content) }

        root.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return root
    }

    private fun showTab(i: Int) {
        tab = i
        tabButtons.forEachIndexed { idx, b ->
            b.alpha = if (idx == i) 1f else 0.45f
        }
        content.removeAllViews()
        when (i) {
            0 -> content.addView(frameGenView())
            1 -> content.addView(boostView())
            else -> content.addView(runView())
        }
    }

    // ---- tab 1: frame generation --------------------------------------------------------------

    private fun frameGenView(): View {
        val v = page()
        v.addView(body("GameHub's own shim (libGameScopeVK, from 6.0.1) driven through GameHub's " +
            "10-byte control block. Not a reimplementation."))

        v.addView(title("This device", 15f))
        gpuText = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 12.5f
            setPadding(0, dp(4), 0, dp(10))
        }
        v.addView(gpuText)
        applyGpu()

        v.addView(title("Driver chain", 15f))
        chainText = TextView(this).apply {
            setTextColor(0xFFC8E6C9.toInt()); textSize = 11.5f
            setTextIsSelectable(true)
            setPadding(0, dp(4), 0, dp(8))
        }
        v.addView(chainText)

        v.addView(title("Control block", 15f))
        enabledSwitch = Switch(this).apply {
            text = "Enable AI frame generation"
            isChecked = true
            setOnCheckedChangeListener { _, _ -> writeControl() }
        }
        v.addView(enabledSwitch)

        flowScaleLabel = TextView(this).apply {
            setTextColor(0xFF9AA4B2.toInt()); textSize = 12f
            text = "Motion estimation scale: 100%"
            setPadding(0, dp(10), 0, 0)
        }
        v.addView(flowScaleLabel)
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
        v.addView(flowScaleBar)

        modelSwitch = Switch(this).apply {
            text = "Clear model (sharper, more GPU)"
            setOnCheckedChangeListener { _, _ -> writeControl() }
        }
        v.addView(modelSwitch)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(body("Multiplier", topPad = 12))
        multLabel = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 13f
            text = "  ${multiplier}x"
            setPadding(0, dp(12), 0, 0)
        }
        row.addView(multLabel)
        v.addView(row)
        v.addView(Button(this).apply {
            text = "Cycle multiplier"
            isAllCaps = false
            setOnClickListener {
                multiplier = if (multiplier >= 4) 2 else multiplier + 1
                multLabel.text = "  ${multiplier}x"
                writeControl()
            }
        })

        readback = TextView(this).apply {
            setTextColor(0xFFFFD180.toInt()); textSize = 11.5f
            setTextIsSelectable(true)
            setPadding(0, dp(10), 0, dp(4))
        }
        v.addView(readback)
        writeControl()
        refreshChain()
        return v
    }

    // ---- tab 2: boost -------------------------------------------------------------------------

    private fun boostView(): View {
        val v = page()
        v.addView(body("A booster can only pull levers it is allowed to touch. This tab does the ones " +
            "that exist, measures the thermal state, and names the ones it cannot."))

        v.addView(title("Profile", 15f))
        boostProfileText = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f
            setPadding(0, dp(6), 0, dp(2))
        }
        v.addView(boostProfileText)
        BoostEngine.PROFILES.forEach { p ->
            v.addView(Button(this).apply {
                text = "${p.name} — ${p.summary}"
                isAllCaps = false
                textSize = 12f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setOnClickListener { applyProfile(p) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        boostLiveText = TextView(this).apply {
            setTextColor(0xFFC8E6C9.toInt()); textSize = 11.5f
            setTextIsSelectable(true)
            setPadding(0, dp(12), 0, dp(6))
        }
        v.addView(boostLiveText)

        v.addView(title("What gets written", 15f))
        boostEnvText = TextView(this).apply {
            setTextColor(0xFF9AA4B2.toInt()); textSize = 10.5f
            setTextIsSelectable(true)
            setPadding(0, dp(4), 0, dp(8))
        }
        v.addView(boostEnvText)

        v.addView(title("What a booster cannot do here", 15f))
        boostLimitsText = TextView(this).apply {
            setTextColor(0xFFFFB4AB.toInt()); textSize = 11.5f
            setPadding(0, dp(4), 0, dp(6))
        }
        v.addView(boostLimitsText)

        applyProfile(profile, initial = true)
        return v
    }

    /**
     * Write the profile, start the monitor, and refuse to recommend a heavier profile while the
     * device is already throttling — that is the one piece of judgement a booster should have.
     */
    private fun applyProfile(p: BoostEngine.Profile, initial: Boolean = false) {
        profile = p
        val files = BoostEngine.writeAll(this, p)
        BoostEngine.applyFpsLimit(this, p)

        boostProfileText.text = "Active: ${p.name}"
        boostEnvText.text = buildString {
            append("File: ${BoostPaths.env(this@MainActivity).absolutePath}\n")
            p.env.toSortedMap().forEach { (k, val2) -> append("  $k=$val2\n") }
            append("  DXVK_CONFIG_FILE=${BoostPaths.dxvkConf(this@MainActivity).absolutePath}\n")
            append("\n${BoostPaths.dxvkConf(this@MainActivity).name}:\n")
            p.dxvkConf.toSortedMap().forEach { (k, val2) -> append("  $k = $val2\n") }
            append("\nControl block fps limit (bytes 0-1): ")
            append(p.fpsLimit?.toString() ?: "cleared")
        }

        // Switching profile twice must not leave two frame callbacks and two thermal listeners
        // running: the old monitor is stopped before a new one starts.
        if (::monitor.isInitialized) monitor.stop()
        monitor = BoostMonitor(this).also { m ->
            m.start(p.aggressive) { updateLive() }
        }

        val levers = BoostEngine.deviceLevers()
        boostLimitsText.text = buildString {
            append("• CPU/GPU clocks: not settable. The governor nodes are SELinux-denied to ")
            append("third-party apps, which is why every real booster on Play needs root or a ")
            append("privileged OEM service. This device has ${levers.cores} cores")
            if (levers.bigCores.isNotEmpty()) {
                append(" (performance cores ${levers.bigCores.joinToString(",")})")
            }
            append(".\n")
            append("• Sustained performance mode: only an activity can request it, and only for its ")
            append("own window. A game must ask for it itself.\n")
            append("• Another app's process: its priority cannot be raised from here. Only the host ")
            append("that spawns the game can, which is why the Boost environment is handed over as ")
            append("variables rather than applied directly.\n")
            append("• GameHub's own Boot Boost / vendor modes: those are gated on specific package ")
            append("IDs by the OEM and cannot be claimed by this app.")
        }
        if (!initial) status.text = "${p.name} profile written to ${files.first().name}"
        updateLive()
    }

    private fun updateLive() {
        if (!::monitor.isInitialized || !::boostLiveText.isInitialized) return
        val fps = monitor.displayFps
        val thermal = monitor.thermalLabel()
        val heavy = monitor.thermalStatus >= 3 // SEVERE
        boostLiveText.text = buildString {
            append("Display pipeline: ")
            append(fps?.let { "%.1f fps".format(it) } ?: "measuring…")
            append("   (this app's own frame clock, not the game's — Android exposes no ")
            append("cross-process counter)\n")
            append("Thermal status: $thermal\n")
            append("CPU priority: ")
            append(if (profile.aggressive) "URGENT_DISPLAY + a declared frame deadline"
                   else "default")
            append("\n")
            if (heavy) {
                append("\nThe device is already throttling. A heavier profile will make the game ")
                append("slower here, not faster — Battery is the faster choice in this state.")
            }
        }
        boostLiveText.setTextColor(if (heavy) 0xFFFFB4AB.toInt() else 0xFFC8E6C9.toInt())
    }

    // ---- tab 3: run ---------------------------------------------------------------------------

    private fun runView(): View {
        val v = page()
        v.addView(body("A Vulkan ICD is chosen by the environment a process starts with, and boost " +
            "variables reach a game the same way. This app can set that for a process it starts, " +
            "and cannot for a game started from the home screen."))

        v.addView(title("Environment handed over", 15f))
        envText = TextView(this).apply {
            setTextColor(0xFFC8E6C9.toInt()); textSize = 10.5f
            setTextIsSelectable(true)
            setPadding(0, dp(4), 0, dp(8))
        }
        v.addView(envText)

        hostRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        v.addView(hostRow)

        v.addView(title("Limits", 15f))
        v.addView(body(
            "• Cannot inject into a game the home screen launches.\n" +
            "• Cannot run the shim on Mali: its motion estimation needs VK_NV_optical_flow, which " +
            "only Turnip implements, and Turnip is Adreno-only.\n" +
            "• Cannot supply libX11/libxcb, which the shim links against and Android does not have. " +
            "They exist only inside a Linux container.\n" +
            "• Cannot redistribute the shim: it is Tencent's file from GameHub 6.0.1.",
            topPad = 4))

        v.addView(Button(this).apply {
            text = "Show launch log"
            isAllCaps = false
            setOnClickListener {
                val log = Launcher.readLog(this@MainActivity)
                envText.text = if (log.isBlank()) "The log is empty — nothing launched yet." else log
            }
        })

        refreshRun()
        return v
    }

    private fun refreshRun() {
        if (!::envText.isInitialized) return
        turnip = Drivers.turnipPath()
        val hosts = Launcher.installedHosts(this)
        val lines = Launcher.environment(this, turnip) + "source ${BoostPaths.env(this).absolutePath}"
        envText.text = lines.joinToString("\n")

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
            setOnClickListener { refreshChain(); refreshRun() }
        })
    }

    /** Paint the GPU row from whatever the probe has, including "still coming" and "failed". */
    private fun applyGpu() {
        if (!::gpuText.isInitialized) return
        val i = gpu
        gpuText.text = when {
            i == null -> "Reading the GPU…"
            else -> buildString {
                append(i.family)
                if (i.renderer.isNotBlank()) append("\n").append(i.renderer)
                append("\n").append(i.shortVerdict)
                append("\n").append(i.provenance).append(" · ").append(VulkanProbe.describe(this@MainActivity))
            }
        }
        gpuText.setTextColor(
            when {
                i == null -> 0xFF9AA4B2.toInt()
                i.isAdreno -> 0xFFC8E6C9.toInt()
                else -> 0xFFFFB4AB.toInt()
            }
        )
    }

    private fun refreshChain() {
        if (!::chainText.isInitialized) return
        turnip = Drivers.turnipPath()
        val hosts = Launcher.installedHosts(this)
        val (verdict, canRun) = Drivers.verdict(this, gpu, turnip, hosts.map { it.pkg to it.label })
        chainText.text = verdict
        chainText.setTextColor(if (canRun) 0xFFC8E6C9.toInt() else 0xFFFFB4AB.toInt())
        refreshRun()
    }

    private fun writeControl() {
        if (!::enabledSwitch.isInitialized) return
        val path = Paths.control(this)
        val ok = ControlBlock.write(
            path,
            enabledSwitch.isChecked,
            (20 + flowScaleBar.progress) / 100f,
            if (modelSwitch.isChecked) 1 else 0,
            multiplier,
        )
        val c = ControlBlock.read(path)
        readback.text = when {
            !ok -> "Could not write the control block at $path"
            c == null -> "Wrote the control block but could not read it back."
            else -> "Read back from ${path.name}: enabled=${if (c.enabled) 1 else 0}, " +
                "scale=${"%.2f".format(c.flowScale)}, model=${c.model}, mult=${c.multiplier}x, " +
                "fpsLimit(bytes 0-1)=${c.fpsLimit}"
        }
    }

    override fun onDestroy() {
        if (::monitor.isInitialized) monitor.stop()
        super.onDestroy()
    }

    // ---- small helpers ------------------------------------------------------------------------

    private fun page() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(8), dp(18), dp(24))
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
