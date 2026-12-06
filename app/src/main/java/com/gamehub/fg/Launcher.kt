package com.gamehub.fg

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Hands the driver chain to a host that can carry it into a game.
 *
 * ## Why this is the only route
 *
 * `VK_ICD_FILENAMES` is read by the Vulkan loader when a process creates its instance, which happens
 * before its `Application.onCreate`. There is no Android API to set another process's environment:
 * `Runtime.exec` affects only that shell, and `startActivity` gives the target the zygote's
 * environment, not ours. So the app can set the chain for a process it starts, and cannot set it for
 * a game started from the home screen.
 *
 * ## What each host actually gets
 *
 * * **Termux** receives a real `RUN_COMMAND` intent with the exports prefixed, so the environment is
 *   genuinely in place for anything launched from that shell. This is the one automatic path.
 * * **Container hosts** (Winlator, GameHub, GameNative, Bannerlator) keep their environment in their
 *   own settings, which this app cannot write. They get the block on the clipboard and are opened;
 *   the user pastes it into the container's environment list. Saying "launched with frame generation"
 *   there would be a lie — nothing was set.
 *
 * The chain is two variables, not one: the shim is an ICD that forwards to another ICD.
 */
object Launcher {

    /** Hosts that run other programs and therefore let an environment through. */
    private val HOSTS = listOf(
        "com.termux" to "Termux",
        "com.winlator" to "Winlator",
        "com.winlator.star" to "Winlator Bionic",
        "com.xiaoji.egggame" to "GameHub",
        "app.gamenative" to "GameNative",
        "com.bannerlator" to "Bannerlator",
    )

    data class Host(val pkg: String, val label: String)

    fun installedHosts(ctx: Context): List<Host> = HOSTS.mapNotNull { (pkg, label) ->
        try {
            ctx.packageManager.getPackageInfo(pkg, 0)
            Host(pkg, label)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * The environment block, as `KEY=VALUE` lines.
     *
     * `VK_ICD_FILENAMES` names the shim's manifest. `GAMESCOPE_DRIVER_PATH` names the *real* driver
     * the shim forwards to — pointing it at the shim would make the shim dlopen itself.
     * `GAMESCOPE_CONTROL_PATH` is where the shim opens the 10-byte block; without it the controls on
     * this screen would write to a file nothing reads.
     */
    fun environment(ctx: Context, realDriver: File?): List<String> {
        val out = mutableListOf(
            "VK_ICD_FILENAMES=${Paths.icd(ctx).absolutePath}",
            "VK_DRIVER_FILES=${Paths.icd(ctx).absolutePath}",
            "GAMESCOPE_CONTROL_PATH=${Paths.control(ctx).absolutePath}",
        )
        // The shim's own diagnostics; without this a failed backend init is silent.
        out += "GAMESCOPE_DUMP_FAILURES=1"
        if (realDriver != null) {
            out += "GAMESCOPE_DRIVER_PATH=${realDriver.absolutePath}"
        }
        return out
    }

    data class Result(val ok: Boolean, val message: String)

    fun launch(ctx: Context, host: Host, realDriver: File?): Result {
        val env = environment(ctx, realDriver)
        log(ctx, "launch ${host.label} (${host.pkg})")
        env.forEach { log(ctx, "  env $it") }
        if (realDriver == null) {
            log(ctx, "  WARNING: no real driver found; GAMESCOPE_DRIVER_PATH is unset")
        }
        return try {
            when (host.pkg) {
                "com.termux" -> {
                    val exports = env.joinToString("; ") { kv ->
                        "export " + kv.substringBefore("=") + "=" + shellQuote(kv.substringAfter("="))
                    }
                    // The boost file is sourceable, so the shell ends up with exactly the same
                    // variables the Boost tab shows - one source of truth, not two copies.
                    val boostFile = BoostPaths.env(ctx)
                    val source = if (boostFile.exists())
                        ". " + shellQuote(boostFile.absolutePath) else ""
                    val cmd = listOf(exports, source)
                        .filter { it.isNotBlank() }
                        .joinToString("; ") +
                        "; echo frame-gen and boost environment set - start your game from this shell"
                    val i = Intent().apply {
                        setClassName("com.termux", "com.termux.app.RunCommandService")
                        action = "com.termux.RUN_COMMAND"
                        putExtra("com.termux.RUN_COMMAND_PATH",
                            "/data/data/com.termux/files/usr/bin/bash")
                        putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", cmd))
                        putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                    }
                    ctx.startService(i)
                    Result(true, "Sent the exports to Termux. Start your game from that shell.")
                }
                else -> {
                    val block = env.joinToString("\n")
                    copy(ctx, block)
                    val i = ctx.packageManager.getLaunchIntentForPackage(host.pkg)
                        ?: return Result(false, "${host.label} has no launch intent")
                    ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    Result(true, "Copied the 2-variable chain to the clipboard and opened " +
                        "${host.label}. Paste it into that app's container environment, " +
                        "then start the game there. Nothing is set until you do.")
                }
            }
        } catch (e: Exception) {
            log(ctx, "launch failed: ${e.message}")
            Result(false, "could not launch: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun copy(ctx: Context, text: String) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("frame-gen environment", text))
        } catch (_: Exception) {
        }
    }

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

    fun readLog(ctx: Context): String = try {
        val f = Paths.launchLog(ctx)
        if (f.exists()) f.readText().takeLast(4000) else ""
    } catch (_: Exception) {
        ""
    }
}
