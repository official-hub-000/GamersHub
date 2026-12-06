package com.gamehub.fg

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Installs the frame-generation shim, the ICD manifest that names it, and the control file the shim
 * polls.
 *
 * ## Why an ICD and not a layer
 *
 * A Vulkan **layer** is only injected into an app that is debuggable, running on a rooted build, or
 * opted in — so it cannot reach a normal game. An **ICD** is what the loader treats as *the driver*,
 * selected by environment. If we start the process, we choose the environment.
 *
 * ## The chain, exactly
 *
 * ```
 *   target process
 *     VK_ICD_FILENAMES  ->  GameScopeVK_icd.json  ->  library_path = libGameScopeVK.so
 *                              shim init: dlopen(getenv("GAMESCOPE_DRIVER_PATH"))
 *                                                        -> real driver (Turnip)
 *                              shim every frame: open(getenv("GAMESCOPE_CONTROL_PATH"))
 *                                                        -> 10-byte control block
 * ```
 *
 * Two mistakes are easy here and both make the app do nothing at all:
 *
 *  * pointing `GAMESCOPE_DRIVER_PATH` at the shim. It must be the driver the shim *forwards to*.
 *  * assuming the control block is found by default. It is opened through
 *    `GAMESCOPE_CONTROL_PATH`, so the path has to be in the environment, not merely written to disk.
 *
 * Both are set in [Paths] and [Launcher], and both paths are printed on screen so a failure can be
 * diagnosed without guessing.
 */
object ShimInstaller {

    data class Result(
        val ok: Boolean,
        val message: String,
        val shimPath: String = "",
        val icdPath: String = "",
        val controlPath: String = "",
    )

    fun install(ctx: Context): Result {
        val shim = Paths.shim(ctx)
        val icd = Paths.icd(ctx)
        return try {
            // 1. Extract the shim out of the APK's assets.
            ctx.assets.open("fg/libGameScopeVK.so").use { input ->
                shim.outputStream().use { out -> input.copyTo(out) }
            }
            shim.setReadable(true, false)
            shim.setExecutable(true, false)

            // 2. Sanity-check it is an ELF for this ABI before handing it to a loader.
            val header = ByteArray(20)
            shim.inputStream().use { it.read(header) }
            if (header[0] != 0x7F.toByte() || header[1] != 'E'.code.toByte() ||
                header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte()
            ) {
                return Result(false, "the bundled shim is not an ELF — the asset is corrupt")
            }
            val is64 = header[4].toInt() == 2
            val machine = (header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)
            if (!is64 || machine != 183) {  // EM_AARCH64
                return Result(false,
                    "the bundled shim is not arm64 (class=${if (is64) 64 else 32}, machine=$machine)")
            }

            // 3. Write the ICD manifest. `library_path` must be absolute: the loader resolves it
            //    from the target process's root, where our files dir is visible by absolute path.
            val manifest = JSONObject().apply {
                put("file_format_version", "1.0.0")
                put("ICD", JSONObject().apply {
                    put("library_path", shim.absolutePath)
                    put("api_version", "1.3.0")
                })
            }
            icd.writeText(manifest.toString(2))

            // 4. The shim opens its control block through GAMESCOPE_CONTROL_PATH at startup. An
            //    existing file of the right size is what it expects, so create it now with GameHub's
            //    own defaults rather than waiting for the first slider move.
            ControlBlock.write(Paths.control(ctx), enabled = true, flowScale = 1.0f,
                model = 0, multiplier = 2)

            Result(true, "installed", shim.absolutePath, icd.absolutePath,
                Paths.control(ctx).absolutePath)
        } catch (e: Exception) {
            Result(false, "install failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Is the shim installed and readable right now? */
    fun installed(ctx: Context): Boolean {
        val s = Paths.shim(ctx)
        val i = Paths.icd(ctx)
        return s.exists() && s.length() > 0 && i.exists() && i.length() > 0
    }
}
