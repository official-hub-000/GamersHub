package com.aistudio.gamershub.data.local

import android.app.Activity
import android.app.ActivityManager
import android.app.GameManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import com.aistudio.gamershub.data.model.FrameGenPreset
import com.aistudio.gamershub.data.model.ProcessEntryItem
import com.aistudio.gamershub.data.model.ThreadSnapshotItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

@Serializable
data class GsfgProfile(
    val packageName: String = GLOBAL_PACKAGE,
    val appName: String = "Global GSFG 1.1 Engine",
    val enabled: Boolean = true,
    val multiplier: Int = 2, // 2x, 3x, 4x
    val gpuPassthrough: Boolean = false,
    val targetFps: Int = 120,
    val flowScale: Float = 1.0f,
    val aiModel: Int = 1,
    val nativeRenderingMode: Boolean = true,
    val vramLimitMb: Int = 8192,
    val surfaceBgraFix: Boolean = false,
    val customDriverName: String = "System Vulkan",
    val preferredRefreshHz: Float = 120f,
    val sustainedPerformance: Boolean = true,
    val graphicsQualityTier: String = "Max Ultra",
    val lastPlayedAt: Long = 0L,
    val boostCount: Int = 0
) {
    companion object {
        const val GLOBAL_PACKAGE = "global_gsfg_1_1"
    }
}

data class GsfgBinarySnapshot(
    val controlPath: String,
    val icdJsonPath: String,
    val soPath: String,
    val soExists: Boolean,
    val soSizeBytes: Long,
    val controlExists: Boolean,
    val fpsLimit: Int,
    val enabled: Boolean,
    val nativeRenderingMode: Boolean,
    val flowScale: Float,
    val aiModel: Int,
    val multiplier: Int,
    val hexBytes: String
)

data class DeviceGraphicsCapabilities(
    val vulkanSupported: Boolean,
    val vulkanLevel: Int,
    val vulkanVersionLabel: String,
    val glEsVersion: String,
    val supportedRefreshRatesHz: List<Float>,
    val activeRefreshRateHz: Float,
    val sustainedPerfSupported: Boolean,
    val thermalHeadroom: Float?,
    val androidGameMode: String,
    val availableMemoryMb: Long,
    val totalMemoryMb: Long
)

data class InstalledGameApp(
    val packageName: String,
    val label: String,
    val isGameCategory: Boolean,
    val isPinned: Boolean,
    val isSystemApp: Boolean,
    val icon: Drawable?
)

data class BoostExecutionResult(
    val freedOrAvailableMb: Long,
    val totalMb: Long,
    val appliedRefreshHz: Float,
    val sustainedEnabled: Boolean,
    val rootApplied: Boolean,
    val rootMessage: String,
    val snapshot: GsfgBinarySnapshot
)

data class PrivilegeStatus(
    val hasRoot: Boolean,
    val hasShizuku: Boolean,
    val modeLabel: String
)

object GsfgEngine {
    private const val PREFS_NAME = "bh_gsfg_profiles"
    private const val PREFS_PINNED = "bh_pinned_android_games"
    private val json = Json { ignoreUnknownKeys = true }

    private val knownGameKeywords = listOf(
        "game", "pubg", "cod", "callofduty", "genshin", "honkai", "zenless", "starrail",
        "minecraft", "roblox", "fortnite", "brawl", "clash", "freefire", "mobilelegends",
        "wildrift", "valorant", "apex", "diablo", "warzone", "wuthering", "emulat",
        "dolphin", "ppsspp", "retroarch", "aethersx2", "nethersx2", "citra", "yuzu",
        "sudachi", "winlator", "horizon", "mobox", "drastic", "duckstation", "vita3k",
        "asphalt", "ark", "terraria", "stardew", "hades", "deadcells", "balatro", "unity"
    )

