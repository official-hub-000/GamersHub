package com.gamehub.fg

import android.content.Context

/**
 * What the device's Vulkan stack actually reports.
 *
 * Everything here is read from the platform. An earlier version of this file guessed at system
 * properties (`ro.hardware.vulkan`, `ro.vulkan.adreno.extensions`); those return null for every
 * ordinary app, so it reported "Vulkan 1.0, no optical flow" for every phone on earth — a fabricated
 * answer, which is worse than no answer. The values below come from `PackageManager`'s feature list,
 * which the platform populates from the driver itself.
 *
 * What it deliberately does **not** claim: the exact extension string of the active driver. Android
 * exposes no query for that to a non-native app, and inventing one would repeat the same mistake.
 * The optical-flow question is answered where it can be answered honestly — by looking for the
 * Turnip driver that is the only thing on Android that implements it (see [Drivers]).
 */
object VulkanProbe {

    /**
     * Vulkan version the platform advertises, as (major, minor).
     *
     * `android.hardware.vulkan.version` is packed as major<<22 | minor<<12 | patch, which is the
     * documented encoding of `VK_MAKE_VERSION`.
     */
    fun version(ctx: Context): Pair<Int, Int>? {
        val f = feature(ctx, "android.hardware.vulkan.version") ?: return null
        val v = f.versionCode
        if (v <= 0) return null
        return (v shr 22) to ((v shr 12) and 0x3FF)
    }

    /** Hardware feature level 0..5, or null when the device does not report one. */
    fun level(ctx: Context): Int? = feature(ctx, "android.hardware.vulkan.level")?.versionCode

    /** Small stand-in so this file needs no compile-time dependency on the FeatureInfo type. */
    private class Feature(val versionCode: Int)

    private fun feature(ctx: Context, name: String): Feature? =
        try {
            ctx.packageManager.systemAvailableFeatures
                ?.firstOrNull { it.name == name && it.version > 0 }
                ?.let { Feature(it.version) }
        } catch (_: Exception) {
            null
        }

    /** One line for the panel. */
    fun describe(ctx: Context): String {
        val v = version(ctx)
        val versionText = if (v == null) "no Vulkan reported" else "Vulkan ${v.first}.${v.second}"
        val lvl = level(ctx)?.let { " · feature level $it" } ?: ""
        return versionText + lvl
    }
}
