package com.gamehub.fix

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/**
 * One screen that undoes everything the old GamersHub app and its shell scripts left behind.
 *
 * The design rule is the same one this project has used throughout: a row is either something that
 * really executed, or it is the literal command for something this app is not permitted to do. There
 * are no switches here that pretend.
 */
class FixActivity : ComponentActivity() {

    private lateinit var report: Restore.Report
    private lateinit var body: LinearLayout
    private lateinit var status: TextView

    /** Uninstall results come back here; without it the user cannot tell if it worked. */
    private val uninstaller = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        status.text = when (result.resultCode) {
            RESULT_OK -> "Uninstalled. Re-scanning…"
            else -> "The uninstall was cancelled or refused. Use the Settings button below — " +
                "it is the screen that always works."
        }
        rescan()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        report = Restore.scan(this)
        setContentView(build())
    }

    private fun build(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF08090C.toInt())
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(26), dp(18), dp(8))
        }
        header.addView(TextView(this).apply {
            text = "Restore this phone"
            setTextColor(Color.WHITE); textSize = 24f
        })
        header.addView(TextView(this).apply {
            text = "Undoes the old GamersHub overlay and every system setting its scripts changed."
            setTextColor(0xFF9AA4B2.toInt()); textSize = 12f
            setPadding(0, dp(6), 0, 0)
        })
        status = TextView(this).apply {
            setTextColor(0xFFFFD180.toInt()); textSize = 12f
            setPadding(0, dp(10), 0, 0)
        }
        header.addView(status)

        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(body) }
        root.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return root
    }

    private fun rescan() {
        report = Restore.scan(this)
        body.removeAllViews()
        render()
    }

    private fun render() {
        // ---- what is actually wrong, in plain language
        body.addView(title("What this found"))
        report.findings.forEach { f ->
            body.addView(TextView(this).apply {
                text = "• ${f.title}\n   ${f.detail}"
                textSize = 12.5f
                setTextColor(
                    when (f.severity) {
                        Restore.Severity.CRITICAL -> 0xFFFFB4AB.toInt()
                        Restore.Severity.WARNING -> 0xFFFFD180.toInt()
                        else -> 0xFFC8E6C9.toInt()
                    }
                )
                setPadding(0, dp(6), 0, dp(6))
            })
        }

        // ---- step 1: the fixes an app is allowed to trigger
        body.addView(title("Step 1 — do these in order"))
        body.addView(paragraph("Each button opens the system screen that performs the change. This app " +
            "cannot uninstall another package or revoke a permission by itself; the system will " +
            "refuse a normal app."))

        val fixes = Restore.userRunnableFixes(this, report)
        if (fixes.isEmpty()) {
            body.addView(paragraph("Nothing legacy was found to remove."))
        }
        fixes.forEach { (label, _, intent) ->
            body.addView(Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 12f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setOnClickListener {
                    try {
                        uninstaller.launch(intent)
                    } catch (e: Exception) {
                        status.text = "This device has no screen for that: ${e.message}"
                    }
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        // ---- step 2: the shell commands, copied and written to a file
        body.addView(title("Step 2 — the rest needs a shell"))
        body.addView(paragraph("Revoking a permission for another app, deleting a system setting, and " +
            "un-pinning the power mode are all privileged. Run the script once over USB, then reboot."))

        val script = Restore.shellFixScript(report)
        body.addView(Button(this).apply {
            text = "Copy fix commands"
            isAllCaps = false
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("fix", script))
                status.text = "Copied. Paste into a terminal or adb shell."
            }
        })
        body.addView(Button(this).apply {
            text = "Save script to a file"
            isAllCaps = false
            setOnClickListener {
                val f = Restore.writeScript(this@FixActivity, script)
                status.text = "Wrote ${f.absolutePath}"
            }
        })

        body.addView(TextView(this).apply {
            text = script
            textSize = 10.5f
            setTextIsSelectable(true)
            setTextColor(0xFF9AA4B2.toInt())
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(0xFF12141A.toInt())
        })

        // ---- step 3: reboot is part of the fix, not optional
        body.addView(title("Step 3 — reboot"))
        body.addView(TextView(this).apply {
            text = "SurfaceFlinger and the display HAL read the refresh-rate and power settings at " +
                "boot. Until the phone restarts, the glitching can persist even after the settings " +
                "are gone. Restart it manually — an app cannot reboot a non-rooted device."
            textSize = 12.5f
            setTextColor(0xFFFFD180.toInt())
            setPadding(0, dp(6), 0, dp(10))
        })

        // ---- step 4: if it is still broken, this is what to send
        body.addView(title("If it is still glitching"))
        body.addView(paragraph("Open the old app's entry in Settings → Apps and tap Clear storage, then " +
            "Force stop. If the app is gone entirely, run these on a PC and send the output:"))
        body.addView(TextView(this).apply {
            text = "adb shell settings get system min_refresh_rate\n" +
                "adb shell settings get system peak_refresh_rate\n" +
                "adb shell cmd power get-fixed-performance-mode-enabled\n" +
                "adb shell pm list packages -3\n" +
                "adb shell dumpsys activity services | grep -i gsfg"
            textSize = 11f
            setTextIsSelectable(true)
            setTextColor(0xFFC8E6C9.toInt())
            setPadding(0, dp(6), 0, dp(16))
        })

        body.addView(Button(this).apply {
            text = "Re-scan this device"
            isAllCaps = false
            setOnClickListener { rescan() }
        })

        body.addView(TextView(this).apply {
            text = "\nRead this before uninstalling anything: if a package above is not the old " +
                "GamersHub, do not remove it. This app lists only names that match the old app, but " +
                "it cannot prove which one you installed — the tool that shipped it was never " +
                "committed, so the package name is inferred. Check Settings → Apps and compare the " +
                "name and icon before you confirm.\n"
            textSize = 11.5f
            setTextColor(0xFFFFD180.toInt())
            setPadding(0, dp(8), 0, dp(24))
        })
    }

    private fun title(t: String) = TextView(this).apply {
        text = t
        setTextColor(Color.WHITE)
        textSize = 16f
        setPadding(0, dp(20), 0, dp(4))
    }

    private fun paragraph(t: String) = TextView(this).apply {
        text = t
        setTextColor(0xFF9AA4B2.toInt())
        textSize = 12f
        setPadding(0, dp(2), 0, dp(6))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
