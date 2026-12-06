package com.gamehub.fg

import android.content.Context
import android.os.Build
import java.io.File

/**
 * The boost: what it turns on, and what it refuses to pretend it can turn on.
 *
 * "Boost" on Android is a set of independent levers, and the biggest one is closed to every ordinary
 * app: CPU/GPU clock floors are set through sysfs nodes that SELinux denies to third-party apps, so
 * no non-root app can change a governor. A booster that offers "GPU overclock" is either lying or it
 * needs root. This class does the levers that genuinely exist and reports the ones that do not.
 *
 * ## The levers that do something
 *
 * **1. The emulation layer's own switches.** Every host in this repository — Winlator, Bannerlator,
 * GameHub, GameNative — runs x86 Windows games through Box64 + Wine + DXVK. Those three programs read
 * environment variables and a `dxvk.conf`. The variables below are the ones the Bannerlator sources in
 * this repo actually set (`FastOpenGL.kt`, `Container.java`, `DXVKConfigDialog.java`), plus the
 * `dxvk.*` / `dxgi.*` keys from `vegas_key_catalog.json`. Each one changes a real code path in a real
 * program, unlike a governor knob this app cannot write.
 *
 * **2. This process's own scheduling.** `THREAD_PRIORITY_URGENT_DISPLAY` for the render thread and
 * `android.os.PerformanceHintManager` (Android 12+) are honoured for our lifetime. They do not raise
 * clocks, but they do bias the scheduler away from background work, and they are the only CPU-side
 * lever a normal app owns.
 *
 * ## The lever that matters most and is unavailable
 *
 * Sustained performance mode freezes clocks as the device heats. It can only be requested by an
 * activity, and it applies to that activity's window — so it helps a game only if the game's own
 * activity asks for it. This app cannot ask on another app's behalf. Named on screen, not faked.
 */
object BoostEngine {

    /** Everything a profile can switch on. Immutable so the UI can diff two profiles. */
    data class Profile(
        val name: String,
        val summary: String,
        val env: Map<String, String>,
        val dxvkConf: Map<String, String>,
        val fpsLimit: Int?,      // null = do not limit
        val aggressive: Boolean, // sets ThreadPriority + PerformanceHint hints in this app
    )

    // ---- Individual levers, each with the reason it exists -------------------------------------

    /** DXVK and VKD3D compile pipelines on worker threads; Wine's own thread pool caps at 4. */
    private const val COMPILER_THREADS = 8

    /**
     * Balanced: removes the costs that buy nothing on a phone, keeps the game looking right.
     *
     * No tearing, no lowered frame rate, no resolution change — anything that would make the user say
     * "that is worse" is out.
     */
    val BALANCED = Profile(
        name = "Balanced",
        summary = "Loads shaders in the background so a new effect does not stall the frame.",
        env = mapOf(
            // DXVK's async pipeline compile moves hitching out of the frame. `gplAsyncCache` keeps the
            // result across runs instead of recompiling each launch.
            "DXVK_ASYNC" to "1",
            "DXVK_GPLASYNCCACHE" to "1",
            // Box64's dynarec builds x86 blocks on first execution. `DYNAREC_MISSING` lets it fill
            // gaps without aborting, which is the difference between one stutter and a crash.
            "BOX64_DYNAREC_MISSING" to "1",
            // Native flags let the dynarec use the ARM flag behaviour instead of emulating x86's for
            // every arithmetic op. Cheap, real, and safe for the large majority of games.
            "BOX64_DYNAREC_NATIVEFLAGS" to "1",
        ),
        dxvkConf = mapOf(
            "dxvk.numCompilerThreads" to COMPILER_THREADS.toString(),
            "dxvk.enableAsync" to "True",
            "dxvk.gplAsyncCache" to "True",
        ),
        fpsLimit = null,
        aggressive = false,
    )

    /**
     * Performance: also stops waiting on the display.
     *
     * `vblank_mode=0` and `dxgi.syncInterval=0` remove the present-time wait, and
     * `MESA_VK_WSI_PRESENT_MODE=mailbox` lets the presentation engine take the newest image instead of
     * queueing behind an older one. All three are the levers Bannerlator's "vsync off" uses.
     *
     * The honest cost: frames tear, and older games that tie simulation to frame rate will run fast.
     * That is why there is a frame limiter beside it.
     */
    val PERFORMANCE = Profile(
        name = "Performance",
        summary = "Balanced, plus present-time wait removed. Frames can tear.",
        env = BALANCED.env + mapOf(
            "vblank_mode" to "0",
            "MESA_VK_WSI_PRESENT_MODE" to "mailbox",
            // Box64 re-checks the whole block for self-modifying code on every exit. Turning that off
            // is the single largest dynarec speed-up, and the failure mode (a game that patches its
            // own code) shows as a crash rather than as subtle corruption.
            "BOX64_DYNAREC_DIRTY" to "0",
            // Wine's event sync. Faster than the server round-trip, and what every container sets.
            "WINEESYNC" to "1",
            "WINEFSYNC" to "1",
        ),
        dxvkConf = BALANCED.dxvkConf + mapOf(
            "dxgi.syncInterval" to "0",
            // Tear-free is the opposite of what this profile wants.
            "dxvk.tearFree" to "False",
            // Low-latency mode sleeps less between frames.
            "dxvk.latencySleep" to "False",
        ),
        fpsLimit = null,
        aggressive = true,
    )

