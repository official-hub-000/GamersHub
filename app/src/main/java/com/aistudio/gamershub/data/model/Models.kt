package com.aistudio.gamershub.data.model

import kotlinx.serialization.Serializable

enum class StoreType(val label: String) {
    GOG("GOG"),
    EPIC("Epic"),
    AMAZON("Amazon")
}

@Serializable
data class StoreGame(
    val id: String,
    val store: StoreType,
    val title: String,
    val imageUrl: String = "",
    val heroUrl: String = "",
    val description: String = "",
    val developer: String = "",
    val publisher: String = "",
    val category: String = "",
    val releaseDate: String = "",
    val rating: Int = 0,
    val generation: Int = 2,
    val namespace: String = "",
    val catalogItemId: String = "",
    val appName: String = "",
    val entitlementId: String = "",
    val productSku: String = "",
    val installDir: String = "",
    val exePath: String = "",
    val cloudSaveDir: String = "",
    val installedVersion: String = "",
    val isDlc: Boolean = false,
    val isPartial: Boolean = false,
    val eosSdkDetected: Boolean = false,
    val estimatedSizeBytes: Long = 0L
) {
    val dlKey: String
        get() = when (store) {
            StoreType.GOG -> "gog_$id"
            StoreType.EPIC -> "epic_${appName.ifEmpty { id }}"
            StoreType.AMAZON -> "amazon_$id"
        }

    val isInstalled: Boolean
        get() = installDir.isNotEmpty() && !isPartial
}

data class FreeGamePromo(
    val id: String,
    val title: String,
    val seller: String,
    val description: String,
    val imageUrl: String,
    val storeUrl: String,
    val isFreeNow: Boolean,
    val dateWindowLabel: String,
    val originalPrice: String
)

enum class ComponentCategory(val badge: String) {
    DXVK("DXVK"),
    VKD3D("VKD3D"),
    BOX64("Box64"),
    FEXCORE("FEXCore"),
    GPU_DRIVER("GPU Driver"),
    OTHER("Component")
}

data class ComponentEntry(
    val name: String,
    val path: String,
    val category: ComponentCategory,
    val sizeBytes: Long,
    val fileCount: Int,
    val hasBackup: Boolean,
    val isBannerHubManaged: Boolean
)

data class RemoteRepo(
    val id: String,
    val name: String,
    val subtitle: String,
    val url: String,
    val kind: RepoKind
)

enum class RepoKind {
    ARIHANY_WCP,
    BANNER_NIGHTLIES,
    GPU_DRIVERS
}

data class RemoteAsset(
    val name: String,
    val category: String,
    val version: String,
    val downloadUrl: String,
    val notes: String,
    val repoId: String,
    val isDownloaded: Boolean = false
)

@Serializable
data class CommunityGameSummary(
    val gameFolder: String,
    val displayName: String,
    val configCount: Int
)

@Serializable
data class CommunityConfigItem(
    val filename: String,
    val sha: String,
    val device: String,
    val soc: String,
    val date: String,
    val votes: Int,
    val downloads: Int,
    val gameFolder: String,
    val ageDays: Int = 0
)

@Serializable
data class ConfigComment(
    val device: String,
    val date: String,
    val text: String
)

@Serializable
data class ConfigComponentRef(
    val name: String,
    val url: String,
    val type: String
)

data class ParsedConfigPackage(
    val appSource: String,
    val device: String,
    val soc: String,
    val bhVersion: String,
    val uploadToken: String,
    val settings: Map<String, String>,
    val components: List<ConfigComponentRef>,
    val rawJson: String
)

data class MyUploadedConfig(
    val game: String,
    val filename: String,
    val sha: String,
    val uploadToken: String,
    val uploadedAt: String
)

enum class FrameGenPreset(
    val label: String,
    val title: String,
    val enabled: Boolean,
    val flowScale: Float,
    val model: Int,
    val summary: String
) {
    OFF("Off", "Off", false, 0.5f, 0, "Native frames only"),
    ECO("Eco", "Eco mode", true, 0.25f, 0, "Lowest GPU overhead (25% optical flow)"),
    FLOW("Flow", "Flow mode", true, 0.50f, 0, "Smooth motion cadence (50% optical flow)"),
    BALANCED("Bal", "Balanced mode", true, 0.75f, 0, "Balanced quality & smoothness (75% flow)"),
    BOOST("Boost", "Boost mode", true, 1.0f, 0, "High precision motion flow (100% flow)"),
    CLEAR("Clear", "Clear UI mode", true, 0.50f, 1, "Sharp UI-preserving AI model"),
    MAX("Max", "Extreme mode", true, 1.0f, 1, "Highest quality preset with the highest motion clarity")
}

@Serializable
enum class OverlayCorner(val label: String) {
    TOP_LEFT("Top-Left"),
    TOP_RIGHT("Top-Right"),
    BOTTOM_LEFT("Bottom-Left"),
    BOTTOM_RIGHT("Bottom-Right")
}

@Serializable
data class GraphicsEnhancementConfig(
    val hdrEnabled: Boolean = true,
    val hdrLevel: Int = 5, // 1..5
    val crtEnabled: Boolean = false,
    val superResolution: Boolean = true,
    val sharpnessLevel: Int = 5 // 0..5 -> 0%..100%
) {
    val sharpnessPct: Int get() = (sharpnessLevel.coerceIn(0, 5)) * 20
}

