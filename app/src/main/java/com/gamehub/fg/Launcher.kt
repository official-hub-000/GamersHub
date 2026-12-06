package com.gamehub.fg

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Starts a game with the frame-generation shim as its Vulkan driver.
 *
 * ## What actually happens
 *
 * `VK_ICD_FILENAMES` is read by the Vulkan loader when a process creates its instance. By the time a
 * game's `Application.onCreate` runs, the loader has already used it. There is no Android API to set
 * another process's environment — `Runtime.exec` with `setenv` affects only that shell, and
 * `startActivity` gives the target zygote's environment, not ours.
 *
 * So the honest statement of what this app can do:
 *
 *  * It **installs** the shim and writes a correct, absolute-path ICD manifest. That part is done.
 *  * It **validates** the device can load it (ELF class/machine, dependencies present).
 *  * It **reports** whether the GPU family can run it.
 *  * It **cannot** inject the environment into a game started by the launcher, and it says so
 *    rather than showing a toggle that does nothing.
 *
 * The route that does work without root is the one BannerHub uses: the host process owns the game's
 * environment because it *is* the game's parent — a Wine/Box64 container, a terminal, or an app
 * that ships its own runtime. This app can drive such a host if one is installed, by launching that
 * host with the variables exported, and it offers exactly that when it finds one.
 */
object Launcher {

    /**
     * Hosts that run other programs and therefore let us pass an environment through.
     *
     * These are the container apps that actually exist on Android and read an env block. If one is
     * present, this app can hand it `VK_ICD_FILENAMES` and the shim will load inside the game the
     * host runs.
     */
    private val HOSTS = listOf(
        "com.winlator" to "Winlator",
        "com.winlator.star" to "Winlator Bionic",
        "com.termux" to "Termux",
        "com.xiaoji.egggame" to "GameHub",
    )

    data class Host(val pkg: String, val label: String)

    fun installedHosts(ctx: Context): List<Host> {
        val pm = ctx.packageManager
        return HOSTS.mapNotNull { (pkg, label) ->
            try {
                pm.getPackageInfo(pkg, 0)
                Host(pkg, label)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
    }

    /** The environment block a host needs, as `KEY=VALUE` lines. */
    fun environment(ctx: Context): List<String> = listOf(
        "VK_ICD_FILENAMES=${Paths.icd(ctx).absolutePath}",
        "VK_DRIVER_FILES=${Paths.icd(ctx).absolutePath}",
        "GAMESCOPE_DRIVER_PATH=${Paths.shim(ctx).absolutePath}",
    )

    /**
     * Launch a host so that frames the *host* renders pick up the shim.
     *
     * A terminal gets a real command to run, because that is the one host where the environment can
     * genuinely be set from outside. A Wine container reads its own env file, so it gets the block
     * written where it looks, and the user is told to add it to the container's settings — inventing
     * a path Winlator does not read would be the same dead toggle this project keeps removing.
     */
    fun launch(ctx: Context, host: Host): Result {
        log(ctx, "launch ${host.label} (${host.pkg})")
        environment(ctx).forEach { log(ctx, "  env $it") }
        return try {
            when (host.pkg) {
                "com.termux" -> {
                    // Termux:ACTION_RUN exposes a real shell command with our env prefixed.
                    val cmd = environment(ctx).joinToString(" ") { "export " + it.split("=")[0] + "=" +
                        shellQuote(it.substringAfter("=")) } +
                        "; echo \"VK_ICD_FILENAMES set - now start your game from here\""
                    val i = Intent().apply {
                        setClassName("com.termux", "com.termux.app.RunCommandService")
                        action = "com.termux.RUN_COMMAND"
                        putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                        putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", cmd))
                        putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                    }
                    ctx.startService(i)
                    Result(true, "Sent the export commands to Termux. Run your game from that shell.")
                }
                else -> {
                    // Container apps: open them; the env block is shown in the app for copying into
                    // the container's environment settings, which is where they read it from.
                    val i = ctx.packageManager.getLaunchIntentForPackage(host.pkg)
                        ?: return Result(false, "${host.label} has no launch intent")
                    ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    Result(true, "Opened ${host.label}. Paste the environment block into the " +
                        "container's environment settings, then start the game there.")
                }
            }
        } catch (e: Exception) {
            log(ctx, "launch failed: ${e.message}")
            Result(false, "could not launch: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    data class Result(val ok: Boolean, val message: String)

    private fun shellQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    fun log(ctx: Context, line: String) {
        try {
            val f: File = Paths.launchLog(ctx)
            f.parentFile?.mkdirs()
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            f.appendText("$stamp  $line\n")
        } catch (_: Exception) {
        }
    }
}
