package com.gsfg

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.util.DisplayMetrics
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.gsfg.core.UpscaleService
import com.gsfg.core.Settings
import com.gsfg.overlay.ConfigScreen
import com.gsfg.overlay.PanelService

/**
 * The only screen. Starts the boost, explains what each part does, and gets out of the way.
 *
 * What is actually required, and why:
 *
 *  1. `SYSTEM_ALERT_WINDOW` — the presented image and the controls are overlay windows. Without it
 *     there is nowhere to draw and nothing to press.
 *  2. `MediaProjection` consent, requested with **single-app** config on Android 14+ so the capture
 *     contains the game and not this overlay. Capturing the whole display would mirror the mirror.
 *
 * `POST_NOTIFICATIONS` is requested but is *not* required: a denied notification permission leaves
 * the foreground service running, and only moves its notification to the Task Manager.
 *
 * There is no third option. A screen-capture app renders from captured frames; it has no other
 * source. That is the cost of this design, and it is stated in the README rather than hidden.
 */
class MainActivity : ComponentActivity() {

    private lateinit var status: TextView
    private lateinit var startButton: Button

    private val projectionConsent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode != RESULT_OK || data == null) {
                status.text = "Capture was declined. Nothing is running."
                return@registerForActivityResult
            }
            val metrics = displayMetrics()
            // Capture at a reduced internal size and present at native, which is what makes the
            // upscaler do any work. The game itself is rendered by the app being captured, so this
            // scaling applies to the composed image, not to the game's own render target.
            val srcW = (metrics.widthPixels * 0.75f).toInt() and 0x7FFFFFFE
            val srcH = (metrics.heightPixels * 0.75f).toInt() and 0x7FFFFFFE
            UpscaleService.upscaling = true
            // Every one of these can throw: a foreground service started while the app is not
            // visible on a locked screen, an overlay permission revoked since it was granted, a
            // service refused by the system. None of them should be a crash on the Start button.
            runCatching {
                UpscaleService.start(
                    this, result.resultCode, data,
                    srcW, srcH, metrics.widthPixels, metrics.heightPixels
                )
            }.onFailure {
                status.text = "The capture service would not start: " +
                    (it.message ?: it.javaClass.simpleName)
                return@registerForActivityResult
            }
            runCatching { PanelService.start(this) }.onFailure {
                status.text = "Capture started, but the panel handle failed: " + it.message
            }
            startButton.isEnabled = true
            startButton.text = "Restart"
            status.text = "Starting… the panel button appears on the right edge."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Settings.load(this)
        installCrashRecorder()

        // The configuration surface leads, because it is the part a user actually drives: the
        // start button lives inside it, and it reads and writes every persisted setting.
        setContentView(configView())
        refreshState()
        // After the views exist: this writes into `status`. If the last session died of an uncaught
        // exception, say so here — the system dialog shows only ActivityThread frames and names
        // nothing in this app, which is exactly how the projection-callback crash presented.
        reportPreviousCrash()
    }

    /**
     * The settings surface, hosted in the Activity rather than a floating window.
     *
     * It has to be an Activity: the projection consent dialog can only be raised from one, and the
     * overlay permission prompt likewise. Putting the controls in the overlay would leave the one
     * action that matters — starting capture — unreachable.
     */
    private fun configView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF08090C.toInt())
            setPadding(dp(6), dp(18), dp(6), dp(6))
            fitsSystemWindows = true
        }
        status = TextView(this).apply {
            text = "Ready."
            setTextColor(0xFF9AA4B2.toInt())
            textSize = 12f
            setPadding(dp(10), 0, dp(10), dp(6))
        }
        startButton = Button(this).apply {
            text = "Start capture"
            isAllCaps = false
            setOnClickListener { begin() }
        }
        root.addView(ConfigScreen(this).view(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        if (!AndroidSettings.canDrawOverlays(this)) {
            root.addView(Button(this).apply {
                text = "Allow display over other apps"
                isAllCaps = false
                setOnClickListener {
                    runCatching {
                        startActivity(Intent(
                            AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        ))
                    }
                }
            })
        }
        root.addView(status)
        root.addView(startButton)
        return root
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(40), dp(24), dp(24))
            setBackgroundColor(0xFF0B0D12.toInt())
        }

        root.addView(TextView(this).apply {
            text = "Graphics boost"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 26f
        })
        root.addView(TextView(this).apply {
            text = "Upscales the captured image with AMD FidelityFX Super Resolution 1.0 " +
                "(EASU + RCAS), and can blend extra frames between real ones."
            setTextColor(0xFFB9C0CC.toInt())
            textSize = 13f
            setPadding(0, dp(10), 0, dp(18))
        })

        status = TextView(this).apply {
            setTextColor(0xFFFFD54F.toInt())
            textSize = 13f
            setPadding(0, 0, 0, dp(16))
        }
        root.addView(status)

        startButton = Button(this).apply {
            text = "Start"
            isAllCaps = false
            setOnClickListener { begin() }
        }
        root.addView(startButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
        ))

        root.addView(Button(this).apply {
            text = "Stop everything"
            isAllCaps = false
            setOnClickListener {
                UpscaleService.stop(this@MainActivity)
                PanelService.stop(this@MainActivity)
                status.text = "Stopped."
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply {
            topMargin = dp(8)
        })

        // ---- the honest part ----
        root.addView(TextView(this).apply {
            text = "What this is not"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            setPadding(0, dp(24), 0, dp(6))
        })
        root.addView(TextView(this).apply {
            text = "GameSir's GSFG is a trained neural network compiled into Vulkan compute " +
                "shaders, with its weights baked into those shaders. Those weights are GameSir's " +
                "and are not included here, and this app does not use that name."
            setTextColor(0xFF9AA4B2.toInt())
            textSize = 12.5f
        })

        // ---- the part that is the same kind of thing ----
        root.addView(TextView(this).apply {
            text = "What this does have"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            setPadding(0, dp(18), 0, dp(6))
        })
        root.addView(TextView(this).apply {
            text = "This app ships its own trained network, built and trained from scratch in " +
                "public with its own weights: a 5-layer convolutional net, 16,948 parameters, " +
                "baked into GLSL compute shaders as float16 literals. No weights file, no runtime " +
                "quantisation — the shader is the model. It reaches 28.43 dB held-out PSNR on the " +
                "synthetic motion it was trained on, against 24.17 dB for a plain average of the " +
                "two frames. Synthetic data is not gameplay: it will score lower on real footage, " +
                "and the panel says so rather than quoting the good number."
            setTextColor(0xFF9AA4B2.toInt())
            textSize = 12.5f
        })

        root.addView(TextView(this).apply {
            text = "Upscaling does not make the game render more detail. It reconstructs edges in " +
                "the captured image. A game rendered at low resolution and captured low will come " +
                "out looking like a low-resolution game, more sharply drawn. Real supersampling " +
                "during rendering would need to run inside the game."
            setTextColor(0xFF9AA4B2.toInt())
            textSize = 12.5f
            setPadding(0, dp(10), 0, 0)
        })

        return ScrollView(this).apply { addView(root) }
    }

    /**
     * Show the previous session's uncaught exception, if it had one.
     *
     * A crash in this app surfaces as the system "Send feedback" sheet, whose visible frames are all
     * `ActivityThread`/`TransactionExecutor` — nothing that names our code. The stack trace is
     * captured here so the app itself can report the fault in its own words, with the frames that
     * matter first.
     */
    private fun reportPreviousCrash() {
        val prefs = getSharedPreferences("gsfg-crash", MODE_PRIVATE)
        val previous = prefs.getString("last", null)
        if (previous.isNullOrBlank()) return
        prefs.edit().remove("last").apply()
        status.text = "Last session crashed:\n" + previous.take(600)
        status.setTextColor(0xFFFFB4AB.toInt())
        status.setTextIsSelectable(true)
    }

    /** Capture any uncaught exception so the next launch can name it. */
    private fun installCrashRecorder() {
        val prefs = getSharedPreferences("gsfg-crash", MODE_PRIVATE)
        val existing = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val trace = android.util.Log.getStackTraceString(error)
            // Only the first few frames, and only ours, or the message is unreadable.
            val ours = trace.lineSequence()
                .filter { it.contains("com.gsfg") || it.contains("Caused by") }
                .take(6)
                .joinToString("\n")
            runCatching {
                prefs.edit()
                    .putString(
                        "last",
                        (error.javaClass.simpleName + ": " + error.message + "\n" + ours).take(900)
                    )
                    .apply()
            }
            existing?.uncaughtException(thread, error)
        }
    }

    private fun refreshState() {
        val missing = mutableListOf<String>()
        // Notifications are deliberately absent: a denied notification permission does not stop
        // the foreground service, so listing it as "needed" asked for a permission that gates
        // nothing.
        if (!AndroidSettings.canDrawOverlays(this)) missing += "display over other apps"
        if (!UpscaleService.supported()) missing += "Android 14+ for single-app capture"
        status.text = when {
            missing.isNotEmpty() -> "Needed first: " + missing.joinToString(", ")
            UpscaleService.isRunning -> "Running. " + UpscaleService.lastError
            else -> "Ready."
        }
    }

    /**
     * Ask for capture consent.
     *
     * Public because the config screen's Start button routes here through `UpscaleStub`: the
     * consent dialog needs an Activity, and the service can never raise it.
     */
    fun requestCapture() = begin()

    private fun begin() {
        if (!UpscaleService.supported()) {
            status.text = UpscaleService.whyNot()
            return
        }
        // Notifications are *not* a blocker. If POST_NOTIFICATIONS is denied the foreground
        // service still runs; only its status notification moves from the shade to the Task
        // Manager. Asking once and carrying on removes a permission prompt that was gating a
        // feature it has nothing to do with.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11) }
        }
        if (!AndroidSettings.canDrawOverlays(this)) {
            status.text = "Allow \u201cdisplay over other apps\u201d, then come back and tap Start."
            runCatching {
                startActivity(
                    Intent(
                        AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            // Single-app capture: the user picks the game, and only the game is captured. Whole-
            // display capture would include this overlay and mirror itself.
            val config = MediaProjectionConfig.createConfigForUserChoice()
            manager.createScreenCaptureIntent(config)
        } else {
            manager.createScreenCaptureIntent()
        }
        status.text = "Pick the game to capture."
        projectionConsent.launch(intent)
    }

    private fun displayMetrics(): DisplayMetrics =
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = DisplayMetrics()
            windowManager.currentWindowMetrics.bounds.let {
                metrics.widthPixels = it.width()
                metrics.heightPixels = it.height()
            }
            metrics.densityDpi = resources.displayMetrics.densityDpi
            metrics
        } else {
            @Suppress("DEPRECATION")
            resources.displayMetrics
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