@Serializable
data class HudDetailedConfig(
    val overlayEnabled: Boolean = true,
    val showBeforeAfter: Boolean = true,
    val corner: OverlayCorner = OverlayCorner.TOP_LEFT,
    val showGpuModel: Boolean = true,
    val showEngineName: Boolean = true,
    val showCpuUsage: Boolean = true,
    val showGpuUsage: Boolean = true,
    val showPower: Boolean = true,
    val showFrameRate: Boolean = true,
    val showFrameGraph: Boolean = true,
    val showMemoryUsage: Boolean = true,
    val showCpu: Boolean = true,
    val showBattery: Boolean = true,
    val dualBatteryPowerFix: Boolean = false,
    val opacityPct: Int = 80,
    val colorLevel: Int = 1, // 0=Soft, 1=Mid, 2=Vivid
    val outlineLevel: Int = 1, // 0=Off, 1=Soft, 2=Strong
    val scalePct: Int = 99, // 50..150
    val skin: Int = 0, // 0=Classic, 1=Neon, 2=Mono
    val verticalHud: Boolean = false
)

data class ThreadSnapshotItem(
    val id: Long,
    val name: String,
    val state: String,
    val priority: Int,
    val isDaemon: Boolean,
    val stackLines: List<String>
)

data class ProcessEntryItem(
    val packageName: String,
    val label: String,
    val pid: Int,
    val memoryMb: Int,
    val importanceLabel: String,
    val isBackgroundKillable: Boolean
)

enum class VibrationMode(val label: String, val code: Int) {
    DISABLED("Off", 0),
    CONTROLLER_TO_PHONE("Controller -> Phone", 1),
    PHONE_HAPTICS("Ambient Haptics", 2),
    DUAL_RUMBLE("Dual Channel", 3)
}

enum class AudioMode(val label: String, val code: Int, val description: String) {
    LOW_LATENCY("Low Latency (AAudio)", 0, "Fastest gaming audio output"),
    RECORDING_COMPAT("PulseAudio Record-Safe", 1, "Compatible with screen recording & voice calls")
}

@Serializable
data class PerGameConfig(
    val gameId: String = "default_profile",
    val gameName: String = "Default Profile",
    val vramLimitMb: Int = 4096,
    val cpuAffinityMask: Int = 0xFF, // 8 cores bitmask
    val cpuTranslator: Int = 2, // 0=Wine, 1=Box64, 2=FEXCore
    val fpsLimit: Int = 60,
    val dxvkAsync: Boolean = true,
    val esync: Boolean = true,
    val frameGenEnabled: Boolean = false,
    val frameGenFlowScale: Float = 0.5f,
    val frameGenModel: Int = 0,
    val vibrationMode: Int = 1,
    val vibrationIntensity: Int = 80,
    val audioMode: Int = 0,
    val rtsTouchEnabled: Boolean = false
)

data class RealFrameStats(
    val currentFps: Float = 0f,
    val avgFrameMs: Float = 0f,
    val gpuFrameMs: Float = 0f,
    val gpuPipelineLoadPct: Int = 0,
    val cpuFramePct: Int = 0,
    val displayRefreshHz: Float = 60f,
    val jankFrames: Int = 0,
    val totalFrames: Int = 0,
    val fpsHistory: List<Float> = emptyList()
)

data class TelemetryBaselineSnapshot(
    val fps: Int = 0,
    val frameMs: Float = 0f,
    val refreshHz: Float = 60f,
    val availMemoryMb: Long = 0L,
    val cpuUsagePct: Int = 0,
    val gpuUsagePct: Int = 0,
    val graphicsLabel: String = "SDR • Raw"
)

data class HardwareTelemetry(
    val cpuUsagePct: Int = 0,
    val cpuTempC: Int = 0,
    val gpuUsagePct: Int = 0,
    val gpuTempC: Int = 0,
    val gpuClockMhz: Int = 0,
    val gpuModel: String = "Adreno / Vulkan",
    val graphicsApiLabel: String = "OpenGL ES 3.2",
    val gpuFrameMs: Float = 0f,
    val totalFrameMs: Float = 0f,
    val thermalStatusLabel: String = "Nominal",
    val ramUsedPct: Int = 0,
    val ramUsedGb: Float = 0f,
    val ramTotalGb: Float = 0f,
    val swapUsedGb: Float = 0f,
    val swapTotalGb: Float = 0f,
    val coreFreqsMhz: List<Int> = List(8) { 0 },
    val batteryWatts: Float = 0f,
    val batteryTempC: Int = 0,
    val batteryPct: Int = 0,
    val isCharging: Boolean = false,
    val deviceName: String = "",
    val socName: String = "",
    val timeLabel: String = "--:--"
)

enum class DownloadStatus {
    ACTIVE,
    COMPLETED,
    ERROR,
    CANCELLED
}

data class DownloadTaskState(
    val id: String,
    val title: String,
    val badge: String,
    val progressPct: Int,
    val message: String,
    val status: DownloadStatus,
    val destinationPath: String = ""
)

data class VoiceRoomState(
    val nickname: String = "",
    val isNickClaimed: Boolean = false,
    val roomCode: String = "",
    val clientId: String = "",
    val statusMessage: String = "",
    val inCall: Boolean = false,
    val muted: Boolean = false,
    val activeRoomUrl: String = ""
)
