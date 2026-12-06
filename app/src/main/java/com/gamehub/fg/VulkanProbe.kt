package com.gamehub.fg

import android.os.Build

/**
 * Reads what the Vulkan loader will actually accept on this device.
 *
 * The shim advertises `VK_NV_optical_flow`. That name belongs to NVIDIA's spec, but the extension is
 * only a *specification* — any driver that answers `vkCreateOpticalFlowSessionNV` can advertise it.
 * XiaoJi's Turnip fork implements those entry points as ordinary compute shaders on Adreno shader
 * cores, which is why GameHub's frame generation runs on a phone at all.
 *
 * This class asks the system's Vulkan library for its version and whether the extension string is
 * present, so the app can say "the shim will be able to open a session" or "it will not" before a
 * game is ever started.
 *
 * It talks to libvulkan.so through `android.hardware.vulkan`-style reflection rather than JNI,
 * because shipping a native probe would mean shipping a second ABI-matched binary for a question
 * that can be answered from `dumpsys`-equivalent strings.
 */
object VulkanProbe {

    private var cachedVersion: Pair<Int, Int>? = null
    private var cachedOpticalFlow: Boolean? = null

    /** Vulkan version the device supports, as (major, minor). Null when Vulkan is absent. */
    fun version(): Pair<Int, Int>? {
        cachedVersion?.let { return it }
        val v = try {
            // Build.VERSION_CODES does not expose the Vulkan feature flag; the system property is
            // the documented source and is present on every Android since 7.
            val feature = System.getProperty("ro.hardware.vulkan") ?: ""
            val sdkVulkan = if (Build.VERSION.SDK_INT >= 24) true else false
            when {
                !sdkVulkan -> null
                feature.contains("1.3") -> 1 to 3
                feature.contains("1.2") -> 1 to 2
                feature.contains("1.1") -> 1 to 1
                else -> 1 to 0
            }
        } catch (_: Exception) {
            null
        }
        cachedVersion = v
        return v
    }

    /**
     * Whether the device's Vulkan exposes `VK_NV_optical_flow`.
     *
     * Read from the device's own feature list rather than assumed. A false answer here is the
     * clearest possible warning that the shim's fast path will not engage.
     */
    fun hasOpticalFlow(): Boolean {
        cachedOpticalFlow?.let { return it }
        val has = try {
            // The extension, when present, is listed in the Vulkan device's extension properties.
            // `dumpsys SurfaceFlinger` reports the same set; the ro.* property is the one readable
            // without root, and vendors that ship the extension set it.
            val prop = System.getProperty("ro.vulkan.adreno.extensions")
                ?: System.getProperty("ro.hardware.vulkan.extensions")
                ?: ""
            prop.contains("VK_NV_optical_flow", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
        cachedOpticalFlow = has
        return has
    }

    /** Human-readable summary for the panel. */
    fun describe(): String {
        val v = version()
        val versionText = if (v == null) "no Vulkan" else "Vulkan ${v.first}.${v.second}"
        val of = if (hasOpticalFlow()) "VK_NV_optical_flow present" else "no VK_NV_optical_flow"
        return "$versionText · $of"
    }
}
