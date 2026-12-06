package com.gsfg.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button

/**
 * A tiny, always-reachable handle that opens the panel.
 *
 * This exists so the app can never trap the user again. The panel is dismissible, the overlay is
 * untouchable, and this button is a small `WRAP_CONTENT` window in a corner — if every other part of
 * the app misbehaves, one tap here still reaches Stop and exit.
 */
class PanelService : Service() {

    private var view: Button? = null
    private val handler = Handler(Looper.getMainLooper())
    private val panel by lazy { Panel(this) }

    /**
     * The performance HUD, a separate window from the panel.
     *
     * Separate on purpose: the HUD is `FLAG_NOT_TOUCHABLE` and takes no input at all, while the
     * panel must accept taps. One window cannot be both, and making the HUD touchable to reuse the
     * panel's window would put an invisible tap-eater over the game.
     */
    private val hud by lazy { Hud(this) }
    private var metrics: com.gsfg.core.Metrics? = null
    private var ticking = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Started as a foreground service so the handle survives the game going fullscreen. Without
        // startForeground here, startForegroundService() would be an ANR-then-crash on Android 8+.
        startForeground(NOTIF_ID, notification())
        com.gsfg.core.Settings.load(this)
        addButton()
        ticking = true
        handler.post(ticker)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!ticking) return
            // Boarded: this runs on the main looper, so an exception here is a crash in the UI
            // thread and takes the process with it. A HUD that cannot draw is not worth that.
            runCatching { if (panel.isShowing) panel.refresh() }
            runCatching { syncHud() }
            handler.postDelayed(this, 250)
        }
    }

    /**
     * Keep the HUD window in step with the setting.
     *
     * Polled rather than pushed through a listener because the setting can change from the config
     * screen, the panel, or a restored prefs file, and one place that reconciles is easier to reason
     * about than three that each remember to notify.
     */
    private fun syncHud() {
        val wanted = com.gsfg.core.Settings.hudEnabled
        if (wanted && !hud.isShowing) {
            val m = metrics ?: com.gsfg.core.Metrics(this).also { metrics = it; hud.attach(it) }
            hud.attach(m)
            runCatching { hud.show() }.onFailure {
                com.gsfg.core.UpscaleService.lastError =
                    "the HUD window could not be shown: ${it.message}"
            }
        } else if (!wanted && hud.isShowing) {
            hud.hide()
        }
        if (hud.isShowing && com.gsfg.core.UpscaleService.hudRestyle) {
            com.gsfg.core.UpscaleService.hudRestyle = false
            runCatching { hud.restyle() }
        }
    }

    private fun addButton() {
        val wm = getSystemService(WindowManager::class.java)
        val button = Button(this).apply {
            text = "GPU"
            textSize = 11f
            isAllCaps = false
            alpha = 0.55f
            setOnClickListener {
                if (panel.isShowing) panel.hide() else runCatching { panel.show() }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 8
            y = 220
        }
        view = button
        runCatching { wm.addView(button, params) }.onFailure {
            com.gsfg.core.UpscaleService.lastError =
                "the panel handle could not be shown: " + (it.message ?: it.javaClass.simpleName)
            view = null
        }
    }

    override fun onDestroy() {
        ticking = false
        handler.removeCallbacks(ticker)
        panel.hide()
        view?.let {
            runCatching { getSystemService(WindowManager::class.java).removeViewImmediate(it) }
        }
        view = null
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Panel handle", NotificationManager.IMPORTANCE_MIN)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setContentTitle("Panel handle is showing")
            .setContentText("Tap GPU on screen to open the panel.")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .build()
    }

    companion object {
        private const val NOTIF_ID = 62
        private const val CHANNEL = "gsfg-panel"

        fun start(context: Context) {
            val i = Intent(context, PanelService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
            else context.startService(i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PanelService::class.java))
        }
    }
}
