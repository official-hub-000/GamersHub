package com.aistudio.gamershub.ui

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Display
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aistudio.gamershub.MainActivity
import com.aistudio.gamershub.R
import com.aistudio.gamershub.data.local.ComponentManagerStorage
import com.aistudio.gamershub.data.local.DeviceGraphicsCapabilities
import com.aistudio.gamershub.data.local.GsfgBinarySnapshot
import com.aistudio.gamershub.data.local.GsfgEngine
import com.aistudio.gamershub.data.local.GsfgProfile
import com.aistudio.gamershub.data.local.InstalledGameApp
import com.aistudio.gamershub.data.local.PrefsStore
import com.aistudio.gamershub.data.local.PrivilegeStatus
import com.aistudio.gamershub.data.local.RealFrameMonitor
import com.aistudio.gamershub.data.local.TelemetryReader
import com.aistudio.gamershub.data.model.CommunityConfigItem
import com.aistudio.gamershub.data.model.CommunityGameSummary
import com.aistudio.gamershub.data.model.ComponentEntry
import com.aistudio.gamershub.data.model.ConfigComment
import com.aistudio.gamershub.data.model.DownloadTaskState
import com.aistudio.gamershub.data.model.FrameGenPreset
import com.aistudio.gamershub.data.model.FreeGamePromo
import com.aistudio.gamershub.data.model.GraphicsEnhancementConfig
import com.aistudio.gamershub.data.model.HardwareTelemetry
import com.aistudio.gamershub.data.model.HudDetailedConfig
import com.aistudio.gamershub.data.model.MyUploadedConfig
import com.aistudio.gamershub.data.model.OverlayCorner
import com.aistudio.gamershub.data.model.ParsedConfigPackage
import com.aistudio.gamershub.data.model.PerGameConfig
import com.aistudio.gamershub.data.model.ProcessEntryItem
import com.aistudio.gamershub.data.model.RealFrameStats
import com.aistudio.gamershub.data.model.RemoteAsset
import com.aistudio.gamershub.data.model.RemoteRepo
import com.aistudio.gamershub.data.model.StoreGame
import com.aistudio.gamershub.data.model.StoreType
import com.aistudio.gamershub.data.model.TelemetryBaselineSnapshot
import com.aistudio.gamershub.data.model.ThreadSnapshotItem
import com.aistudio.gamershub.data.model.VoiceRoomState
import com.aistudio.gamershub.data.network.CommunityConfigsClient
import com.aistudio.gamershub.data.network.ComponentReposClient
import com.aistudio.gamershub.data.network.EpicFreeGamesClient
import com.aistudio.gamershub.data.network.StoreClients
import com.aistudio.gamershub.data.network.VoiceSignalingClient
import com.aistudio.gamershub.service.BhDownloadService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class BoostOverlayState(
    val active: Boolean = false,
    val appName: String = "",
    val progress: Float = 0f,
    val stageLabel: String = ""
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class ConfigDetailState(
    val item: CommunityConfigItem,
    val parsed: ParsedConfigPackage? = null,
    val description: String = "",
    val comments: List<ConfigComment> = emptyList(),
    val missingComponents: List<String> = emptyList(),
    val hasVoted: Boolean = false,
    val hasReported: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null
)

class GamersHubViewModel(application: Application) : AndroidViewModel(application) {
    private val ctx get() = getApplication<Application>()
    private val telemetryReader = TelemetryReader(application)

    private val _telemetry = MutableStateFlow(telemetryReader.sample())
    val telemetry: StateFlow<HardwareTelemetry> = _telemetry.asStateFlow()

    private val _freeGames = MutableStateFlow<UiState<List<FreeGamePromo>>>(UiState.Loading)
    val freeGames: StateFlow<UiState<List<FreeGamePromo>>> = _freeGames.asStateFlow()

    private val _activeStore = MutableStateFlow(StoreType.GOG)
    val activeStore: StateFlow<StoreType> = _activeStore.asStateFlow()

    private val _storeGames = MutableStateFlow<Map<StoreType, List<StoreGame>>>(emptyMap())
    val storeGames: StateFlow<Map<StoreType, List<StoreGame>>> = _storeGames.asStateFlow()

    private val _storeUsernames = MutableStateFlow<Map<StoreType, String?>>(emptyMap())
    val storeUsernames: StateFlow<Map<StoreType, String?>> = _storeUsernames.asStateFlow()

    private val _storeSyncing = MutableStateFlow(false)
    val storeSyncing: StateFlow<Boolean> = _storeSyncing.asStateFlow()

    private val _selectedStoreGame = MutableStateFlow<StoreGame?>(null)
    val selectedStoreGame: StateFlow<StoreGame?> = _selectedStoreGame.asStateFlow()

    private val _gogBuildCheckResult = MutableStateFlow<String?>(null)
    val gogBuildCheckResult: StateFlow<String?> = _gogBuildCheckResult.asStateFlow()

    private val _installedComponents = MutableStateFlow<List<ComponentEntry>>(emptyList())
    val installedComponents: StateFlow<List<ComponentEntry>> = _installedComponents.asStateFlow()

    private val _selectedRepo = MutableStateFlow<RemoteRepo?>(null)
    val selectedRepo: StateFlow<RemoteRepo?> = _selectedRepo.asStateFlow()

    private val _repoAssets = MutableStateFlow<UiState<List<RemoteAsset>>>(UiState.Success(emptyList()))
    val repoAssets: StateFlow<UiState<List<RemoteAsset>>> = _repoAssets.asStateFlow()

    private val _communityGames = MutableStateFlow<UiState<List<CommunityGameSummary>>>(UiState.Loading)
    val communityGames: StateFlow<UiState<List<CommunityGameSummary>>> = _communityGames.asStateFlow()

    private val _selectedCommunityGame = MutableStateFlow<CommunityGameSummary?>(null)
    val selectedCommunityGame: StateFlow<CommunityGameSummary?> = _selectedCommunityGame.asStateFlow()

    private val _gameConfigs = MutableStateFlow<UiState<List<CommunityConfigItem>>>(UiState.Success(emptyList()))
    val gameConfigs: StateFlow<UiState<List<CommunityConfigItem>>> = _gameConfigs.asStateFlow()

    private val _selectedConfigDetail = MutableStateFlow<ConfigDetailState?>(null)
    val selectedConfigDetail: StateFlow<ConfigDetailState?> = _selectedConfigDetail.asStateFlow()

    private val _myUploads = MutableStateFlow<List<MyUploadedConfig>>(emptyList())
    val myUploads: StateFlow<List<MyUploadedConfig>> = _myUploads.asStateFlow()

    private val _perGameConfig = MutableStateFlow(PrefsStore.loadPerGameConfig(application, "default_profile"))
    val perGameConfig: StateFlow<PerGameConfig> = _perGameConfig.asStateFlow()

    private val _voiceState = MutableStateFlow(
        VoiceRoomState(
            nickname = PrefsStore.mainPrefs(application).getString("voice_nick", "").orEmpty(),
            isNickClaimed = PrefsStore.mainPrefs(application).getBoolean("voice_nick_claimed", false),
            roomCode = PrefsStore.mainPrefs(application).getString("voice_room", "BH-4120").orEmpty(),
            clientId = PrefsStore.getOrCreateVoiceClientId(application)
        )
    )
    val voiceState: StateFlow<VoiceRoomState> = _voiceState.asStateFlow()

    private val _hudOpacity = MutableStateFlow(PrefsStore.mainPrefs(application).getInt("hud_opacity", 80))
    val hudOpacity: StateFlow<Int> = _hudOpacity.asStateFlow()

    private val _hudVertical = MutableStateFlow(PrefsStore.mainPrefs(application).getBoolean("hud_detail_vertical", false))
    val hudVertical: StateFlow<Boolean> = _hudVertical.asStateFlow()

    private val _hudExtraDetailed = MutableStateFlow(PrefsStore.mainPrefs(application).getBoolean("hud_extra_detailed", true))
    val hudExtraDetailed: StateFlow<Boolean> = _hudExtraDetailed.asStateFlow()

    private val _hudKonkrStyle = MutableStateFlow(PrefsStore.mainPrefs(application).getBoolean("hud_konkr_style", false))
    val hudKonkrStyle: StateFlow<Boolean> = _hudKonkrStyle.asStateFlow()

    private val _useExternalSd = MutableStateFlow(PrefsStore.mainPrefs(application).getBoolean("use_external_sd", false))
    val useExternalSd: StateFlow<Boolean> = _useExternalSd.asStateFlow()

    val downloadTasks: StateFlow<List<DownloadTaskState>> = BhDownloadService.tasks

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    // ── GSFG 1.1 Booster State ───────────────────────────────────────────────
    private val _gsfgProfile = MutableStateFlow(
        GsfgEngine.loadProfile(application, GsfgProfile.GLOBAL_PACKAGE, "Global GSFG 1.1 Engine")
    )
    val gsfgProfile: StateFlow<GsfgProfile> = _gsfgProfile.asStateFlow()

    private val _gsfgSnapshot = MutableStateFlow(GsfgEngine.readControlSnapshot(application))
    val gsfgSnapshot: StateFlow<GsfgBinarySnapshot> = _gsfgSnapshot.asStateFlow()

    private val _deviceCaps = MutableStateFlow(GsfgEngine.probeDeviceCapabilities(application, null))
    val deviceCaps: StateFlow<DeviceGraphicsCapabilities> = _deviceCaps.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledGameApp>>(emptyList())
    val installedApps: StateFlow<List<InstalledGameApp>> = _installedApps.asStateFlow()

    private val _allLaunchableApps = MutableStateFlow<List<InstalledGameApp>>(emptyList())
    val allLaunchableApps: StateFlow<List<InstalledGameApp>> = _allLaunchableApps.asStateFlow()

    private val _savedGameProfiles = MutableStateFlow(GsfgEngine.loadAllSavedProfiles(application))
    val savedGameProfiles: StateFlow<Map<String, GsfgProfile>> = _savedGameProfiles.asStateFlow()

    private val _includeAllApps = MutableStateFlow(false)
    val includeAllApps: StateFlow<Boolean> = _includeAllApps.asStateFlow()

    private val _lastBoostSummary = MutableStateFlow<String?>(null)
    val lastBoostSummary: StateFlow<String?> = _lastBoostSummary.asStateFlow()

    private val _privilegeStatus = MutableStateFlow(GsfgEngine.probePrivilegeStatus(application))
    val privilegeStatus: StateFlow<PrivilegeStatus> = _privilegeStatus.asStateFlow()

    private val _boostOverlay = MutableStateFlow(BoostOverlayState())
    val boostOverlay: StateFlow<BoostOverlayState> = _boostOverlay.asStateFlow()

    private val _graphicsEnhancement = MutableStateFlow(PrefsStore.loadGraphicsEnhancement(application))
    val graphicsEnhancement: StateFlow<GraphicsEnhancementConfig> = _graphicsEnhancement.asStateFlow()

    private val _hudDetailedConfig = MutableStateFlow(PrefsStore.loadHudDetailedConfig(application))
    val hudDetailedConfig: StateFlow<HudDetailedConfig> = _hudDetailedConfig.asStateFlow()

    private val _runningProcesses = MutableStateFlow<List<ProcessEntryItem>>(emptyList())
    val runningProcesses: StateFlow<List<ProcessEntryItem>> = _runningProcesses.asStateFlow()

    private val _activeThreads = MutableStateFlow<List<ThreadSnapshotItem>>(emptyList())
    val activeThreads: StateFlow<List<ThreadSnapshotItem>> = _activeThreads.asStateFlow()

    val frameStats: StateFlow<RealFrameStats> = RealFrameMonitor.stats

    private val _baselineSnapshot = MutableStateFlow(TelemetryBaselineSnapshot())
    val baselineSnapshot: StateFlow<TelemetryBaselineSnapshot> = _baselineSnapshot.asStateFlow()

    private var hasCapturedInitialBaseline = false

    init {
        startTelemetryLoop()
        refreshFreeGames()
        refreshStoreAuthAndCache()
        refreshInstalledComponents()
        refreshCommunityGames(false)
        _myUploads.value = PrefsStore.loadMyUploads(ctx)
        viewModelScope.launch(Dispatchers.IO) {
            _gsfgSnapshot.value = GsfgEngine.writeControlBinary(ctx, _gsfgProfile.value)
            _allLaunchableApps.value = GsfgEngine.scanAllLaunchableApps(ctx)
            _installedApps.value = GsfgEngine.scanInstalledApps(ctx, _includeAllApps.value)
        }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    private fun postMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    // ── Live Hardware Telemetry ──────────────────────────────────────────────
    private fun startTelemetryLoop() {
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                val fStats = RealFrameMonitor.stats.value
                val sample = telemetryReader.sample(
                    dualBatteryFix = _hudDetailedConfig.value.dualBatteryPowerFix,
                    frameStats = fStats
                )
                _telemetry.value = sample
                if (!hasCapturedInitialBaseline && fStats.currentFps > 0f) {
                    hasCapturedInitialBaseline = true
                    _baselineSnapshot.value = TelemetryBaselineSnapshot(
                        fps = kotlin.math.round(fStats.currentFps).toInt(),
                        frameMs = fStats.avgFrameMs,
                        refreshHz = fStats.displayRefreshHz,
                        availMemoryMb = _deviceCaps.value.availableMemoryMb,
                        cpuUsagePct = sample.cpuUsagePct,
                        gpuUsagePct = sample.gpuUsagePct,
                        graphicsLabel = "SDR • Raw"
                    )
                }
                delay(1000L)
            }
        }
    }

    // ── Epic Free Games ──────────────────────────────────────────────────────
    fun refreshFreeGames() {
        viewModelScope.launch {
            _freeGames.value = UiState.Loading
            EpicFreeGamesClient.fetchFreeGames()
                .onSuccess { _freeGames.value = UiState.Success(it) }
                .onFailure { _freeGames.value = UiState.Error(it.message ?: "Failed to load Epic Free Games") }
        }
    }

    // ── Game Stores (GOG, Epic, Amazon) ──────────────────────────────────────
    fun selectStore(store: StoreType) {
        _activeStore.value = store
        _selectedStoreGame.value = null
        _gogBuildCheckResult.value = null
    }

    fun refreshStoreAuthAndCache() {
        val users = StoreType.entries.associateWith { PrefsStore.getStoreUsername(ctx, it) }
        _storeUsernames.value = users
        val cached = StoreType.entries.associateWith { PrefsStore.loadCachedStoreGames(ctx, it) }
        _storeGames.value = cached
        _selectedStoreGame.value?.let { sel ->
            val updated = cached[sel.store]?.firstOrNull { it.id == sel.id }
            if (updated != null) _selectedStoreGame.value = updated
        }
    }

    fun syncStoreLibrary(store: StoreType) {
        viewModelScope.launch {
            _storeSyncing.value = true
            val res = when (store) {
                StoreType.GOG -> StoreClients.fetchGogLibrary(ctx)
                StoreType.EPIC -> StoreClients.fetchEpicLibrary(ctx)
                StoreType.AMAZON -> StoreClients.fetchAmazonLibrary(ctx)
            }
            _storeSyncing.value = false
            res.onSuccess { list ->
                _storeGames.update { it + (store to list) }
                postMessage("${store.label}: synced ${list.size} games")
            }.onFailure { err ->
                postMessage("${store.label} sync failed: ${err.message}")
            }
        }
    }

    fun signOutStore(store: StoreType) {
        PrefsStore.signOutStore(ctx, store)
        refreshStoreAuthAndCache()
        postMessage("Signed out of ${store.label}")
    }

    fun openStoreGameDetail(game: StoreGame) {
        _selectedStoreGame.value = game
        _gogBuildCheckResult.value = null
        loadPerGameConfig(game.dlKey, game.title)
    }

    fun closeStoreGameDetail() {
        _selectedStoreGame.value = null
        _gogBuildCheckResult.value = null
    }

    fun checkGogUpdates(game: StoreGame) {
        viewModelScope.launch {
            _gogBuildCheckResult.value = "Checking GOG content system..."
            StoreClients.fetchGogBuildCheck(ctx, game.id)
                .onSuccess { _gogBuildCheckResult.value = it }
                .onFailure { _gogBuildCheckResult.value = "Check failed: ${it.message}" }
        }
    }

    fun stageStoreGameInstall(game: StoreGame) {
        BhDownloadService.startStoreGameStage(ctx, game.dlKey, game.id, game.title, game.store.label)
        postMessage("Install manifest staged for ${game.title}")
    }

    fun setStoreGameCloudSaveDir(game: StoreGame, treeUri: Uri) {
        val path = treeUri.toString()
        when (game.store) {
            StoreType.GOG -> PrefsStore.gogPrefs(ctx).edit().putString("gog_cloud_dir_${game.id}", path).apply()
            StoreType.EPIC -> PrefsStore.epicPrefs(ctx).edit().putString("epic_cloud_dir_${game.appName}", path).apply()
            StoreType.AMAZON -> PrefsStore.amazonPrefs(ctx).edit().putString("amazon_cloud_dir_${game.id}", path).apply()
        }
        _selectedStoreGame.value = game.copy(cloudSaveDir = path)
        postMessage("Cloud save folder linked")
    }

    fun setStoreGameExe(game: StoreGame, uri: Uri) {
        val label = uri.lastPathSegment ?: uri.toString()
        when (game.store) {
            StoreType.GOG -> PrefsStore.gogPrefs(ctx).edit().putString("gog_exe_${game.id}", label).apply()
            StoreType.EPIC -> PrefsStore.epicPrefs(ctx).edit().putString("epic_exe_${game.appName}", label).apply()
            StoreType.AMAZON -> PrefsStore.amazonPrefs(ctx).edit().putString("amazon_exe_${game.id}", label).apply()
        }
        _selectedStoreGame.value = game.copy(exePath = label)
        postMessage("Executable linked: $label")
    }

    fun clearStoreGameInstall(game: StoreGame) {
        when (game.store) {
            StoreType.GOG -> PrefsStore.gogPrefs(ctx).edit().remove("gog_dir_${game.id}").remove("gog_exe_${game.id}").apply()
            StoreType.EPIC -> PrefsStore.epicPrefs(ctx).edit().remove("epic_dir_${game.appName}").remove("epic_exe_${game.appName}").apply()
            StoreType.AMAZON -> PrefsStore.amazonPrefs(ctx).edit().remove("amazon_dir_${game.id}").remove("amazon_exe_${game.id}").apply()
        }
        PrefsStore.libraryPrefs(ctx).edit().remove(game.dlKey).apply()
        _selectedStoreGame.value = game.copy(installDir = "", exePath = "")
        postMessage("Cleared install entry for ${game.title}")
    }

    // ── Component Manager & Online Downloader ────────────────────────────────
    fun refreshInstalledComponents() {
        viewModelScope.launch(Dispatchers.IO) {
            _installedComponents.value = ComponentManagerStorage.listInstalled(ctx)
        }
    }

    fun injectLocalArchive(uri: Uri, displayName: String) {
        viewModelScope.launch {
            val stream = ctx.contentResolver.openInputStream(uri)
            if (stream == null) {
                postMessage("Unable to open selected file")
                return@launch
            }
            stream.use {
                ComponentManagerStorage.extractArchiveToComponent(
                    ctx = ctx,
                    archiveInput = it,
                    preferredName = displayName,
                    repoLabel = "Local Import"
                ).onSuccess { installedName ->
                    refreshInstalledComponents()
                    postMessage("Installed component: $installedName")
                }.onFailure { err ->
                    postMessage("Extraction failed: ${err.message}")
                }
            }
        }
    }

    fun backupComponent(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = ComponentManagerStorage.backupComponent(ctx, name)
            refreshInstalledComponents()
            postMessage(if (ok) "Backed up $name" else "Backup failed")
        }
    }

    fun restoreComponent(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = ComponentManagerStorage.restoreComponent(ctx, name)
            refreshInstalledComponents()
            postMessage(if (ok) "Restored $name" else "No backup found")
        }
    }

    fun removeComponent(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            ComponentManagerStorage.removeComponent(ctx, name)
            refreshInstalledComponents()
            postMessage("Removed $name")
        }
    }

    fun removeAllManagedComponents() {
        viewModelScope.launch(Dispatchers.IO) {
            val count = ComponentManagerStorage.removeAllManaged(ctx)
            refreshInstalledComponents()
            postMessage("Removed $count managed component(s)")
        }
    }

    fun openRepo(repo: RemoteRepo) {
        _selectedRepo.value = repo
        viewModelScope.launch {
            _repoAssets.value = UiState.Loading
            ComponentReposClient.fetchRepoAssets(ctx, repo)
                .onSuccess { _repoAssets.value = UiState.Success(it) }
                .onFailure { _repoAssets.value = UiState.Error(it.message ?: "Failed to load repo") }
        }
    }

    fun closeRepo() {
        _selectedRepo.value = null
    }

    fun downloadRemoteAsset(asset: RemoteAsset) {
        val repoName = _selectedRepo.value?.name ?: "Online Repo"
        BhDownloadService.startComponentDownload(
            ctx = ctx,
            name = asset.name,
            url = asset.downloadUrl,
            repoLabel = repoName,
            category = asset.category
        )
        postMessage("Downloading ${asset.name}...")
    }

    // ── Community Game Configs Browser ───────────────────────────────────────
    fun refreshCommunityGames(forceRefresh: Boolean) {
        viewModelScope.launch {
            _communityGames.value = UiState.Loading
            CommunityConfigsClient.fetchGames(forceRefresh)
                .onSuccess { _communityGames.value = UiState.Success(it) }
                .onFailure { _communityGames.value = UiState.Error(it.message ?: "Worker unreachable") }
        }
    }

    fun openCommunityGame(game: CommunityGameSummary, forceRefresh: Boolean = false) {
        _selectedCommunityGame.value = game
        _selectedConfigDetail.value = null
        viewModelScope.launch {
            _gameConfigs.value = UiState.Loading
            CommunityConfigsClient.fetchConfigsForGame(game.gameFolder, forceRefresh)
                .onSuccess { _gameConfigs.value = UiState.Success(it) }
                .onFailure { _gameConfigs.value = UiState.Error(it.message ?: "Failed to load configs") }
        }
    }

    fun closeCommunityGame() {
        _selectedCommunityGame.value = null
        _selectedConfigDetail.value = null
    }

    fun openConfigDetail(item: CommunityConfigItem) {
        _selectedConfigDetail.value = ConfigDetailState(
            item = item,
            hasVoted = PrefsStore.hasVoted(ctx, item.sha),
            hasReported = PrefsStore.hasReported(ctx, item.sha),
            loading = true
        )
        viewModelScope.launch {
            val parsedRes = CommunityConfigsClient.downloadConfig(item.gameFolder, item.filename, item.sha)
            val descRes = CommunityConfigsClient.fetchDescription(item.sha)
            val commentsRes = CommunityConfigsClient.fetchComments(item.gameFolder, item.filename)

            val parsed = parsedRes.getOrNull()
            val installedNames = ComponentManagerStorage.listInstalled(ctx).map { it.name.lowercase() }.toSet()
            val missing = parsed?.components
                ?.filter { ref -> installedNames.none { it.contains(ref.name.lowercase()) } }
                ?.map { it.name }
                .orEmpty()

            _selectedConfigDetail.value = ConfigDetailState(
                item = item,
                parsed = parsed,
                description = descRes.getOrDefault(""),
                comments = commentsRes.getOrDefault(emptyList()),
                missingComponents = missing,
                hasVoted = PrefsStore.hasVoted(ctx, item.sha),
                hasReported = PrefsStore.hasReported(ctx, item.sha),
                loading = false,
                error = parsedRes.exceptionOrNull()?.message
            )
        }
    }

    fun closeConfigDetail() {
        _selectedConfigDetail.value = null
    }

    fun voteSelectedConfig() {
        val detail = _selectedConfigDetail.value ?: return
        if (detail.hasVoted) return
        viewModelScope.launch {
            CommunityConfigsClient.voteConfig(detail.item.sha, detail.item.gameFolder, detail.item.filename)
                .onSuccess { newVotes ->
                    PrefsStore.markVoted(ctx, detail.item.sha)
                    _selectedConfigDetail.update { cur ->
                        cur?.copy(item = cur.item.copy(votes = newVotes), hasVoted = true)
                    }
                    postMessage("Upvoted config")
                }
                .onFailure { postMessage("Vote failed: ${it.message}") }
        }
    }

    fun reportSelectedConfig() {
        val detail = _selectedConfigDetail.value ?: return
        if (detail.hasReported) return
        viewModelScope.launch {
            CommunityConfigsClient.reportConfig(detail.item.sha)
                .onSuccess {
                    PrefsStore.markReported(ctx, detail.item.sha)
                    _selectedConfigDetail.update { cur -> cur?.copy(hasReported = true) }
                    postMessage("Config reported")
                }
                .onFailure { postMessage("Report failed: ${it.message}") }
        }
    }

    fun submitComment(text: String) {
        val detail = _selectedConfigDetail.value ?: return
        val clean = text.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val device = "${Build.MANUFACTURER}_${Build.MODEL}".replace(' ', '_')
            CommunityConfigsClient.postComment(detail.item.gameFolder, detail.item.filename, clean, device)
                .onSuccess {
                    val refreshed = CommunityConfigsClient.fetchComments(detail.item.gameFolder, detail.item.filename)
                        .getOrDefault(detail.comments)
                    _selectedConfigDetail.update { cur -> cur?.copy(comments = refreshed) }
                    postMessage("Comment posted")
                }
                .onFailure { postMessage("Comment failed: ${it.message}") }
        }
    }

    fun applySelectedCommunityConfig(downloadMissing: Boolean) {
        val detail = _selectedConfigDetail.value ?: return
        val parsed = detail.parsed ?: return
        PrefsStore.applyImportedSettings(ctx, detail.item.gameFolder, detail.item.gameFolder.replace('_', ' '), parsed.settings)
        _perGameConfig.value = PrefsStore.loadPerGameConfig(ctx, detail.item.gameFolder, detail.item.gameFolder.replace('_', ' '))
        ComponentManagerStorage.writeFrameGenBinaryControl(ctx, _perGameConfig.value)

        if (downloadMissing) {
            parsed.components.filter { it.url.isNotEmpty() }.forEach { comp ->
                BhDownloadService.startComponentDownload(
                    ctx = ctx,
                    name = comp.name,
                    url = comp.url,
                    repoLabel = "Community Config",
                    category = comp.type
                )
            }
        }
        postMessage("Applied settings for ${detail.item.gameFolder.replace('_', ' ')}")
    }

    // ── Per-Game Config Editor & Uploader ────────────────────────────────────
    fun loadPerGameConfig(gameId: String, gameName: String) {
        _perGameConfig.value = PrefsStore.loadPerGameConfig(ctx, gameId, gameName)
    }

    fun updatePerGameConfig(transform: (PerGameConfig) -> PerGameConfig) {
        val next = transform(_perGameConfig.value)
        _perGameConfig.value = next
        PrefsStore.savePerGameConfig(ctx, next)
        ComponentManagerStorage.writeFrameGenBinaryControl(ctx, next)
        val synced = _gsfgProfile.value.copy(
            enabled = next.frameGenEnabled,
            flowScale = next.frameGenFlowScale,
            aiModel = next.frameGenModel,
            targetFps = next.fpsLimit,
            vramLimitMb = next.vramLimitMb
        )
        _gsfgProfile.value = synced
        GsfgEngine.saveProfile(ctx, synced)
        _savedGameProfiles.value = GsfgEngine.loadAllSavedProfiles(ctx)
        _gsfgSnapshot.value = GsfgEngine.writeControlBinary(ctx, synced)
    }

    fun uploadCurrentConfigToCommunity(gameTitle: String) {
        val cleanTitle = gameTitle.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifEmpty { "Custom_Game" }
        val cfg = _perGameConfig.value
        val soc = _telemetry.value.socName
        val token = UUID.randomUUID().toString().replace("-", "").take(16)
        val ts = System.currentTimeMillis() / 1000L
        val safeDev = "${Build.MANUFACTURER}-${Build.MODEL}-${soc}".replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        val filename = "$cleanTitle-$safeDev-$ts.json"
        val jsonBody = PrefsStore.exportPerGameConfigJson(ctx, cfg, soc, token)

        viewModelScope.launch {
            CommunityConfigsClient.uploadConfig(cleanTitle, filename, jsonBody, token)
                .onSuccess { sha ->
                    val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                    PrefsStore.saveMyUpload(ctx, MyUploadedConfig(cleanTitle, filename, sha, token, today))
                    _myUploads.value = PrefsStore.loadMyUploads(ctx)
                    postMessage("Uploaded config to BannerHub Community")
                    refreshCommunityGames(true)
                }
                .onFailure { err ->
                    postMessage("Upload failed: ${err.message}")
                }
        }
    }

    fun updateMyUploadDescription(upload: MyUploadedConfig, text: String) {
        viewModelScope.launch {
            CommunityConfigsClient.updateDescription(upload.sha, upload.uploadToken, text)
                .onSuccess { ok -> postMessage(if (ok) "Description updated" else "Token rejected") }
                .onFailure { postMessage("Update failed: ${it.message}") }
        }
    }

    fun deleteMyUpload(upload: MyUploadedConfig) {
        viewModelScope.launch {
            CommunityConfigsClient.deleteConfig(upload.sha, upload.game, upload.filename, upload.uploadToken)
                .onSuccess { ok ->
                    if (ok) {
                        PrefsStore.removeMyUpload(ctx, upload.sha)
                        _myUploads.value = PrefsStore.loadMyUploads(ctx)
                        postMessage("Deleted ${upload.filename}")
                        refreshCommunityGames(true)
                    } else {
                        postMessage("Delete failed: token mismatch")
                    }
                }
                .onFailure { postMessage("Delete failed: ${it.message}") }
        }
    }

    // ── HUD, Audio, Haptics, Storage & Voice Chat ────────────────────────────
    fun setHudOpacity(value: Int) {
        val clamped = value.coerceIn(0, 100)
        _hudOpacity.value = clamped
        PrefsStore.mainPrefs(ctx).edit().putInt("hud_opacity", clamped).apply()
        val updated = _hudDetailedConfig.value.copy(opacityPct = clamped)
        _hudDetailedConfig.value = updated
        PrefsStore.saveHudDetailedConfig(ctx, updated)
    }

    fun setHudVertical(vertical: Boolean) {
        _hudVertical.value = vertical
        PrefsStore.mainPrefs(ctx).edit().putBoolean("hud_detail_vertical", vertical).apply()
        val updated = _hudDetailedConfig.value.copy(verticalHud = vertical)
        _hudDetailedConfig.value = updated
        PrefsStore.saveHudDetailedConfig(ctx, updated)
    }

    fun setHudExtraDetailed(detailed: Boolean) {
        _hudExtraDetailed.value = detailed
        PrefsStore.mainPrefs(ctx).edit().putBoolean("hud_extra_detailed", detailed).apply()
    }

    fun setHudKonkrStyle(konkr: Boolean) {
        _hudKonkrStyle.value = konkr
        PrefsStore.mainPrefs(ctx).edit().putBoolean("hud_konkr_style", konkr).apply()
    }

    fun setUseExternalSd(useSd: Boolean) {
        _useExternalSd.value = useSd
        PrefsStore.mainPrefs(ctx).edit().putBoolean("use_external_sd", useSd).apply()
    }

    fun triggerTestHapticPulse() {
        val intensity = _perGameConfig.value.vibrationIntensity.coerceIn(10, 100)
        val amp = (intensity * 255 / 100).coerceIn(1, 255)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = ctx.getSystemService(VibratorManager::class.java)
                vm?.defaultVibrator?.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0, 90, 60, 140), intArrayOf(0, amp / 2, 0, amp), -1)
                )
            } else {
                @Suppress("DEPRECATION")
                val v = ctx.getSystemService(Vibrator::class.java)
                v?.vibrate(VibrationEffect.createOneShot(140, amp))
            }
        }
    }

    fun updateVoiceNickname(nick: String) {
        _voiceState.update { it.copy(nickname = nick, isNickClaimed = false) }
    }

    fun updateVoiceRoomCode(code: String) {
        _voiceState.update { it.copy(roomCode = code.uppercase()) }
        PrefsStore.mainPrefs(ctx).edit().putString("voice_room", code.uppercase()).apply()
    }

    fun claimVoiceNickname() {
        val nick = _voiceState.value.nickname.trim()
        if (nick.length < 2) {
            postMessage("Nickname must be at least 2 characters")
            return
        }
        viewModelScope.launch {
            _voiceState.update { it.copy(statusMessage = "Checking availability...") }
            VoiceSignalingClient.checkNicknameAvailable(nick)
                .onSuccess { avail ->
                    if (!avail) {
                        _voiceState.update { it.copy(statusMessage = "Nickname already taken") }
                    } else {
                        VoiceSignalingClient.claimNickname(nick, _voiceState.value.clientId)
                            .onSuccess { ok ->
                                PrefsStore.mainPrefs(ctx).edit()
                                    .putString("voice_nick", nick)
                                    .putBoolean("voice_nick_claimed", ok)
                                    .apply()
                                _voiceState.update {
                                    it.copy(
                                        isNickClaimed = ok,
                                        statusMessage = if (ok) "Nickname claimed: $nick" else "Claim failed"
                                    )
                                }
                            }
                            .onFailure { e -> _voiceState.update { it.copy(statusMessage = "Claim error: ${e.message}") } }
                    }
                }
                .onFailure { e -> _voiceState.update { it.copy(statusMessage = "Check failed: ${e.message}") } }
        }
    }

    fun buildVoiceRoomUrl(): String {
        val state = _voiceState.value
        val nick = state.nickname.ifBlank { "Player_${state.clientId.take(4)}" }
        val room = state.roomCode.ifBlank { "BH-4120" }
        return VoiceSignalingClient.buildRoomUrl(room, state.clientId, nick)
    }

    fun cancelDownload(taskId: String) = BhDownloadService.cancelDownload(ctx, taskId)
    fun clearCompletedDownloads() = BhDownloadService.clearCompleted()

    // ── GSFG 1.1 Game Booster Actions ────────────────────────────────────────
    fun refreshDeviceCaps(display: Display?) {
        _deviceCaps.value = GsfgEngine.probeDeviceCapabilities(ctx, display)
    }

    fun refreshInstalledApps(includeAll: Boolean) {
        _includeAllApps.value = includeAll
        viewModelScope.launch(Dispatchers.IO) {
            _allLaunchableApps.value = GsfgEngine.scanAllLaunchableApps(ctx)
            _installedApps.value = GsfgEngine.scanInstalledApps(ctx, includeAll)
        }
    }

    fun togglePinApp(app: InstalledGameApp) {
        val added = GsfgEngine.togglePinnedPackage(ctx, app.packageName)
        refreshInstalledApps(_includeAllApps.value)
        postMessage(if (added) "Added ${app.label} to GameHub Library" else "Removed ${app.label} from pinned")
    }

    fun selectGsfgApp(packageName: String, appName: String) {
        _gsfgProfile.value = GsfgEngine.loadProfile(ctx, packageName, appName)
    }

    fun updateGsfgProfile(activity: Activity?, transform: (GsfgProfile) -> GsfgProfile) {
        val next = transform(_gsfgProfile.value)
        _gsfgProfile.value = next
        GsfgEngine.saveProfile(ctx, next)
        _savedGameProfiles.value = GsfgEngine.loadAllSavedProfiles(ctx)
        _gsfgSnapshot.value = GsfgEngine.writeControlBinary(ctx, next)
        GsfgEngine.applyWindowBoostSettings(activity, next, _graphicsEnhancement.value.hdrEnabled)
    }

    fun setGsfgMultiplier(activity: Activity?, multiplier: Int) {
        updateGsfgProfile(activity) { cur ->
            val clamped = multiplier.coerceIn(2, 4)
            cur.copy(
                multiplier = clamped,
                targetFps = if (clamped >= 3) 120 else cur.targetFps
            )
        }
    }

    fun setGpuPassthrough(activity: Activity?, enabled: Boolean) {
        updateGsfgProfile(activity) { cur -> cur.copy(gpuPassthrough = enabled) }
    }

    fun updateGraphicsEnhancement(activity: Activity?, transform: (GraphicsEnhancementConfig) -> GraphicsEnhancementConfig) {
        val next = transform(_graphicsEnhancement.value)
        _graphicsEnhancement.value = next
        PrefsStore.saveGraphicsEnhancement(ctx, next)
        GsfgEngine.applyWindowBoostSettings(activity, _gsfgProfile.value, next.hdrEnabled)
    }

    fun updateHudDetailedConfig(transform: (HudDetailedConfig) -> HudDetailedConfig) {
        val prevFix = _hudDetailedConfig.value.dualBatteryPowerFix
        val next = transform(_hudDetailedConfig.value)
        _hudDetailedConfig.value = next
        _hudOpacity.value = next.opacityPct
        _hudVertical.value = next.verticalHud
        PrefsStore.saveHudDetailedConfig(ctx, next)
        PrefsStore.mainPrefs(ctx).edit()
            .putInt("hud_opacity", next.opacityPct)
            .putBoolean("hud_detail_vertical", next.verticalHud)
            .apply()
        if (prevFix != next.dualBatteryPowerFix) {
            viewModelScope.launch(Dispatchers.IO) {
                _telemetry.value = telemetryReader.sample(
                    dualBatteryFix = next.dualBatteryPowerFix,
                    frameStats = RealFrameMonitor.stats.value
                )
            }
        }
    }

    fun captureBaselineSnapshot() {
        val fStats = RealFrameMonitor.stats.value
        val cur = _telemetry.value
        val caps = _deviceCaps.value
        val fps = if (fStats.currentFps > 0f) kotlin.math.round(fStats.currentFps).toInt() else caps.activeRefreshRateHz.toInt()
        val ms = if (fStats.avgFrameMs > 0f) fStats.avgFrameMs else 1000f / caps.activeRefreshRateHz.coerceAtLeast(30f)
        val enh = _graphicsEnhancement.value
        val label = buildString {
            if (enh.hdrEnabled) append("HDR${enh.hdrLevel} ")
            if (enh.superResolution) append("SR${enh.sharpnessPct}% ")
            if (enh.crtEnabled) append("CRT ")
            if (!_gsfgProfile.value.enabled) append("Raw")
            if (isEmpty()) append("SDR • Raw")
        }.trim()
        _baselineSnapshot.value = TelemetryBaselineSnapshot(
            fps = fps,
            frameMs = ms,
            refreshHz = fStats.displayRefreshHz,
            availMemoryMb = caps.availableMemoryMb,
            cpuUsagePct = cur.cpuUsagePct,
            gpuUsagePct = cur.gpuUsagePct,
            graphicsLabel = label
        )
        hasCapturedInitialBaseline = true
        postMessage("Sampled Before baseline: $fps FPS (${String.format("%.1f", ms)}ms)")
    }

    fun cycleOverlayCorner() {
        val corners = OverlayCorner.entries
        updateHudDetailedConfig { cur ->
            val nextIdx = (corners.indexOf(cur.corner) + 1) % corners.size
            cur.copy(corner = corners[nextIdx])
        }
    }

    fun refreshProcessManager() {
        viewModelScope.launch(Dispatchers.IO) {
            _activeThreads.value = GsfgEngine.listActiveThreads()
            _runningProcesses.value = GsfgEngine.listRunningProcesses(ctx)
        }
    }

    fun killBackgroundProcess(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val freedMb = GsfgEngine.endBackgroundProcess(ctx, packageName)
            _activeThreads.value = GsfgEngine.listActiveThreads()
            _runningProcesses.value = GsfgEngine.listRunningProcesses(ctx)
            _deviceCaps.value = GsfgEngine.probeDeviceCapabilities(ctx, null)
            postMessage(if (freedMb > 0L) "Ended background process (+${freedMb} MB free)" else "Trimmed background process")
        }
    }

    fun applyGsfgPreset(activity: Activity?, preset: FrameGenPreset) {
        updateGsfgProfile(activity) { GsfgEngine.applyPreset(it, preset) }
        postMessage("GSFG 1.1 preset: ${preset.title}")
    }

    fun maxOutGsfg(activity: Activity?) {
        val topHz = _deviceCaps.value.supportedRefreshRatesHz.maxOrNull() ?: 120f
        updateGsfgProfile(activity) { cur ->
            cur.copy(
                enabled = true,
                targetFps = topHz.toInt().coerceAtLeast(120),
                flowScale = 1.0f,
                aiModel = 1,
                nativeRenderingMode = true,
                vramLimitMb = 12288,
                preferredRefreshHz = topHz,
                sustainedPerformance = true,
                graphicsQualityTier = "Max Ultra"
            )
        }
        val currentProfile = _gsfgProfile.value
        GsfgEngine.applyWindowBoostSettings(activity, currentProfile, _graphicsEnhancement.value.hdrEnabled)
        viewModelScope.launch {
            val res = kotlinx.coroutines.withContext(Dispatchers.IO) {
                GsfgEngine.performBoostAndPrepare(ctx, activity, currentProfile)
            }
            _gsfgSnapshot.value = res.snapshot
            _lastBoostSummary.value = if (res.rootApplied) {
                "Max Ultra + GSFG ${currentProfile.multiplier}x Active (${res.appliedRefreshHz.toInt()} Hz • Root)"
            } else {
                "Max Ultra + GSFG ${currentProfile.multiplier}x Ready (${res.appliedRefreshHz.toInt()} Hz)"
            }
            postMessage("Max Graphics & ${currentProfile.multiplier}x AI Frame Gen enabled (${res.appliedRefreshHz.toInt()} Hz)")
        }
    }

    fun copyGsfgEnvToClipboard() {
        val envText = GsfgEngine.buildContainerEnvExport(ctx, _gsfgProfile.value)
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("GSFG 1.1 Env", envText))
        postMessage("Copied GSFG 1.1 environment variables")
    }

    fun copyAdbInterventionToClipboard() {
        val adbCmd = GsfgEngine.buildAdbOneLiner(_gsfgProfile.value)
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("Android Game Mode ADB", adbCmd))
        postMessage("Copied ADB Game Mode command")
    }

    fun boostAndLaunchApp(activity: Activity?, app: InstalledGameApp) {
        if (_boostOverlay.value.active) return
        viewModelScope.launch {
            val base = GsfgEngine.loadProfile(ctx, app.packageName, app.label)
            val updated = base.copy(
                lastPlayedAt = System.currentTimeMillis(),
                boostCount = base.boostCount + 1
            )
            _gsfgProfile.value = updated
            GsfgEngine.saveProfile(ctx, updated)
            _savedGameProfiles.value = GsfgEngine.loadAllSavedProfiles(ctx)
            GsfgEngine.applyWindowBoostSettings(activity, updated, _graphicsEnhancement.value.hdrEnabled)

            _boostOverlay.value = BoostOverlayState(
                active = true,
                appName = app.label,
                progress = 0.30f,
                stageLabel = "Freeing memory & setting ${updated.graphicsQualityTier}..."
            )
            delay(220)

            _boostOverlay.value = BoostOverlayState(
                active = true,
                appName = app.label,
                progress = 0.70f,
                stageLabel = if (updated.enabled) "Engaging GSFG 1.1 (${updated.multiplier}x AI Frame Gen)..." else "Locking ${updated.preferredRefreshHz.toInt()} Hz refresh..."
            )
            val boostRes = kotlinx.coroutines.withContext(Dispatchers.IO) {
                GsfgEngine.performBoostAndPrepare(ctx, activity, updated)
            }
            _gsfgSnapshot.value = boostRes.snapshot
            _boostOverlay.value = BoostOverlayState(
                active = true,
                appName = app.label,
                progress = 1.0f,
                stageLabel = "Launching ${app.label}..."
            )
            delay(180)
            _boostOverlay.value = BoostOverlayState()

            _lastBoostSummary.value = if (boostRes.rootApplied) {
                "${app.label} boosted (${boostRes.appliedRefreshHz.toInt()} Hz • Root)"
            } else {
                "${app.label} boosted (${updated.graphicsQualityTier} • ${boostRes.appliedRefreshHz.toInt()} Hz)"
            }

            val launchIntent = ctx.packageManager.getLaunchIntentForPackage(app.packageName)
            postBoostStatusNotification(
                appName = app.label,
                hz = boostRes.appliedRefreshHz.toInt(),
                freeMb = boostRes.freedOrAvailableMb,
                profile = updated
            )
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                runCatching {
                    if (activity != null) activity.startActivity(launchIntent)
                    else ctx.startActivity(launchIntent)
                }.onFailure { err ->
                    postMessage("Unable to launch ${app.label}: ${err.message}")
                }
            } else {
                postMessage("Boosted ${app.label} (${boostRes.freedOrAvailableMb} MB RAM free)")
            }
        }
    }

    private fun postBoostStatusNotification(
        appName: String,
        hz: Int,
        freeMb: Long,
        profile: GsfgProfile
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                ctx,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channelId = "gamershub_live_hud"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Live Boost Status", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openIntent = PendingIntent.getActivity(
            ctx,
            1002,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val enh = _graphicsEnhancement.value
        val gfx = buildString {
            if (enh.hdrEnabled) append("HDR Lv.${enh.hdrLevel} • ")
            if (enh.superResolution) append("SR ${enh.sharpnessPct}% • ")
            append(if (profile.enabled) "GSFG ${profile.multiplier}x" else "Standard")
        }
        val notif = NotificationCompat.Builder(ctx, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("GamersHub Boost: $appName")
            .setContentText("$hz Hz • $gfx • $freeMb MB Free RAM")
            .setOngoing(false)
            .setContentIntent(openIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        runCatching { nm.notify(1002, notif) }
    }
}
