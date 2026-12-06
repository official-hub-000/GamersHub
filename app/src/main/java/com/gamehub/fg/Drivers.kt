package com.gamehub.fg

import android.content.Context
import java.io.File

/**
 * The driver chain the shim needs, and what this device actually has.
 *
 * This class exists because the shim cannot run on a stock phone, and the app has to say so with
 * evidence instead of a reassuring green tick. Three facts drive every line below:
 *
 * 1. `libGameScopeVK.so` is not a driver. It `dlopen`s whatever `GAMESCOPE_DRIVER_PATH` names and
 *    forwards device calls to it. Point that at the shim itself and the shim loads the shim.
 * 2. The chained driver must advertise `VK_NV_optical_flow`, because the shim calls
 *    `vkCreateOpticalFlowSessionNV` during backend init. On Android the only driver that does is
 *    XiaoJi's Mesa Turnip fork. Stock Qualcomm/ARM drivers do not, and the shim then logs
 *    "Frame interpolation backend creation failed" and no-ops. Silently.
 * 3. `libGameScopeVK.so` has DF_1_GLOBAL-style `NEEDED` entries on `libX11`, `libX11-xcb`,
 *    `libxcb`, `libxcb-dri3`, `libxcb-present`. Stock Android has none of them, so the shim cannot
 *    even be loaded there. It needs the X11/xcb library set that ships beside Turnip in the
 *    Bannerlator `extra_libs` bundle.
 *
 * The honest consequence: on a phone with no Turnip and no xcb libraries, this app can install the
 * shim and write its control block, and cannot make it produce a frame. That is stated on screen.
 */
object Drivers {

    /** Libraries the shim lists in its ELF `NEEDED` table, in order. Verified against the binary. */
    val SHIM_NEEDED = listOf(
        "libandroid.so", "liblog.so", "libEGL.so", "libGLESv2.so", "libGLESv3.so",
        "libX11-xcb.so", "libX11.so", "libxcb.so", "libxcb-dri3.so", "libxcb-present.so",
        "libvulkan.so", "libm.so", "libdl.so", "libc.so",
    )

    /** Where the loader looks for a library on a normal Android system. */
    private val SYSTEM_DIRS = listOf(
        "/system/lib64", "/vendor/lib64", "/product/lib64", "/system_ext/lib64",
        "/apex/com.android.runtime/lib64/bionic",
    )

    /**
     * Turnip ICD filenames as shipped by the two projects in this repository.
     *
     * `adrenotools-turnip-*.tzst` extracts to `vulkan.ad08XX.so`; the Mesa fork from the imagefs is
     * `libvulkan_freedreno.so`. Either one is a real Adreno Vulkan driver that answers the optical
     * flow entry points.
     */
    private val TURNIP_NAMES = listOf("vulkan.ad08XX.so", "libvulkan_freedreno.so")

    /** Directories a Turnip install plausibly lives in, once some host app has unpacked it. */
    private val DRIVER_SEARCH = listOf(
        "/sdcard/Android/data", "/data/local/tmp", "/sdcard/Download",
    )

    /** `libc`, `libm`, `libdl` and `liblog` exist on every Android; `File` cannot see libc.so. */
    private val ALWAYS_PRESENT = setOf("libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so")

    /**
     * The libraries the shim needs that this device cannot produce.
     *
     * `libc`, `libm`, `libdl`, `liblog` and `libandroid` are resolved by the runtime linker inside
     * the target process's namespace, not by a file under a directory, so they are treated as
     * present: `File("/system/lib64/libc.so")` is false on every Android even though it links fine.
     */
    fun missingForShim(): List<String> {
        val visible = SHIM_NEEDED.filter { name ->
            name in ALWAYS_PRESENT || SYSTEM_DIRS.any { File(it, name).exists() }
        }.toSet()
        return SHIM_NEEDED - visible
    }

    /** Is a Turnip driver present anywhere we can see without root? */
    fun turnipPath(): File? {
        // 1. Beside the shim, where a host that unpacks the bundle would put it.
        DRIVER_SEARCH.forEach { dir ->
            val d = File(dir)
            if (d.isDirectory) {
                d.listFiles()?.forEach { pkg ->
                    pkg.listFiles()?.forEach { sub ->
                        TURNIP_NAMES.forEach { n ->
                            val f = File(sub, n)
                            if (f.isFile && f.length() > 1_000_000) return f
                        }
                    }
                }
            }
        }
        return null
    }

    /**
     * The verdict the UI prints, built only from checks that really ran.
     *
     * Returns (text, canRun). `canRun` is false when a needed library is absent or the GPU family is
     * wrong — both are hard stops, not warnings.
     */
    @Suppress("UNUSED_PARAMETER")
    fun verdict(
        ctx: Context,
        gpu: GpuSupport.Info?,
        turnip: File?,
        hosts: List<Pair<String, String>>,
    ): Pair<String, Boolean> {
        val missing = missingForShim()
        val missingX11 = missing.filter { it.startsWith("libX") || it.startsWith("libx") }
        val missingOther = missing - missingX11.toSet()
        val sb = StringBuilder()
        var canRun = true

        // Three distinct cases, because a failed probe is not evidence of a non-Adreno GPU. The
        // previous version collapsed them and printed the shim explanation after the words "could
        // not be read", which read as nonsense on the device.
        when {
            gpu == null -> {
                canRun = false
                sb.append("GPU: still probing.\n")
            }
            !gpu.probed -> {
                // Do not claim Mali, do not claim Adreno. Fall through to the library checks, which
                // are independent evidence and already decide the outcome on this device.
                sb.append("GPU family: not readable (the GL driver returned no context).\n")
            }
            gpu.isAdreno -> sb.append("${gpu.family}: the hardware family Turnip supports.\n")
            else -> {
                canRun = false
                sb.append("${gpu.family}: motion estimation needs VK_NV_optical_flow, which only ")
                sb.append("Turnip implements, and Turnip is Adreno-only.\n")
            }
        }

        if (missingX11.isNotEmpty()) {
            canRun = false
            sb.append("Missing ${missingX11.joinToString(", ")}. The shim links against X11/xcb and ")
            sb.append("Android has no X11 — those libraries exist only inside a Linux container. ")
            sb.append("This is why GameHub ships its own userspace.\n")
        }
        if (missingOther.isNotEmpty()) {
            canRun = false
            sb.append("Missing ${missingOther.joinToString(", ")}.\n")
        }
        if (missing.isEmpty()) {
            sb.append("All ${SHIM_NEEDED.size} libraries the shim links against are present.\n")
        }

        if (turnip == null) {
            canRun = false
            sb.append("No Turnip driver found on shared storage.\n")
        } else {
            sb.append("Turnip driver: ${turnip.absolutePath}\n")
        }

        if (hosts.isEmpty()) {
            sb.append("No host app installed that can carry the environment into a game.\n")
        } else {
            sb.append("Hosts on this device: ${hosts.joinToString(", ") { it.second }}.\n")
        }
        return sb.toString().trimEnd() to canRun
    }
}
