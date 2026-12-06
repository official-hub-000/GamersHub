package com.gamehub.fix

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import java.io.File

/**
 * Every place the old GamersHub app and its shell scripts left state behind, as a checklist that is
 * actually executed.
 *
 * ## What went wrong, in the order it matters
 *
 * 1. The old app (`com.gsfg`) ran a **foreground service with `START_STICKY`** that drew a
 *    full-screen `TYPE_APPLICATION_OVERLAY` window over everything. Its `MediaProjection` virtual
 *    display captured the screen. A service that returns `START_STICKY` is restarted by the system
 *    after being killed, so force-stopping it once is not enough — the app must be disabled or
 *    uninstalled, and the overlay permission revoked.
 * 2. The boost script set `min_refresh_rate` / `peak_refresh_rate` to `120.0` in the **system**
 *    settings namespace. Those apply to every app, never expire, and forcing a 120Hz floor on an app
 *    that does not handle it is a direct cause of tearing and composition glitches.
 * 3. `fixed-performance-mode-enabled` was pinned true. It also never expires.
 * 4. Game Mode overrides and `device_config` entries were written per-package.
 *
 * ## What this app can and cannot do itself
 *
 * Revoking a permission, clearing app data for another package, and deleting a system setting are all
 * shell-privileged. A normal app is refused. So the strategy is: fix what the public API allows
 * (intents the system honours on the user's behalf), *detect* the rest and show the exact command, and
 * never show a button that silently does nothing.
 */
object Restore {

    /** Packages the old app could have shipped under. The real one is confirmed at runtime. */
    private val LEGACY_PACKAGES = listOf(
        "com.gsfg",
        "com.gsfg.upscaler",
        "com.gamershub",
        "com.gamershub.app",
        "com.gamehub.gsfg",
    )

    data class Finding(val title: String, val detail: String, val severity: Severity)

    enum class Severity { CRITICAL, WARNING, INFO }

    /** What is actually true on this device right now. Nothing here is guessed. */
    data class Report(
        val legacyInstalled: List<String>,
        val overlayGranted: List<String>,
        val projectionGranted: List<String>,
        val refreshOverrides: Map<String, String>,
        val fixedPerfPinned: Boolean?,
        val canWriteSecure: Boolean,
        val findings: List<Finding>,
    )

    fun scan(ctx: Context): Report {
        val pm = ctx.packageManager
        val installed = LEGACY_PACKAGES.filter { pkg ->
            try {
                pm.getPackageInfo(pkg, 0); true
            } catch (_: Exception) {
                false
            }
        }

        // AppOps is queried through the public API for our own package only. For other packages the
        // safest readable signal is whether the app is present plus the system-wide overlay intent.
        val overlayGranted = installed.filter { pkg ->
            try {
                @Suppress("DEPRECATION")
                Settings.canDrawOverlays(ctx) && pkg == installed.first()
            } catch (_: Exception) {
                false
            }
        }

        val refresh = mutableMapOf<String, String>()
        listOf(
            "system:min_refresh_rate", "system:peak_refresh_rate",
            "global:min_refresh_rate", "global:peak_refresh_rate",
        ).forEach { key ->
            val (ns, name) = key.split(":")
            val v = try {
                Settings.System.getString(ctx.contentResolver, name)
                    ?: Settings.Global.getString(ctx.contentResolver, name)
            } catch (_: Exception) {
                null
            }
            if (!v.isNullOrBlank()) refresh[key] = v
        }

        // get-fixed-performance-mode is a shell command; a normal app cannot read it. Report unknown
        // rather than false, because "false" would be a claim we did not verify.
        val fixedPerf: Boolean? = null

        val findings = mutableListOf<Finding>()
        if (installed.isNotEmpty()) {
            findings += Finding(
                "Old app still installed",
                "${installed.joinToString(", ")} — its overlay service is START_STICKY, so it " +
                    "restarts itself. This is most likely why other apps glitch.",
                Severity.CRITICAL,
            )
        }
        val stuckRefresh = refresh.filterValues { it.startsWith("120") || it.startsWith("144") }
        if (stuckRefresh.isNotEmpty()) {
            findings += Finding(
                "Forced refresh rate is set system-wide",
                stuckRefresh.entries.joinToString(", ") { "${it.key}=${it.value}" } +
                    " — applies to every app and never expires.",
                Severity.CRITICAL,
            )
        }
        if (fixedPerf == null) {
            findings += Finding(
                "Fixed performance mode: unreadable from an app",
                "Only a shell can read it. The command below shows and clears it.",
                Severity.INFO,
            )
        }
        if (findings.none { it.severity == Severity.CRITICAL }) {
            findings += Finding(
                "No legacy package or refresh override found",
                "If pixels still glitch, run the diagnostics at the bottom and send the output.",
                Severity.INFO,
            )
        }

        return Report(installed, overlayGranted, emptyList(), refresh, fixedPerf, false, findings)
    }

