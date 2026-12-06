package com.gamehub.fg

import android.content.Context
import java.io.File

/**
 * Where things go, and why each path is what it is.
 *
 * A Vulkan ICD must live somewhere the *target process's* loader can open it. On Android 11+ no app
 * may write into another app's external files dir, and the target's private dir is unreadable, so
 * the only workable route is the one BannerHub uses: put the files in our own storage and hand over
 * absolute paths by environment when we start the process. Nothing is written into another app's
 * sandbox and no root is involved.
 */
object Paths {

    /** Root of this app's private storage. */
    fun root(ctx: Context): File = File(ctx.filesDir, "fg").apply { mkdirs() }

    /** The shim, as shipped in the APK. */
    fun shim(ctx: Context): File = File(root(ctx), "libGameScopeVK.so")

    /** The ICD manifest the target process's loader is told about. */
    fun icd(ctx: Context): File = File(root(ctx), "GameScopeVK_icd.json")

    /**
     * The 10-byte control block, same layout GameHub uses.
     *
     * The shim does not look here by default — it opens whatever `GAMESCOPE_CONTROL_PATH` names.
     * This is simply the path this app puts in that variable, chosen so it is stable across runs.
     */
    fun control(ctx: Context): File = File(root(ctx), "etc/gamescope.control")

    /** Per-launch log, so a failure to start is legible after the fact. */
    fun launchLog(ctx: Context): File = File(root(ctx), "launch.log")
}
