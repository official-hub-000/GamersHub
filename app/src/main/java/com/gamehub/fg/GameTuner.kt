package com.gamehub.fg

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.io.File

/**
 * Per-game boosting through Android's own Game Mode service.
 *
 * ## Why this and not a slider over a sysfs node
 *
 * Android 13+ has a **Game Mode** service that does what a booster is supposed to do: it applies a
 * performance mode, overrides the frame rate, and — the interesting one — *downscales the render
 * backbuffer*. Google's own documentation states that intervention "can reduce a device's GPU load
 * [and] can result in a reduction of up to 30% of GPU and 10% of overall system power". A GPU-bound
 * game at a fixed frame target therefore gains real frames from it. That is an actual graphics lever,
 * not a placebo.
 *
 * ## The one thing this app cannot do by itself
 *
 * The commands are executed by the `game` shell command, which requires
 * `android.permission.MANAGE_GAME_ACTIVITY` — a signature permission. A normal app cannot hold it, and
 * `Runtime.exec` runs with the app's own UID, so shelling out from here fails with the same
 * SecurityException. Root is not needed for the *commands*, but shell privileges are: an `adb shell`
 * from a computer, or Shizuku (which runs as shell), can run them.
 *
 * So this class generates the exact command list, writes it to a runnable `.sh`, and puts it on the
 * clipboard — and states plainly that a shell is required. What it must not do is show a toggle that
 * flips and changes nothing.
 *
 * ## Reverting matters as much as applying
 *
 * Every profile has an undo, because `cmd power set-fixed-performance-mode-enabled true` pins the
 * device out of its power-saving behaviour for as long as it stays set, and a booster without an undo
 * leaves the phone in a worse state than it found it.
 */
object GameTuner {

    /** What the user wants for a given title. */
    data class Tuning(
        val fps: Int,           // 0 = leave the game's own cap alone
        val downscale: Float,   // 1.0 = no downscale
        val performanceMode: Boolean,
        val fixedPerformance: Boolean,
    )

    data class Game(val pkg: String, val label: String)

    /**
     * Installed apps that Android itself classifies as games.
     *
     * `ApplicationInfo.category` is what the launcher and the Game Mode service use, so this is the
     * same set the platform would offer Game Dashboard — not a guess from package names.
     */
    fun games(ctx: Context): List<Game> = try {
        ctx.packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
            .asSequence()
            .filter { it.category == ApplicationInfo.CATEGORY_GAME }
            .filter { it.packageName != ctx.packageName }
            .map { Game(it.packageName, ctx.packageManager.getApplicationLabel(it).toString()) }
            .sortedBy { it.label.lowercase() }
            .toList()
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * The commands that apply [t] to [game], in an order the service accepts.
     *
     * Kept as separate invocations rather than one `set` with every flag: the flags have appeared
     * incrementally across releases, and a single combined line that a device rejects applies *none*
     * of them, which is the silent-failure mode this project keeps removing.
     */
    fun apply(game: Game, t: Tuning): List<String> = buildList {
        add("# ${game.label} (${game.pkg})")
        if (t.performanceMode) {
            add("cmd game mode performance ${game.pkg}")
        }
        if (t.fps > 0) {
            add("cmd game set --fps ${t.fps} --mode 2 ${game.pkg}")
        }
        if (t.downscale < 1.0f) {
            add("cmd game set --downscale ${"%.2f".format(t.downscale)} ${game.pkg}")
        }
        if (t.fixedPerformance) {
            add("cmd power set-fixed-performance-mode-enabled true")
        }
    }

    /** The undo for everything [apply] may have set. Always offered beside it. */
    fun revert(game: Game, t: Tuning): List<String> = buildList {
        add("# undo for ${game.label}")
        if (t.fixedPerformance) {
            add("cmd power set-fixed-performance-mode-enabled false")
        }
        if (t.downscale < 1.0f || t.fps > 0) {
            // 0 means "no override" for fps and the default backbuffer scale is 1.0.
            add("cmd game set --fps 0 --downscale 1.0 ${game.pkg}")
        }
        if (t.performanceMode) {
            add("cmd game mode standard ${game.pkg}")
        }
    }

    /**
     * Write the script and return it.
     *
     * Both halves are in one file with the revert commented out, so the user has the undo in hand
     * without having to come back to the app.
     */
    fun writeScript(ctx: Context, game: Game, t: Tuning): File {
        val dir = GameTunerPaths.dir(ctx)
        val safe = game.pkg.replace(Regex("[^A-Za-z0-9._]"), "_")
        val f = File(dir, "boost-$safe.sh")
        f.writeText(buildString {
            append("#!/system/bin/sh\n")
            append("# Generated by GH Frame Gen. Run with a shell that holds MANAGE_GAME_ACTIVITY:\n")
            append("#   adb shell sh ${f.absolutePath}\n")
            append("# or grant Shizuku the file and run it from there. A normal app UID is refused.\n")
            append("# Downscale and fps changes need the game restarted to take effect.\n\n")
            apply(game, t).forEach { append(it).append("\n") }
            append("\n# ---- undo (uncomment to run) ----\n")
            revert(game, t).forEach { append("# ").append(it).append("\n") }
            append("\n# Values now:\n")
            append("#   cmd game list-modes ${game.pkg}\n")
        })
        return f
    }

    /** Is a shell provider present that could run the script without a PC? */
    fun shellProviders(ctx: Context): List<String> = listOf(
        "moe.shizuku.privileged.api" to "Shizuku",
        "com.android.shell" to "ADB shell",
    ).mapNotNull { (pkg, label) ->
        try {
            ctx.packageManager.getPackageInfo(pkg, 0)
            label
        } catch (_: Exception) {
            null
        }
    }
}

/** Where the generated scripts live. */
object GameTunerPaths {
    fun dir(ctx: Context): File = File(Paths.root(ctx), "tune").apply { mkdirs() }
}
