package com.gamehub.fg

import android.content.Context
import java.io.File

/**
 * Where boost artefacts go.
 *
 * Everything a game's process needs has to be reachable by absolute path, because that is how the
 * environment block refers to it. Kept out of the shim's directory so that "the shim is installed"
 * and "a boost profile was written" stay independently checkable.
 */
object BoostPaths {
    fun dir(ctx: Context): File = File(Paths.root(ctx), "boost").apply { mkdirs() }

    /** The env block, as a `source`-able shell fragment. */
    fun env(ctx: Context): File = File(dir(ctx), "boost.env")

    /** DXVK's config file; DXVK reads it when `DXVK_CONFIG_FILE` names it. */
    fun dxvkConf(ctx: Context): File = File(dir(ctx), "dxvk.conf")
}