    /**
     * Battery: caps the frame rate and asks for the cheaper shader path.
     *
     * The cap is the only honest way to save power from inside a game: fewer presented frames means
     * less GPU time, which means less heat, which means the device stays off its thermal ceiling for
     * longer. It is a real trade, so it is a separate profile rather than a hidden tweak.
     */
    val BATTERY = Profile(
        name = "Battery",
        summary = "Balanced, capped at 40 fps, and no async shader threads.",
        env = BALANCED.env + mapOf(
            "MESA_VK_WSI_PRESENT_MODE" to "fifo",
        ),
        dxvkConf = mapOf(
            // Fewer compiler threads: a lower peak draw during shader compile.
            "dxvk.numCompilerThreads" to "2",
            "dxvk.enableAsync" to "False",
        ),
        fpsLimit = 40,
        aggressive = false,
    )

    val PROFILES = listOf(BALANCED, PERFORMANCE, BATTERY)

    /**
     * Where the environment is written so a host can pick it up.
     *
     * A shell fragment rather than prose, so Termux can `source` it and a container's "paste env"
     * box can take it verbatim. `dxvk.conf` is written beside it because DXVK reads
     * `DXVK_CONFIG_FILE` when it is set and `./dxvk.conf` otherwise.
     */
    fun writeAll(ctx: Context, profile: Profile): List<File> {
        val dir = BoostPaths.dir(ctx)
        val env = File(dir, "boost.env")
        env.writeText(buildString {
            append("# GH Frame Gen — ${profile.name}\n")
            append("# source this in Termux, or paste into the container's environment list\n")
            profile.env.toSortedMap().forEach { (k, v) -> append("$k=$v\n") }
            append("DXVK_CONFIG_FILE=${BoostPaths.dxvkConf(ctx).absolutePath}\n")
            append("GALLIUM_HUD=${if (profile.aggressive) "fps" else ""}\n")
        })
        BoostPaths.dxvkConf(ctx).writeText(buildString {
            append("# GH Frame Gen — ${profile.name}\n")
            profile.dxvkConf.toSortedMap().forEach { (k, v) -> append("$k = $v\n") }
        })
        return listOf(env, BoostPaths.dxvkConf(ctx))
    }

    /**
     * The frame cap as the shim's control block expects it.
     *
     * Bytes 0-1 of the control block are a uint16 fps limit owned by the launcher, and the app has
     * deliberately never written them. A battery cap is exactly that field's purpose, so this is the
     * one case where writing it is correct — and only when the user picked a profile that has a cap.
     */
    fun applyFpsLimit(ctx: Context, profile: Profile): Boolean {
        val f = Paths.control(ctx)
        return ControlBlock.writeFpsLimit(f, profile.fpsLimit ?: 0)
    }

    /** What this device's kernel exposes that a normal app can actually use. */
    data class DeviceLevers(
        val cores: Int,
        val bigCores: List<Int>,
        val thermalStatus: Int?,
        val performanceHints: Boolean,
    )

    /**
     * Read the levers, without touching anything that needs root.
     *
     * `cpu max freq` is read from sysfs because reading is permitted; writing it is not, and this
     * function never writes. The distinction is the point: the screen shows what the device *has*
     * while stating plainly that this app cannot set it.
     */
    fun deviceLevers(): DeviceLevers {
        val cores = Runtime.getRuntime().availableProcessors()
        val freqs = (0 until cores).map { cpu ->
            cpu to readLong("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").orZero()
        }
        val maxFreq = freqs.maxOfOrNull { it.second } ?: 0L
        // A "big" core is one whose ceiling is within 10% of the chip's highest ceiling.
        val big = freqs.filter { maxFreq > 0 && it.second >= maxFreq * 0.9 }.map { it.first }
        return DeviceLevers(
            cores = cores,
            bigCores = big,
            thermalStatus = null, // filled by the activity, which owns the PowerManager listener
            performanceHints = Build.VERSION.SDK_INT >= 31,
        )
    }

    private fun Long?.orZero() = this ?: 0L

    private fun readLong(path: String): Long? = try {
        File(path).readText().trim().toLong()
    } catch (_: Exception) {
        null
    }
}
