package com.gsfg.core

import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build

/**
 * Works out which app is being captured.
 *
 * ## The API problem, stated plainly
 *
 * Since Android 14 the projection consent dialog offers single-app capture
 * (`createConfigForUserChoice`), and the system does **not** tell the app which app the user picked.
 * The `MediaProjection` object carries no package, and the virtual display reports no source. So the
 * answer has to be inferred, and there are exactly two honest ways to get it:
 *
 *  1. **Before capture starts** — the user has just come from the game, so query the most recently
 *     used app. `UsageStatsManager` gives that, subject to the usage-access permission, which is a
 *     normal settings grant the user can give in one tap.
 *  2. **Manually** — let the user name it on the "Tracked app" screen. This is the fallback, and it
 *     is exact rather than inferred.
 *
 * Both are supported here, in that order. When neither has produced an answer the engine detector
 * gets an empty package and says "unknown" rather than guessing, which is the whole point of having
 * a detector that reports its own confidence.
 */
internal object TrackedApp {

    /**
     * The most recently foregrounded app that is not us.
     *
     * @return a package name, or "" when usage access is not granted or nothing recent was found.
     */
    fun guess(context: Context): String {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return ""
        val now = System.currentTimeMillis()
        // A long window: the user may launch this app, read this screen, then start capture a few
        // minutes later. Ten minutes covers that without reaching back into yesterday.
        val events = runCatching {
            manager.queryEvents(now - 10 * 60_000L, now)
        }.getOrNull() ?: return ""

        var best = ""
        var bestTime = 0L
        val event = android.app.usage.UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType != android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED) continue
            if (event.packageName == context.packageName) continue
            if (event.timeStamp > bestTime) {
                bestTime = event.timeStamp
                best = event.packageName
            }
        }
        return best
    }

    /** A short human name for a package, falling back to the package name itself. */
    fun label(context: Context, packageName: String): String {
        if (packageName.isBlank()) return "not set"
        val pm = context.packageManager
        return runCatching {
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)
    }

    /** True when this Android version hides usage from apps that were not granted access. */
    fun needsUsageAccess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return false
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return true
        val now = System.currentTimeMillis()
        return runCatching { manager.queryUsageStats(
            UsageStatsManager.INTERVAL_DAILY, now - 60_000L, now
        ).isNullOrEmpty() }.getOrDefault(true)
    }

    /** The settings screen where usage access is granted, for the button that offers it. */
    const val USAGE_SETTINGS = "android.settings.USAGE_ACCESS_SETTINGS"

    /** Whether [packageName] is installed at all — used to validate a typed name. */
    fun installed(context: Context, packageName: String): Boolean =
        runCatching {
            context.packageManager.getApplicationInfo(packageName, 0)
            true
        }.getOrDefault(false)

    /** Sanity-check a package name the user typed, so a typo does not silently break detection. */
    fun looksLikePackage(name: String): Boolean =
        Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$").matches(name)
}
