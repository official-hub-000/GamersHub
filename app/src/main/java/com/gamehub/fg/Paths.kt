package com.gamehub.fg

import android.content.Context
import java.io.File

/**
 * Where things go, and why each path is what it is.
 *
 * The shim itself is the interesting part. A Vulkan ICD must live somewhere the *target app's*
 * loader can open it, and that loader runs inside the target app's storage sandbox. Two routes
 * exist on a normal phone:
 *
 *  1. **Shared storage.** `/sdcard/Android/data/<target>/files/...` is writable by this app only on
 *     Android 10 and below. From 11 up, no app may write into another app's external files dir.
 *  2. **Our own storage, handed over by environment.** A game launched *by us* inherits our
 *     environment variables, and those may point anywhere we can read. This is the route BannerHub
 *     uses, and it is the only one that works on a modern locked-down phone.
 *
 * This app therefore does route 2: it is a launcher. It writes the ICD JSON into its own files dir,
 * copies the shim beside it, and sets `VK_ICD_FILENAMES` when it starts a game. Nothing is written
 * into another app's sandbox, and no root is involved.
 */
object Paths {

    /** Root of this app's private storage. */
    fun root(ctx: Context): File = File(ctx.filesDir, "fg").apply { mkdirs() }

    /** The shim, as shipped in the APK. */
    fun shim(ctx: Context): File = File(root(ctx), "libGameScopeVK.so")

    /** The ICD manifest the target app's loader will be told about. */
    fun icd(ctx: Context): File = File(root(ctx), "GameScopeVK_icd.json")

    /** The 10-byte control block, same layout GameHub uses. */
    fun control(ctx: Context): File = File(root(ctx), "etc/gamescope.control")

    /** Per-game launch log, so a failure to start is legible after the fact. */
    fun launchLog(ctx: Context): File = File(root(ctx), "launch.log")
}
