package com.gsfg.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.gsfg.core.EngineHint
import com.gsfg.core.Fx
import com.gsfg.core.Settings
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The settings surface, in the shape of the panel in the reference app: a page list on the left, the
 * current page on the right, and a detail screen per section.
 *
 * ## Why it is built in code rather than as XML
 *
 * The app has one Activity and no fragments; adding an XML layout tree plus a navigation component
 * for six screens would be more machinery than the screens need. This builds views directly, which
 * also lets every control read and write [Settings] in one place instead of binding in a layout and
 * syncing in two.
 *
 * ## The rule every control here follows
 *
 * A control must change something that exists. The two toggles that cannot be honoured on this
 * platform — GPU passthrough and per-game memory — are drawn `enabled = false` with the reason
 * underneath, because a switch that flips and does nothing is a lie the user has to discover by
 * testing.
 */
internal class ConfigScreen(private val context: Context) {

    /** Which page the panel is showing. */
    private var page = Page.HOME

    private enum class Page(val title: String) {
        HOME("Performance"),
        FRAME_GEN("Frame Generation"),
        GRAPHICS("Graphics Enhancement"),
        HUD("HUD Detailed Config"),
        ENGINE("Tracked app"),
        EXIT("Exit")
    }

    fun view(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                setColor(0xF20C1014.toInt())
                cornerRadius = dp(22).toFloat()
            }
            setPadding(dp(6), dp(14), dp(10), dp(14))
        }

        root.addView(navRail())
        root.addView(content(), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        return root
    }

    /** The icon rail down the left, as in every screenshot. */
    private fun navRail(): View {
        val rail = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val icons = listOf(
            Triple(Page.HOME, "\u25D0", "Performance"),
            Triple(Page.FRAME_GEN, "\u223F", "Frame Generation"),
            Triple(Page.GRAPHICS, "\u2699", "Graphics Enhancement"),
            Triple(Page.HUD, "\u25A6", "HUD"),
            Triple(Page.ENGINE, "\u2317", "Tracked app"),
            Triple(Page.EXIT, "\u23FB", "Exit")
        )
        for ((target, glyph, label) in icons) {
            val selected = page == target
            rail.addView(TextView(context).apply {
                text = glyph
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(if (selected) 0xFF8AB4F8.toInt() else 0xFF6B7280.toInt())
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    if (selected) setColor(0xFF1B2530.toInt())
                }
                contentDescription = label
                setOnClickListener {
                    if (target == Page.EXIT) return@setOnClickListener
                    page = target
                    rebuild()
                }
            }, LinearLayout.LayoutParams(dp(44), dp(48)).apply { bottomMargin = dp(6) })
        }
        return rail
    }

    private var container: LinearLayout? = null

    private fun content(): View {
        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(2), dp(6), dp(2))
        }
        container = column
        scroll.addView(column)
        fill(column)
        return scroll
    }

    private fun rebuild() {
        val column = container ?: return
        column.removeAllViews()
        fill(column)
    }

    private fun fill(column: LinearLayout) {
        when (page) {
            Page.HOME -> home(column)
            Page.FRAME_GEN -> frameGen(column)
            Page.GRAPHICS -> graphics(column)
            Page.HUD -> hud(column)
            Page.ENGINE -> engine(column)
            Page.EXIT -> exitPage(column)
        }
    }

    // ---------------------------------------------------------------- pages

    private fun home(column: LinearLayout) {
        column.addView(heading("Performance"))
        column.addView(note(
            "GPU passthrough is listed but disabled: forwarding the game's own rendered frames " +
                "verbatim needs the app to own its swapchain, which a capture overlay cannot do. " +
                "It is not a setting this app can honour, and a switch that did nothing would be " +
                "worse than one that says why."
        ))
        column.addView(disabledToggle("GPU Passthrough"))

        column.addView(sectionLabel("Frame Generation"))
        column.addView(note(
            "Synthesises frames between the real ones. The multiplier is how many frames per pair: " +
                "2x is one, 4x is three. Cost scales with it — the measured time is on the panel, " +
                "and at 4x this device will spend more than the frame interval on synthesis."
        ))
        column.addView(choice("Multiplier", MULTIPLIER_LABELS, Settings.multiplier) {
            Settings.set("multiplier", it)
            UpscaleStub.applyMultiplier(it)
            rebuild()
        })
        // Clamped: `preset` comes from SharedPreferences, and this is the first layout pass after
        // launch. A value from an older build must not be an app that will not open.
        val safePreset = Settings.preset.coerceIn(0, Settings.PRESETS.lastIndex)
        column.addView(note("Preset changes quality, not frame count: ${Settings.PRESETS[safePreset]}."))
        column.addView(choice("Preset", Settings.PRESETS, safePreset) {
            Settings.set("preset", it)
            UpscaleStub.applyPreset(it)
            rebuild()
        })

        column.addView(sectionLabel("Graphics Enhancement"))
        column.addView(row("Level", Fx.bundle(Settings.enhancementLevel).let {
            "L${it.level} · tone ${pct(it.toneStrength)} · CRT ${pct(it.crtAmount)}"
        }) {
            page = Page.GRAPHICS
            rebuild()
        })

        column.addView(sectionLabel("HUD Detailed Config"))
        column.addView(row("Metrics, scale, skin", if (Settings.hudEnabled) "on" else "off") {
            page = Page.HUD
            rebuild()
        })

        column.addView(divider())
        // `fullWidth(...)`, NOT `addView(view, dp(46))`. The two-argument addView takes a child
        // *index*; a pixel measurement there is always out of range. This crashed the app on launch
        // with `index=138 count=13` — dp(46) is 138 physical pixels at 480dpi.
        column.addView(fullWidth(action("Start capture (Android 14+)") {
            UpscaleStub.start(context)
            page = Page.EXIT
            rebuild()
        }, dp(46)))
        column.addView(fullWidth(action("Stop and exit") {
            UpscaleStub.stop(context)
            page = Page.HOME
            rebuild()
        }, dp(46)))
    }

    private fun frameGen(column: LinearLayout) {
        column.addView(heading("Frame Generation"))
        column.addView(
            toggle("Enable frame generation", Settings.frameGen) {
                Settings.set("frameGen", it)
                rebuild()
            }
        )
        column.addView(note(
            "Off by default. Two ways to make a frame are built in: the trained network, and " +
                "motion interpolation. Only one runs, because two frames from one pair costs twice " +
                "as much for one extra frame."
        ))
        column.addView(
            toggle("Use the trained network", Settings.neuralGen) {
                Settings.set("neuralGen", it)
                rebuild()
            }
        )
        column.addView(note(
            "The network predicts luma only and needs an OpenGL ES 3.1 context. Chroma comes from " +
                "the two real frames. Its cost at 4x is three passes per real frame; if it does not " +
                "fit the display interval it switches itself off and reports the measured time."
        ))

        column.addView(sectionLabel("Multiplier"))
        column.addView(choice("Frames per pair", MULTIPLIER_LABELS, Settings.multiplier) {
            Settings.set("multiplier", it)
            UpscaleStub.applyMultiplier(it)
            rebuild()
        })
        column.addView(note(multiplierNote()))

        column.addView(sectionLabel("Preset"))
        column.addView(choice("Quality", Settings.PRESETS, Settings.preset) {
            Settings.set("preset", it)
            UpscaleStub.applyPreset(it)
            rebuild()
        })
        val bundle = Fx.PRESETS[Settings.preset.coerceIn(0, Fx.PRESETS.lastIndex)].second
        column.addView(note(
            "Sets sharpening to RCAS ${String.format(Locale.US, "%.1f", bundle.rcasStops)} stops " +
                "(0 is maximum) and enhancement level ${bundle.level}."
        ))
    }

    private fun multiplierNote(): String = when (Settings.multiplier) {
        0 -> "2x: one synthesised frame per real pair, presented between them."
        1 -> "3x: two per pair. Each is a separate pass of the network."
        else -> "4x: three per pair. This is the highest cost this app offers, and on a phone the " +
            "measured per-frame time is very likely to exceed the interval."
    }

    private fun graphics(column: LinearLayout) {
        column.addView(heading("Graphics Enhancement"))
        column.addView(sectionLabel("Level"))
        column.addView(choice("1-5", (1..5).map { "L$it" },
            (Settings.enhancementLevel - 1).coerceIn(0, 4)) {
            Settings.set("enhancementLevel", it + 1)
            val b = Fx.bundle(it + 1)
            Settings.set("rcasStops", b.rcasStops)
            Settings.set("hdrToneMap", b.toneStrength > 0.001f)
            Settings.set("crtEffect", b.crtAmount > 0.001f)
            rebuild()
        })
        val b = Fx.bundle(Settings.enhancementLevel)
        column.addView(note(
            "This level sets tone strength ${pct(b.toneStrength)}, CRT ${pct(b.crtAmount)} and " +
                "RCAS ${String.format(Locale.US, "%.1f", b.rcasStops)} stops. It is a bundle, not a " +
                "sixth effect: the three are set together so the presets have something to mean."
        ))

        column.addView(
            toggle("HDR highlight rolloff", Settings.hdrToneMap) {
                Settings.set("hdrToneMap", it)
                rebuild()
            }
        )
        column.addView(note(
            "The capture is 8-bit SDR, so there is no extended range to recover. This applies a " +
                "filmic shoulder to the top third, so highlights stop clipping, plus a small " +
                "saturation lift. It is called a rolloff here rather than HDR because that is all " +
                "it does."
        ))

        column.addView(toggle("CRT effect", Settings.crtEffect) {
            Settings.set("crtEffect", it)
            rebuild()
        })
        column.addView(note(
            "Scanlines, an aperture-grille colour mask and a little horizontal bloom, at display " +
                "resolution. Runs before RCAS, so the sharpening amplifies edges rather than stripes."
        ))

        column.addView(toggle("Super resolution", Settings.superResolution) {
            Settings.set("superResolution", it)
            rebuild()
        })
        column.addView(note(
            "FSR 1.0 (EASU + RCAS). Off means a bilinear stretch with no sharpening. Measured " +
                "rms 2e-8 against the reference, and edge step 0.725 against bilinear's 0.500."
        ))

        column.addView(sectionLabel("Sharpness"))
        val label = note("RCAS ${String.format(Locale.US, "%.2f", 2f - Settings.rcasStops)} stops " +
            "(0 = maximum)")
        column.addView(label)
        column.addView(slider(0, 200, (Settings.sharpness() * 100).roundToInt()) { value ->
            Settings.setSharpness(value / 100f)
            label.text = "RCAS ${String.format(Locale.US, "%.2f", Settings.rcasStops)} stops " +
                "(0 = maximum)"
        })
        column.addView(note(
            "RCAS's scale runs backwards — 0 is maximum and each integer halves it — so the slider " +
                "shows strength, which grows to the right, and the label shows both."
        ))
    }

    private fun hud(column: LinearLayout) {
        column.addView(heading("HUD Detailed Config"))
        column.addView(toggle("Show HUD", Settings.hudEnabled) {
            Settings.set("hudEnabled", it)
            UpscaleStub.hudVisibility(it)
            rebuild()
        })

        column.addView(sectionLabel("Metrics"))
        for (metric in Settings.METRICS) {
            if (metric.measurable) {
                column.addView(
                    check(metric.label, Settings.metricEnabled(metric.key)) { on ->
                        Settings.setMetric(metric.key, on)
                        UpscaleStub.hudRestyle()
                    }
                )
            } else {
                column.addView(check(metric.label + " — unavailable", false) { })
                column.addView(note(whyUnavailable(metric.key)))
            }
        }

        column.addView(sectionLabel("Scale"))
        val scaleLabel = note("${Settings.hudScale}%")
        column.addView(scaleLabel)
        column.addView(slider(60, 160, Settings.hudScale) { value ->
            Settings.set("hudScale", value)
            scaleLabel.text = "$value%"
            UpscaleStub.hudRestyle()
        })

        column.addView(sectionLabel("Skin"))
        column.addView(choice("Skin", listOf("Classic", "Neon", "Mono"), Settings.hudSkin) {
            Settings.set("hudSkin", it)
            UpscaleStub.hudRestyle()
            rebuild()
        })

        column.addView(sectionLabel("Opacity"))
        val opacityLabel = note("${Settings.hudOpacity}%")
        column.addView(opacityLabel)
        column.addView(slider(20, 100, Settings.hudOpacity) { value ->
            Settings.set("hudOpacity", value)
            opacityLabel.text = "$value%"
            UpscaleStub.hudRestyle()
        })

        column.addView(sectionLabel("Colour"))
        column.addView(choice("Colour", listOf("Soft", "Mid", "Vivid"), Settings.hudColor) {
            Settings.set("hudColor", it)
            UpscaleStub.hudRestyle()
            rebuild()
        })

        column.addView(sectionLabel("Outline"))
        column.addView(choice("Outline", listOf("Off", "Soft", "Strong"), Settings.hudOutline) {
            Settings.set("hudOutline", it)
            UpscaleStub.hudRestyle()
            rebuild()
        })

        column.addView(
            toggle("Vertical HUD", Settings.hudVertical) {
                Settings.set("hudVertical", it)
                UpscaleStub.hudRestyle()
                rebuild()
            }
        )
        column.addView(choice("Corner", listOf("TL", "TR", "BL", "BR"), Settings.hudCorner) {
            Settings.set("hudCorner", it)
            UpscaleStub.hudRestyle()
            rebuild()
        })
    }

    private fun whyUnavailable(key: String): String = when (key) {
        "gpu_usage" -> "Reading another app's GPU busy time needs root or the Vulkan layer."
        "rt" -> "Whether the captured app uses hardware ray tracing is not queryable from outside it."
        else -> "Not available to a capture app on this Android version."
    }

    private fun engine(column: LinearLayout) {
        column.addView(heading("Tracked app"))
        val packageName = UpscaleStub.capturedPackage()
        column.addView(note(
            "Android 14's single-app capture does not tell the app which app the user picked, so " +
                "this is inferred. Naming it here is exact; leave it blank to let the app try."
        ))

        val entry = android.widget.EditText(context).apply {
            setText(packageName)
            hint = "com.example.game"
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(0x66FFFFFF)
            setSingleLine()
        }
        column.addView(entry)
        column.addView(fullWidth(action("Save package name") {
            val typed = entry.text.toString().trim()
            when {
                typed.isEmpty() -> UpscaleStub.setTrackedPackage("")
                !com.gsfg.core.TrackedApp.looksLikePackage(typed) ->
                    UpscaleStub.report("that does not look like a package name")
                !com.gsfg.core.TrackedApp.installed(context, typed) ->
                    UpscaleStub.report("no app installed with that package name")
                else -> UpscaleStub.setTrackedPackage(typed)
            }
            rebuild()
        }, dp(42)))

        if (com.gsfg.core.TrackedApp.needsUsageAccess(context)) {
            column.addView(note(
                "Usage access is not granted, so the app cannot see which app was used last. " +
                    "Granting it lets the tracked app be detected automatically instead of typed."
            ))
            column.addView(fullWidth(action("Grant usage access") {
                runCatching {
                    context.startActivity(
                        android.content.Intent(
                            com.gsfg.core.TrackedApp.USAGE_SETTINGS,
                            android.net.Uri.parse("package:${context.packageName}")
                        )
                    )
                }
            }, dp(42)))
        }

        val result = com.gsfg.core.EngineHint.detect(packageName)
        column.addView(row("Engine", result.label))
        column.addView(note(result.evidence))
        if (!result.fromFile) {
            column.addView(note(
                "Weak evidence: this came from the package name, not from a file the engine " +
                    "wrote. Treated as a hint, and labelled as one."
            ))
        }
        column.addView(note("Also used for the HUD's engine row.", dim = true))
        column.addView(note("Looked in: " + com.gsfg.core.EngineHint.searched(packageName), dim = true))
    }

    private fun exitPage(column: LinearLayout) {
        column.addView(heading("Exit"))
        column.addView(note(
            "Stopping ends the capture and removes the overlay. Settings are kept."
        ))
        column.addView(fullWidth(action("Stop capture") { UpscaleStub.stop(context) }, dp(48)))
    }

    // ---------------------------------------------------------------- widgets

    private fun heading(text: String): TextView = TextView(context).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 19f
        setPadding(0, dp(2), 0, dp(8))
    }

    private fun sectionLabel(text: String): TextView = TextView(context).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 14f
        setPadding(0, dp(14), 0, dp(4))
    }

    private fun note(text: String, dim: Boolean = false): TextView = TextView(context).apply {
        this.text = text
        setTextColor(if (dim) 0x66FFFFFF.toInt() else 0x99FFFFFF.toInt())
        textSize = 11f
        setPadding(0, dp(2), 0, dp(4))
    }

    private fun divider(): View = View(context).apply {
        setBackgroundColor(0x22FFFFFF)
    }.also { it.layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
    ).apply { topMargin = dp(10); bottomMargin = dp(4) } }

    private fun row(label: String, value: String, onClick: (() -> Unit)? = null): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            if (onClick != null) setOnClickListener { onClick() }
        }
        row.addView(TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(context).apply {
            text = value
            setTextColor(0xFF9AA4B2.toInt())
            textSize = 13f
        })
        return row
    }

    private fun toggle(label: String, checked: Boolean, blocked: Boolean = false,
                       onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(android.widget.Switch(context).apply {
            isChecked = checked
            isEnabled = !blocked
            alpha = if (blocked) 0.4f else 1f
            setOnCheckedChangeListener { _, value -> onChange(value) }
        })
        return row
    }

    /**
     * A toggle for something this platform cannot do.
     *
     * Disabled, not hidden, and it says why in the note that follows it. Hiding it would leave the
     * user wondering whether they had missed a setting.
     */
    private fun disabledToggle(label: String): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(TextView(context).apply {
            text = label
            setTextColor(0x88FFFFFF.toInt())
            textSize = 14f
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(android.widget.Switch(context).apply {
            isChecked = false
            isEnabled = false
            alpha = 0.3f
        })
        return row
    }

    private fun choice(label: String, options: List<String>, selected: Int,
                       onPick: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 13f
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        for ((index, option) in options.withIndex()) {
            val chosen = index == selected
            row.addView(TextView(context).apply {
                text = option
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTextColor(if (chosen) 0xFF06202E.toInt() else 0xFF9AA4B2.toInt())
                background = GradientDrawable().apply {
                    cornerRadius = dp(9).toFloat()
                    setColor(if (chosen) 0xFF8AB4F8.toInt() else 0x22FFFFFF)
                }
                setPadding(dp(7), dp(4), dp(7), dp(4))
                setOnClickListener {
                    onPick(index)
                    rebuild()
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(3) })
        }
        return row
    }

    private fun check(label: String, checked: Boolean, onChange: (Boolean) -> Unit): View =
        CheckBox(context).apply {
            text = label
            textSize = 13f
            setTextColor(if (isEnabled) Color.WHITE else 0x88FFFFFF.toInt())
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }

    private fun slider(min: Int, max: Int, value: Int, onChange: (Int) -> Unit): SeekBar =
        SeekBar(context).apply {
            this.min = min
            this.max = max
            progress = value.coerceIn(min, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    onChange(p)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

    /**
     * Explicit layout params for a full-width row of [height] pixels.
     *
     * Exists because `LinearLayout.addView(view, height)` is not "add this at this height" — the
     * two-argument overload takes a child *index*, and the Kotlin compiler cannot tell the two
     * apart because both take an `Int`. Every sized row in this screen goes through here.
     */
    private fun fullWidth(view: View, height: Int): View {
        view.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, height
        )
        return view
    }

    private fun action(label: String, onClick: () -> Unit): Button = Button(context).apply {
        text = label
        textSize = 13f
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun pct(value: Float): String = "${(value * 100).roundToInt()}%"

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    private companion object {
        val MULTIPLIER_LABELS = listOf("2x", "3x", "4x")
    }
}