    fun ensureDeployed(ctx: Context): Boolean {
        return runCatching {
            val libDir = File(ctx.filesDir, "usr/lib").apply { mkdirs() }
            val soFile = File(libDir, "libGameScopeVK.so")
            if (!soFile.exists() || soFile.length() == 0L) {
                ctx.assets.open("bannerhub/libGameScopeVK.so").use { input ->
                    FileOutputStream(soFile).use { output -> input.copyTo(output) }
                }
            }
            val icdDir = File(ctx.filesDir, "usr/home/steamuser/.config/vulkan/icd.d").apply { mkdirs() }
            val icdFile = File(icdDir, "GameScopeVK_icd.json")
            icdFile.writeText(
                """
                {
                  "file_format_version": "1.0.0",
                  "ICD": {
                    "library_path": "${soFile.absolutePath}",
                    "api_version": "1.3.216"
                  }
                }
                """.trimIndent()
            )
            true
        }.getOrDefault(false)
    }

    fun writeControlBinary(ctx: Context, profile: GsfgProfile): GsfgBinarySnapshot {
        ensureDeployed(ctx)
        val etcDir = File(ctx.filesDir, "usr/etc").apply { mkdirs() }
        val controlFile = File(etcDir, "gamescope.control")
        runCatching {
            RandomAccessFile(controlFile, "rw").use { raf ->
                if (raf.length() < 10L) raf.setLength(10L)
                val buf = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, 10)
                buf.order(ByteOrder.LITTLE_ENDIAN)
                buf.putShort(0, profile.targetFps.coerceIn(0, 240).toShort())
                buf.put(2, if (profile.enabled) 1.toByte() else 0.toByte())
                buf.put(3, if (profile.nativeRenderingMode) 1.toByte() else 0.toByte())
                buf.putFloat(4, profile.flowScale.coerceIn(0.2f, 1.0f))
                buf.put(8, (profile.aiModel and 0x01).toByte())
                buf.put(9, profile.multiplier.coerceIn(2, 4).toByte())
                buf.force()
            }
        }
        return readControlSnapshot(ctx)
    }

    fun readControlSnapshot(ctx: Context): GsfgBinarySnapshot {
        val controlFile = File(ctx.filesDir, "usr/etc/gamescope.control")
        val icdFile = File(ctx.filesDir, "usr/home/steamuser/.config/vulkan/icd.d/GameScopeVK_icd.json")
        val soFile = File(ctx.filesDir, "usr/lib/libGameScopeVK.so")

        var fps = 0
        var enabled = false
        var nativeMode = false
        var flowScale = 0.5f
        var model = 0
        var mult = 2
        var hex = "Not written yet"

        if (controlFile.exists() && controlFile.length() >= 10L) {
            runCatching {
                val bytes = controlFile.readBytes().copyOf(10)
                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                fps = bb.getShort(0).toInt() and 0xFFFF
                enabled = bytes[2].toInt() != 0
                nativeMode = bytes[3].toInt() != 0
                flowScale = bb.getFloat(4)
                model = bytes[8].toInt() and 0xFF
                mult = bytes[9].toInt() and 0xFF
                hex = bytes.joinToString(" ") { "%02X".format(it) }
            }
        }

        return GsfgBinarySnapshot(
            controlPath = controlFile.absolutePath,
            icdJsonPath = icdFile.absolutePath,
            soPath = soFile.absolutePath,
            soExists = soFile.exists() && soFile.length() > 0L,
            soSizeBytes = if (soFile.exists()) soFile.length() else 0L,
            controlExists = controlFile.exists(),
            fpsLimit = fps,
            enabled = enabled,
            nativeRenderingMode = nativeMode,
            flowScale = flowScale,
            aiModel = model,
            multiplier = mult,
            hexBytes = hex
        )
    }

    fun saveProfile(ctx: Context, profile: GsfgProfile) {
        val sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit().putString(profile.packageName, json.encodeToString(profile)).apply()
    }

    fun loadProfile(ctx: Context, packageName: String, fallbackName: String): GsfgProfile {
        val sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(packageName, null)
        if (raw != null) {
            runCatching { return json.decodeFromString<GsfgProfile>(raw) }
        }
        return GsfgProfile(packageName = packageName, appName = fallbackName)
    }

    fun loadAllSavedProfiles(ctx: Context): Map<String, GsfgProfile> {
        val sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = mutableMapOf<String, GsfgProfile>()
        for ((key, value) in sp.all) {
            if (value is String) {
                runCatching { map[key] = json.decodeFromString<GsfgProfile>(value) }
            }
        }
        return map
    }

    fun getPinnedPackages(ctx: Context): Set<String> {
        val sp = ctx.getSharedPreferences(PREFS_PINNED, Context.MODE_PRIVATE)
        return sp.getStringSet("pinned", emptySet())?.toSet() ?: emptySet()
    }

    fun togglePinnedPackage(ctx: Context, packageName: String): Boolean {
        val sp = ctx.getSharedPreferences(PREFS_PINNED, Context.MODE_PRIVATE)
        val current = getPinnedPackages(ctx).toMutableSet()
        val added = if (current.contains(packageName)) {
            current.remove(packageName)
            false
        } else {
            current.add(packageName)
            true
        }
        sp.edit().putStringSet("pinned", current).commit()
        return added
    }

    fun applyPreset(profile: GsfgProfile, preset: FrameGenPreset): GsfgProfile {
        return profile.copy(
            enabled = preset.enabled,
            flowScale = preset.flowScale,
            aiModel = preset.model,
            targetFps = if (preset == FrameGenPreset.MAX || preset == FrameGenPreset.BOOST) 120 else profile.targetFps,
            graphicsQualityTier = when (preset) {
                FrameGenPreset.MAX -> "Max Ultra"
                FrameGenPreset.BOOST, FrameGenPreset.CLEAR -> "Native Ultra"
                FrameGenPreset.BALANCED, FrameGenPreset.FLOW -> "1080p Balanced"
                FrameGenPreset.ECO -> "720p Perf"
                FrameGenPreset.OFF -> "Native"
            }
        )
    }

    fun buildContainerEnvExport(ctx: Context, profile: GsfgProfile): String {
        val snap = readControlSnapshot(ctx)
        val driverLine = if (profile.customDriverName != "System Vulkan") {
            "GAMESCOPE_DRIVER_PATH=${ComponentManagerStorage.componentsDir(ctx).absolutePath}/${profile.customDriverName}"
        } else {
            "# Using system Vulkan ICD driver"
        }
        return buildString {
            appendLine("# GSFG 1.1 Launch Environment")
            appendLine("VK_ICD_FILENAMES=${snap.icdJsonPath}")
            appendLine("GAMESCOPE_CONTROL_PATH=${snap.controlPath}")
            appendLine("GAMESCOPE_DEVICE_MEMORY_LIMIT=${profile.vramLimitMb.toLong() * 1024L * 1024L}")
            if (profile.surfaceBgraFix) {
                appendLine("GAMESCOPE_SURFACE_USING_BGRA=1")
            }
            appendLine(driverLine)
        }.trim()
    }

    fun probeDeviceCapabilities(ctx: Context, display: Display?): DeviceGraphicsCapabilities {
        val pm = ctx.packageManager
        val vulkanSupported = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        val vulkanLevel = pm.systemAvailableFeatures
            .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL }?.version ?: 0
        val vulkanVerRaw = pm.systemAvailableFeatures
            .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }?.version ?: 0
        val vkMajor = (vulkanVerRaw shr 22) and 0x3FF
        val vkMinor = (vulkanVerRaw shr 12) and 0x3FF
        val vkPatch = vulkanVerRaw and 0xFFF
        val vulkanVersionLabel = if (vulkanVerRaw > 0) "$vkMajor.$vkMinor.$vkPatch" else if (vulkanSupported) "Supported" else "OpenGL ES"

        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val glEsVersion = am?.deviceConfigurationInfo?.glEsVersion ?: "3.2"
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)

        val rates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && display != null) {
            display.supportedModes.map { it.refreshRate }.distinct().sortedDescending()
        } else {
            listOf(display?.refreshRate ?: 60f)
        }
        val activeHz = display?.refreshRate ?: 60f

        val powerMgr = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val sustained = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            powerMgr?.isSustainedPerformanceModeSupported == true
        } else {
            false
        }
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { powerMgr?.getThermalHeadroom(0) }.getOrNull()?.takeIf { !it.isNaN() }
        } else {
            null
        }

        val gameMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val gm = ctx.getSystemService(GameManager::class.java)
            when (gm?.gameMode) {
                GameManager.GAME_MODE_PERFORMANCE -> "Performance"
                GameManager.GAME_MODE_BATTERY -> "Battery"
                GameManager.GAME_MODE_STANDARD -> "Standard"
                GameManager.GAME_MODE_CUSTOM -> "Custom"
                else -> "Standard"
            }
        } else {
            "Standard"
        }

        return DeviceGraphicsCapabilities(
            vulkanSupported = vulkanSupported,
            vulkanLevel = vulkanLevel,
            vulkanVersionLabel = vulkanVersionLabel,
            glEsVersion = glEsVersion,
            supportedRefreshRatesHz = rates.ifEmpty { listOf(60f) },
            activeRefreshRateHz = activeHz,
            sustainedPerfSupported = sustained,
            thermalHeadroom = headroom,
            androidGameMode = gameMode,
            availableMemoryMb = mi.availMem / (1024L * 1024L),
            totalMemoryMb = mi.totalMem / (1024L * 1024L)
        )
    }

    fun applyWindowBoostSettings(activity: Activity?, profile: GsfgProfile, hdrEnabled: Boolean = false): Float {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return profile.preferredRefreshHz
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager?.defaultDisplay
        }
        val matchingMode = display?.supportedModes?.minByOrNull { mode ->
            kotlin.math.abs(mode.refreshRate - profile.preferredRefreshHz)
        }
        val targetHz = matchingMode?.refreshRate ?: profile.preferredRefreshHz

        val applyOnMain = Runnable {
            if (activity.isFinishing || activity.isDestroyed) return@Runnable
            val window = activity.window ?: return@Runnable
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching { window.setSustainedPerformanceMode(profile.sustainedPerformance) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    window.colorMode = if (hdrEnabled) {
                        ActivityInfo.COLOR_MODE_HDR
                    } else {
                        ActivityInfo.COLOR_MODE_DEFAULT
                    }
                }
            }
            if (matchingMode != null) {
                runCatching {
                    val attrs = window.attributes
                    attrs.preferredDisplayModeId = matchingMode.modeId
                    window.attributes = attrs
                }
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyOnMain.run()
        } else {
            activity.runOnUiThread(applyOnMain)
        }
        return targetHz
    }

    fun probePrivilegeStatus(ctx: Context): PrivilegeStatus {
        val suPaths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su")
        val hasRoot = suPaths.any { File(it).exists() }
        val hasShizuku = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.packageManager.getPackageInfo("moe.shizuku.privileged.api", PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                ctx.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            }
            true
        }.getOrDefault(false)
        val label = when {
            hasRoot -> "Root (su) Available"
            hasShizuku -> "Shizuku Installed (Use ADB Guide)"
            else -> "Standard Sandbox (ADB Required for External Apps)"
        }
        return PrivilegeStatus(hasRoot = hasRoot, hasShizuku = hasShizuku, modeLabel = label)
    }

    fun downscaleFactorForTier(tier: String): Float = when (tier) {
        "720p Perf" -> 0.65f
        "1080p Balanced" -> 0.85f
        else -> 1.0f
    }

    fun buildAndroidInterventionCommands(profile: GsfgProfile): List<String> {
        val pkg = profile.packageName
        if (pkg == GsfgProfile.GLOBAL_PACKAGE || pkg.isBlank()) {
            val hz = profile.preferredRefreshHz.toInt().coerceAtLeast(60)
            return listOf(
                "settings put system peak_refresh_rate $hz.0",
                "settings put system min_refresh_rate $hz.0",
                "am kill-all"
            )
        }
        val downscale = downscaleFactorForTier(profile.graphicsQualityTier)
        val fps = if (profile.targetFps > 0) profile.targetFps else profile.preferredRefreshHz.toInt().coerceAtLeast(60)
        val hz = profile.preferredRefreshHz.toInt().coerceAtLeast(60)
        return buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add("cmd game set --mode performance --fps $fps --downscale $downscale $pkg")
            } else {
                add("device_config put game_overlay $pkg mode=2,downscaleFactor=$downscale,fps=$fps")
            }
            add("cmd game mode performance $pkg")
            add("settings put system peak_refresh_rate $hz.0")
            add("am kill-all")
        }
    }

    fun buildAdbOneLiner(profile: GsfgProfile): String {
        val cmds = buildAndroidInterventionCommands(profile).joinToString(" && ")
        return "adb shell \"$cmds\""
    }

    private fun tryRunRootInterventions(profile: GsfgProfile): Pair<Boolean, String> {
        val suPaths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su")
        val suBin = suPaths.firstOrNull { File(it).exists() } ?: return false to "No root binary"
        val script = buildAndroidInterventionCommands(profile).joinToString("; ")
        return runCatching {
            val proc = ProcessBuilder(suBin, "-c", script)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            val code = proc.waitFor()
            if (code == 0) {
                true to (out.ifEmpty { "Applied Android Game Mode & Refresh interventions via root" })
            } else {
                false to "Root denied or failed ($code): ${out.take(120)}"
            }
        }.getOrElse { false to (it.message ?: "Root execution error") }
    }

    fun performBoostAndPrepare(ctx: Context, activity: Activity?, profile: GsfgProfile): BoostExecutionResult {
        val snapshot = writeControlBinary(ctx, profile)
        val appliedHz = applyWindowBoostSettings(activity, profile)
        val (rootOk, rootMsg) = tryRunRootInterventions(profile)
        Runtime.getRuntime().gc()
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        return BoostExecutionResult(
            freedOrAvailableMb = mi.availMem / (1024L * 1024L),
            totalMb = mi.totalMem / (1024L * 1024L),
            appliedRefreshHz = appliedHz,
            sustainedEnabled = profile.sustainedPerformance,
            rootApplied = rootOk,
            rootMessage = rootMsg,
            snapshot = snapshot
        )
    }

    fun scanAllLaunchableApps(ctx: Context): List<InstalledGameApp> {
        val pm = ctx.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
        val selfPkg = ctx.packageName
        val pinned = getPinnedPackages(ctx)
        val seen = linkedMapOf<String, InstalledGameApp>()

        for (ri in resolved) {
            val ai = ri.activityInfo?.applicationInfo ?: continue
            val pkg = ai.packageName
            if (pkg == selfPkg || seen.containsKey(pkg)) continue
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

            val isCategoryGame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ai.category == ApplicationInfo.CATEGORY_GAME
            } else {
                false
            }
            @Suppress("DEPRECATION")
            val isLegacyGame = (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            val lowerPkgAndLabel = "${pkg.lowercase()} ${label.lowercase()}"
            val matchesGameName = !isSystem && knownGameKeywords.any { it in lowerPkgAndLabel }
            val isGame = isCategoryGame || isLegacyGame || matchesGameName
            val icon = runCatching { ri.loadIcon(pm) }.getOrNull()

            seen[pkg] = InstalledGameApp(
                packageName = pkg,
                label = label,
                isGameCategory = isGame,
                isPinned = pkg in pinned,
                isSystemApp = isSystem,
                icon = icon
            )
        }

        return seen.values.sortedWith(
            compareByDescending<InstalledGameApp> { it.isPinned }
                .thenByDescending { it.isGameCategory }
                .thenBy { it.isSystemApp }
                .thenBy { it.label.lowercase() }
        )
    }

    fun scanInstalledApps(ctx: Context, includeAllApps: Boolean): List<InstalledGameApp> {
        val all = scanAllLaunchableApps(ctx)
        if (includeAllApps) return all
        val gamesAndPinned = all.filter { it.isGameCategory || it.isPinned }
        if (gamesAndPinned.isNotEmpty()) return gamesAndPinned
        // If no CATEGORY_GAME apps exist on device, surface non-system user apps automatically
        return all.filter { !it.isSystemApp }
    }

    // ── Process Manager (Threads, Stacks, Background RAM Cleanup) ────────────
    fun listActiveThreads(): List<ThreadSnapshotItem> {
        return runCatching {
            Thread.getAllStackTraces().entries
                .sortedWith(compareBy<Map.Entry<Thread, Array<StackTraceElement>>> {
                    it.key.state != Thread.State.RUNNABLE
                }.thenBy { it.key.name })
                .map { (thread, trace) ->
                    ThreadSnapshotItem(
                        id = thread.id,
                        name = thread.name,
                        state = thread.state.name,
                        priority = thread.priority,
                        isDaemon = thread.isDaemon,
                        stackLines = trace.take(12).map { el -> "${el.className.substringAfterLast('.')}.${el.methodName}:${el.lineNumber}" }
                    )
                }
        }.getOrDefault(emptyList())
    }

    fun listRunningProcesses(ctx: Context): List<ProcessEntryItem> {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return emptyList()
        val pm = ctx.packageManager
        val selfPkg = ctx.packageName
        val results = mutableListOf<ProcessEntryItem>()
        val running = runCatching { am.runningAppProcesses }.getOrNull().orEmpty()
        val seen = mutableSetOf<String>()

        for (proc in running) {
            val pkg = proc.pkgList?.firstOrNull() ?: proc.processName
            seen.add(pkg)
            val memKb = runCatching {
                am.getProcessMemoryInfo(intArrayOf(proc.pid)).firstOrNull()?.totalPss ?: 0
            }.getOrDefault(0)
            val label = runCatching {
                val ai = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(ai).toString()
            }.getOrDefault(proc.processName)
            val impLabel = when (proc.importance) {
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "Foreground"
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "Service"
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "Visible"
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "Cached"
                else -> "Background"
            }
            results.add(
                ProcessEntryItem(
                    packageName = pkg,
                    label = label,
                    pid = proc.pid,
                    memoryMb = (memKb / 1024).coerceAtLeast(1),
                    importanceLabel = impLabel,
                    isBackgroundKillable = pkg != selfPkg && proc.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                )
            )
        }

        // Also include recently active / user-installed apps that can be trimmed via killBackgroundProcesses
        val launchable = scanAllLaunchableApps(ctx).filter { !it.isSystemApp && it.packageName !in seen }
        for (app in launchable.take(20)) {
            results.add(
                ProcessEntryItem(
                    packageName = app.packageName,
                    label = app.label,
                    pid = 0,
                    memoryMb = 0,
                    importanceLabel = "Standby",
                    isBackgroundKillable = true
                )
            )
        }

        return results.sortedWith(
            compareByDescending<ProcessEntryItem> { it.pid > 0 }
                .thenByDescending { it.memoryMb }
                .thenBy { it.label.lowercase() }
        )
    }

    fun endBackgroundProcess(ctx: Context, packageName: String): Long {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0L
        val before = ActivityManager.MemoryInfo()
        am.getMemoryInfo(before)
        runCatching { am.killBackgroundProcesses(packageName) }
        Runtime.getRuntime().gc()
        val after = ActivityManager.MemoryInfo()
        am.getMemoryInfo(after)
        return ((after.availMem - before.availMem) / (1024L * 1024L)).coerceAtLeast(0L)
    }
}
