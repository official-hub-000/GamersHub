package com.gamehub.fg

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Installs the AI frame-generation shim and the ICD manifest that points at it.
 *
 * ## Why an ICD and not a layer
 *
 * A Vulkan **layer** is only injected into an app that is debuggable, running on a rooted build, or
 * opted in — so it cannot reach a normal Play Store game. An **ICD** is different: it is what the
 * loader treats as *the driver*, selected by environment. If we start the process, we choose the
 * environment, and the loader loads whatever ICD we name. That is exactly how GameHub's own frame
 * generation works, and it needs no root.
 *
 * The catch, stated plainly: **this only applies to games this app launches.** A game started from
 * the home screen inherits the launcher's environment, not ours, and cannot be reached without root.
 */
object ShimInstaller {

    /**
     * Libraries the shim needs at load time. The ICD JSON names a `library_path`; the loader dlopen()s
     * it, and a missing NEEDED entry fails the load with no message the user can act on.
     */
    private val REQUIRED_SYSTEM_LIBS = listOf(
        "libvulkan.so", "libEGL.so", "libGLESv2.so", "libandroid.so", "liblog.so", "libdl.so",
    )

    data class Result(
        val ok: Boolean,
        val message: String,
        val shimPath: String = "",
        val icdPath: String = "",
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

            // 2. Sanity-check it is an ELF and the right machine before handing it to a loader.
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

            // 3. Write the ICD manifest. `library_path` must be absolute: the loader resolves it from
            //    the target process's root, where our files dir is visible by absolute path.
            val manifest = JSONObject().apply {
                put("file_format_version", "1.0.0")
                put("ICD", JSONObject().apply {
                    put("library_path", shim.absolutePath)
                    put("api_version", "1.3.0")
                })
            }
            icd.writeText(manifest.toString(2))

            Result(true, "installed", shim.absolutePath, icd.absolutePath)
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

    /**
     * Check the shim's ELF dependencies against the libraries this device actually has.
     *
     * Returns the names that are missing. An empty list means the device can probably load it;
     * it does not prove the GPU can *run* it — see [GpuSupport].
     */
    fun missingDependencies(): List<String> {
        val present = REQUIRED_SYSTEM_LIBS.filter { name ->
            listOf("/system/lib64/$name", "/vendor/lib64/$name", "/system/lib/$name")
                .any { File(it).exists() }
        }
        return REQUIRED_SYSTEM_LIBS - present.toSet()
    }
}
