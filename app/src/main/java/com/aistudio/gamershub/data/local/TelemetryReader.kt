package com.aistudio.gamershub.data.local

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import com.aistudio.gamershub.data.model.HardwareTelemetry
import com.aistudio.gamershub.data.model.RealFrameStats
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TelemetryReader(private val context: Context) {
    private var prevCpuTotal = 0L
    private var prevCpuIdle = 0L
    private var prevProcCpuMs = 0L
    private var prevWallMs = 0L

    private val cachedSocName: String by lazy { detectSocName() }
    private val cachedGpuName: String by lazy { detectGpuModel() }
    private val cachedMaxCoreFreqsKhz: List<Long> by lazy {
        (0 until 8).map { core ->
            readFirstLine("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq")?.toLongOrNull()
                ?: readFirstLine("/sys/devices/system/cpu/cpu$core/cpufreq/scaling_max_freq")?.toLongOrNull()
                ?: 0L
        }
    }
    private val timeFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun sample(
        dualBatteryFix: Boolean = false,
        frameStats: RealFrameStats? = null
    ): HardwareTelemetry {
        val (batPct, batWatts, batTemp, isCharging) = readBattery(dualBatteryFix)
        val coreFreqs = (0 until 8).map { readCoreFreqMhz(it) }
        val cpuUsage = readCpuUsage(coreFreqs, frameStats)
        val thermalCpu = readThermalTemp(listOf("cpu", "tsens", "soc", "ap", "skin"))
        val cpuTemp = if (thermalCpu > 0) thermalCpu else batTemp
        val gpuUsage = readGpuUsage(frameStats)
        val thermalGpu = readThermalTemp(listOf("gpu", "kgsl", "mali", "g3d"))
        val gpuClock = readGpuClockMhz()
        val (ramPct, ramUsedGb, ramTotalGb, swapUsedGb, swapTotalGb) = readMemoryAndSwap()
        val thermalLabel = readThermalStatusLabel()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val glEs = am?.deviceConfigurationInfo?.glEsVersion ?: "3.2"
        val hasVk = context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        val apiLabel = if (hasVk) "Vulkan • GLES $glEs" else "GLES $glEs"

        return HardwareTelemetry(
            cpuUsagePct = cpuUsage,
            cpuTempC = cpuTemp,
            gpuUsagePct = gpuUsage,
            gpuTempC = if (thermalGpu > 0) thermalGpu else cpuTemp,
            gpuClockMhz = gpuClock,
            gpuModel = cachedGpuName,
            graphicsApiLabel = apiLabel,
            gpuFrameMs = frameStats?.gpuFrameMs ?: 0f,
            totalFrameMs = frameStats?.avgFrameMs ?: 0f,
            thermalStatusLabel = thermalLabel,
            ramUsedPct = ramPct,
            ramUsedGb = ramUsedGb,
            ramTotalGb = ramTotalGb,
            swapUsedGb = swapUsedGb,
            swapTotalGb = swapTotalGb,
            coreFreqsMhz = coreFreqs,
            batteryWatts = batWatts,
            batteryTempC = batTemp,
            batteryPct = batPct,
            isCharging = isCharging,
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            socName = cachedSocName,
            timeLabel = timeFormatter.format(Date())
        )
    }

    private fun readCpuUsage(coreFreqsMhz: List<Int>, frameStats: RealFrameStats?): Int {
        // 1. Direct kernel /proc/stat when accessible
        readFirstLine("/proc/stat")?.let { line ->
            if (line.startsWith("cpu ")) {
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size >= 5) {
                    val user = parts[1].toLongOrNull() ?: 0L
                    val nice = parts[2].toLongOrNull() ?: 0L
                    val system = parts[3].toLongOrNull() ?: 0L
                    val idle = parts[4].toLongOrNull() ?: 0L
                    val iowait = parts.getOrNull(5)?.toLongOrNull() ?: 0L
                    val irq = parts.getOrNull(6)?.toLongOrNull() ?: 0L
                    val softirq = parts.getOrNull(7)?.toLongOrNull() ?: 0L
                    val total = user + nice + system + idle + iowait + irq + softirq
                    val idleAll = idle + iowait
                    val result = if (prevCpuTotal > 0L && total > prevCpuTotal) {
                        val dt = total - prevCpuTotal
                        val di = idleAll - prevCpuIdle
                        ((100L * (dt - di)) / dt).toInt().coerceIn(0, 100)
                    } else {
                        -1
                    }
                    prevCpuTotal = total
                    prevCpuIdle = idleAll
                    if (result >= 0) return result
                }
            }
        }

        // 2. Kernel /proc/loadavg normalized by core count
        readFirstLine("/proc/loadavg")?.let { avgLine ->
            val load1 = avgLine.split(Regex("\\s+")).firstOrNull()?.toFloatOrNull()
            if (load1 != null) {
                val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                return ((load1 / cores) * 100f).toInt().coerceIn(1, 100)
            }
        }

        // 3. Hardware DVFS frequency scaling ratio across online cores (world-readable on most Android devices)
        var sumRatio = 0f
        var validCores = 0
        for (i in coreFreqsMhz.indices) {
            val curKhz = coreFreqsMhz[i] * 1000L
            val maxKhz = cachedMaxCoreFreqsKhz.getOrElse(i) { 0L }
            if (curKhz > 0L && maxKhz > 0L) {
                sumRatio += (curKhz.toFloat() / maxKhz.toFloat()).coerceIn(0f, 1f)
                validCores++
            }
        }
        if (validCores > 0) {
            return ((sumRatio / validCores) * 100f).toInt().coerceIn(1, 100)
        }

        // 4. Unprivileged Process.getElapsedCpuTime() + active UI/Render CPU frame duty cycle
        val nowWall = SystemClock.elapsedRealtime()
        val nowCpu = Process.getElapsedCpuTime()
        val procPct = if (prevWallMs > 0L && nowWall > prevWallMs) {
            val dWall = (nowWall - prevWallMs).coerceAtLeast(1L)
            val dCpu = (nowCpu - prevProcCpuMs).coerceAtLeast(0L)
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            ((dCpu * 100L) / (dWall * cores)).toInt().coerceIn(0, 100)
        } else {
            0
        }
        prevWallMs = nowWall
        prevProcCpuMs = nowCpu
        val frameCpu = frameStats?.cpuFramePct ?: 0
        return maxOf(procPct, frameCpu).coerceIn(0, 100)
    }

    private fun readGpuUsage(frameStats: RealFrameStats?): Int {
        readFirstLine("/sys/class/kgsl/kgsl-3d0/gpubusy")?.let { raw ->
            val p = raw.trim().split(Regex("\\s+"))
            if (p.size >= 2) {
                val busy = p[0].toLongOrNull() ?: 0L
                val total = p[1].toLongOrNull() ?: 0L
                if (total > 0L) return ((100L * busy) / total).toInt().coerceIn(0, 100)
            }
        }
        readFirstLine("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage")?.let { raw ->
            raw.replace(Regex("[^0-9]"), "").toIntOrNull()?.let { return it.coerceIn(0, 100) }
        }
        readFirstLine("/sys/class/misc/mali0/device/utilisation")?.let { raw ->
            raw.replace(Regex("[^0-9]"), "").toIntOrNull()?.let { return it.coerceIn(0, 100) }
        }
        // Check Adreno devfreq clock ratio if readable
        val curClk = readFirstLine("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq")?.toLongOrNull()
        val maxClk = readFirstLine("/sys/class/kgsl/kgsl-3d0/devfreq/max_freq")?.toLongOrNull()
        if (curClk != null && maxClk != null && maxClk > 0L) {
            return ((curClk * 100L) / maxClk).toInt().coerceIn(1, 100)
        }
        // Real Window.OnFrameMetricsAvailableListener GPU render+swap frame budget percentage
        val fmGpu = frameStats?.gpuPipelineLoadPct ?: 0
        if (fmGpu > 0) return fmGpu

        // Thermal headroom fallback on API 30+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val headroom = runCatching { pm?.getThermalHeadroom(0) }.getOrNull()
            if (headroom != null && !headroom.isNaN() && headroom > 0f) {
                return (headroom * 100f).toInt().coerceIn(1, 100)
            }
        }
        return 0
    }

    private fun readGpuClockMhz(): Int {
        readFirstLine("/sys/class/kgsl/kgsl-3d0/clock_mhz")?.toIntOrNull()?.let { return it }
        readFirstLine("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq")?.toLongOrNull()?.let {
            return (it / 1_000_000L).toInt()
        }
        readFirstLine("/sys/class/misc/mali0/device/devfreq/mali0/cur_freq")?.toLongOrNull()?.let {
            return (it / 1_000_000L).toInt()
        }
        return 0
    }

    private fun readCoreFreqMhz(core: Int): Int {
        val khz = readFirstLine("/sys/devices/system/cpu/cpu$core/cpufreq/scaling_cur_freq")?.toLongOrNull()
            ?: return 0
        return (khz / 1000L).toInt()
    }

    private fun readThermalTemp(keywords: List<String>): Int {
        for (zone in 0..50) {
            val type = readFirstLine("/sys/class/thermal/thermal_zone$zone/type")?.lowercase() ?: continue
            if (keywords.any { it in type }) {
                val raw = readFirstLine("/sys/class/thermal/thermal_zone$zone/temp")?.toIntOrNull() ?: continue
                val c = if (raw > 1000) raw / 1000 else raw
                if (c in 15..120) return c
            }
        }
        return 0
    }

    private fun readThermalStatusLabel(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            return when (runCatching { pm?.currentThermalStatus }.getOrNull()) {
                PowerManager.THERMAL_STATUS_NONE -> "Nominal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Throttling"
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Hot"
                else -> "Nominal"
            }
        }
        return "Nominal"
    }

    private data class MemTuple(
        val ramPct: Int,
        val ramUsedGb: Float,
        val ramTotalGb: Float,
        val swapUsedGb: Float,
        val swapTotalGb: Float
    )

    private fun readMemoryAndSwap(): MemTuple {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        var ramPct = 0
        var ramUsedGb = 0f
        var ramTotalGb = 0f
        if (am != null) {
            am.getMemoryInfo(mi)
            val total = mi.totalMem.coerceAtLeast(1L)
            val used = (total - mi.availMem).coerceAtLeast(0L)
            ramPct = ((100L * used) / total).toInt().coerceIn(0, 100)
            ramTotalGb = total / (1024f * 1024f * 1024f)
            ramUsedGb = used / (1024f * 1024f * 1024f)
        }
        var swapTotalKb = 0L
        var swapFreeKb = 0L
        runCatching {
            File("/proc/meminfo").forEachLine { line ->
                when {
                    line.startsWith("SwapTotal:") ->
                        swapTotalKb = line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: 0L
                    line.startsWith("SwapFree:") ->
                        swapFreeKb = line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: 0L
                }
            }
        }
        val swapTotalGb = swapTotalKb / (1024f * 1024f)
        val swapUsedGb = (swapTotalKb - swapFreeKb).coerceAtLeast(0L) / (1024f * 1024f)
        return MemTuple(ramPct, ramUsedGb, ramTotalGb, swapUsedGb, swapTotalGb)
    }

    private data class BatteryTuple(
        val pct: Int,
        val watts: Float,
        val tempC: Int,
        val charging: Boolean
    )

    private fun readBattery(dualBatteryFix: Boolean): BatteryTuple {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = if (level >= 0) (level * 100) / scale else 0
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenths / 10
        val voltageMvExtra = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val voltageMvSys = readFirstLine("/sys/class/power_supply/battery/voltage_now")
            ?.toLongOrNull()?.let { if (it > 100_000L) (it / 1000L).toInt() else it.toInt() } ?: 0
        val voltageMv = if (voltageMvExtra > 0) voltageMvExtra else voltageMvSys

        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val rawNow = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        val rawAvg = if (rawNow == 0 || rawNow == Int.MIN_VALUE) {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE) ?: 0
        } else 0
        val rawSys = if ((rawNow == 0 || rawNow == Int.MIN_VALUE) && (rawAvg == 0 || rawAvg == Int.MIN_VALUE)) {
            readFirstLine("/sys/class/power_supply/battery/current_now")?.toIntOrNull() ?: 0
        } else 0

        val chosenRaw = when {
            rawNow != 0 && rawNow != Int.MIN_VALUE -> rawNow
            rawAvg != 0 && rawAvg != Int.MIN_VALUE -> rawAvg
            else -> rawSys
        }
        val absCurrent = kotlin.math.abs(chosenRaw)
        val amps = when {
            absCurrent == 0 || chosenRaw == Int.MIN_VALUE -> 0f
            absCurrent < 15_000 -> absCurrent / 1_000f // reported in mA on some devices
            else -> absCurrent / 1_000_000f // standard µA
        }
        val rawWatts = if (voltageMv > 0 && amps > 0f) {
            amps * (voltageMv / 1000f)
        } else {
            0f
        }
        val watts = if (dualBatteryFix && rawWatts > 0f) rawWatts * 2f else rawWatts
        return BatteryTuple(pct, watts, tempC, isCharging)
    }

    private fun detectSocName(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val soc = Build.SOC_MODEL
            if (!soc.isNullOrBlank() && soc != Build.UNKNOWN) {
                return soc
            }
        }
        return Build.HARDWARE.ifBlank { Build.BOARD }.ifBlank { Build.MODEL }
    }

    private fun detectGpuModel(): String {
        val kgsl = readFirstLine("/sys/class/kgsl/kgsl-3d0/gpu_model")
        if (!kgsl.isNullOrBlank()) return kgsl
        val eglRenderer = queryEglRenderer()
        if (!eglRenderer.isNullOrBlank()) return eglRenderer
        return if ("qcom" in Build.HARDWARE.lowercase()) "Adreno Vulkan" else "${Build.HARDWARE} GPU"
    }

    private fun queryEglRenderer(): String? {
        return runCatching {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return null
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] == 0) {
                EGL14.eglTerminate(display)
                return null
            }
            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            val eglCtx = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            val surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfAttribs, 0)
            EGL14.eglMakeCurrent(display, surface, surface, eglCtx)
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER)?.trim()
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, eglCtx)
            EGL14.eglTerminate(display)
            renderer
        }.getOrNull()
    }

    private fun readFirstLine(path: String): String? {
        return runCatching {
            val f = File(path)
            if (!f.canRead()) return null
            f.bufferedReader().use { it.readLine()?.trim() }
        }.getOrNull()
    }
}