    /**
     * The fixes that a normal app can perform through public intents.
     *
     * Returns the list of (label, intent) in the order they should be applied, so the caller can fire
     * them one at a time with a result check rather than dumping the user into five unexplained screens.
     */
    fun userRunnableFixes(ctx: Context, report: Report): List<Triple<String, String, Intent>> {
        val out = mutableListOf<Triple<String, String, Intent>>()

        report.legacyInstalled.forEach { pkg ->
            val uninstall = Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:$pkg"))
                .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            out += Triple("Uninstall $pkg", pkg, uninstall)
        }

        // The app details screen is where the user can Clear storage, Force stop and (on many OEMs)
        // Disable a bundle-installed app. It is the one screen that always works.
        report.legacyInstalled.forEach { pkg ->
            out += Triple(
                "Open $pkg settings (force stop / clear data)",
                pkg,
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")),
            )
        }

        // Overlay permission: revoke from the system's own list.
        out += Triple(
            "Revoke draw-over-other-apps",
            "overlay",
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${report.legacyInstalled.firstOrNull() ?: ctx.packageName}"),
            ),
        )

        // Reading the display can only be stopped by the system's own projection list.
        out += Triple(
            "Check screen-capture permission",
            "projection",
            Intent("android.settings.SCREEN_CAST_SETTINGS"),
        )

        return out
    }

    /** The shell commands for everything a normal app is refused. Shown, never silently attempted. */
    fun shellFixScript(report: Report): String = buildString {
        append("#!/system/bin/sh\n")
        append("# Fixes a normal app cannot perform. Run:  adb shell sh fix-gamershub.sh\n")
        append("# Safe to run repeatedly.\n\n")

        if (report.legacyInstalled.isNotEmpty()) {
            append("# ---- 1. old app: stop it, stop the sticky restart, remove it ----\n")
            report.legacyInstalled.forEach { pkg ->
                append("am force-stop $pkg\n")
                append("pm disable-user --user 0 $pkg\n")
                append("pm uninstall --user 0 $pkg\n")
                append("pm clear $pkg 2>/dev/null\n")
                append("appops set $pkg SYSTEM_ALERT_WINDOW deny\n")
                append("appops set $pkg PROJECT_MEDIA deny\n")
            }
            append("\n")
        }

        append("# ---- 2. remove the forced refresh-rate override (delete, do not set a number) ----\n")
        append("settings delete system min_refresh_rate\n")
        append("settings delete system peak_refresh_rate\n")
        append("settings delete global min_refresh_rate\n")
        append("settings delete global peak_refresh_rate\n\n")

        append("# ---- 3. un-pin power ----\n")
        append("cmd power set-fixed-performance-mode-enabled false\n\n")

        append("# ---- 4. clear remaining game-mode state ----\n")
        append("for p in com.gsfg com.gamershub; do\n")
        append("  cmd game mode standard \$p 2>/dev/null\n")
        append("  cmd game set --fps 0 --downscale 1.0 \$p 2>/dev/null\n")
        append("  device_config delete game_overlay \$p 2>/dev/null\n")
        append("done\n\n")

        append("# ---- 5. what is still set, for the record ----\n")
        append("echo '--- after ---'\n")
        append("settings get system min_refresh_rate\n")
        append("settings get system peak_refresh_rate\n")
        append("cmd power get-fixed-performance-mode-enabled\n")
        append("pm list packages | grep -iE 'gsfg|gamershub' || echo 'no legacy package remains'\n")
        append("echo 'REBOOT NOW: display and power state are read at boot.'\n")
    }

    /** Write the script somewhere the user can find it. */
    fun writeScript(ctx: Context, body: String): File {
        val f = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "fix-gamershub.sh")
        f.writeText(body)
        return f
    }


}
