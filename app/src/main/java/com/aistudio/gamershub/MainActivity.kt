package com.aistudio.gamershub

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.aistudio.gamershub.data.local.InstalledGameApp
import com.aistudio.gamershub.data.local.RealFrameMonitor
import com.aistudio.gamershub.data.model.DownloadStatus
import com.aistudio.gamershub.data.model.OverlayCorner
import com.aistudio.gamershub.ui.BoostOverlayState
import com.aistudio.gamershub.ui.GamersHubViewModel
import com.aistudio.gamershub.ui.components.CornerOverlayHud
import com.aistudio.gamershub.ui.components.DownloadsHeaderButton
import com.aistudio.gamershub.ui.components.PerformanceSidebarOverlay
import com.aistudio.gamershub.ui.screens.BoosterScreen
import com.aistudio.gamershub.ui.screens.ComponentsScreen
import com.aistudio.gamershub.ui.screens.ConfigsScreen
import com.aistudio.gamershub.ui.screens.DownloadsScreen
import com.aistudio.gamershub.ui.screens.GameLibraryScreen
import com.aistudio.gamershub.ui.screens.GameSettingsSheet
import com.aistudio.gamershub.ui.screens.ToolsScreen
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.GamersHubTheme
import com.aistudio.gamershub.ui.theme.HudNeonGreen
import kotlinx.serialization.Serializable

@Serializable data object GameLibraryRoute
@Serializable data object BoosterRoute
@Serializable data object ComponentsRoute
@Serializable data object ConfigsRoute
@Serializable data object ToolsRoute
@Serializable data object DownloadsRoute

private data class TopNavItem(
    val route: Any,
    val labelRes: Int,
    val icon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GamersHubTheme {
                GamersHubApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamersHubApp(vm: GamersHubViewModel = viewModel()) {
    val ctx = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val installedComponents by vm.installedComponents.collectAsStateWithLifecycle()
    val selectedRepo by vm.selectedRepo.collectAsStateWithLifecycle()
    val repoAssets by vm.repoAssets.collectAsStateWithLifecycle()
    val communityGames by vm.communityGames.collectAsStateWithLifecycle()
    val selectedCommunityGame by vm.selectedCommunityGame.collectAsStateWithLifecycle()
    val gameConfigs by vm.gameConfigs.collectAsStateWithLifecycle()
    val selectedConfigDetail by vm.selectedConfigDetail.collectAsStateWithLifecycle()
    val myUploads by vm.myUploads.collectAsStateWithLifecycle()
    val perGameConfig by vm.perGameConfig.collectAsStateWithLifecycle()
    val voiceState by vm.voiceState.collectAsStateWithLifecycle()
    val hudOpacity by vm.hudOpacity.collectAsStateWithLifecycle()
    val hudVertical by vm.hudVertical.collectAsStateWithLifecycle()
    val hudExtraDetailed by vm.hudExtraDetailed.collectAsStateWithLifecycle()
    val hudKonkrStyle by vm.hudKonkrStyle.collectAsStateWithLifecycle()
    val useExternalSd by vm.useExternalSd.collectAsStateWithLifecycle()
    val downloadTasks by vm.downloadTasks.collectAsStateWithLifecycle()
    val snackbarMessage by vm.snackbarMessage.collectAsStateWithLifecycle()
    val gsfgProfile by vm.gsfgProfile.collectAsStateWithLifecycle()
    val deviceCaps by vm.deviceCaps.collectAsStateWithLifecycle()
    val installedApps by vm.installedApps.collectAsStateWithLifecycle()
    val allLaunchableApps by vm.allLaunchableApps.collectAsStateWithLifecycle()
    val savedGameProfiles by vm.savedGameProfiles.collectAsStateWithLifecycle()
    val includeAllApps by vm.includeAllApps.collectAsStateWithLifecycle()
    val lastBoostSummary by vm.lastBoostSummary.collectAsStateWithLifecycle()
    val privilegeStatus by vm.privilegeStatus.collectAsStateWithLifecycle()
    val gameModeStatus by vm.gameModeStatus.collectAsStateWithLifecycle()
    val gameModeBusy by vm.gameModeBusy.collectAsStateWithLifecycle()
    val boostOverlay by vm.boostOverlay.collectAsStateWithLifecycle()
    val graphicsEnhancement by vm.graphicsEnhancement.collectAsStateWithLifecycle()
    val hudDetailedConfig by vm.hudDetailedConfig.collectAsStateWithLifecycle()
    val runningProcesses by vm.runningProcesses.collectAsStateWithLifecycle()
    val activeThreads by vm.activeThreads.collectAsStateWithLifecycle()
    val frameStats by vm.frameStats.collectAsStateWithLifecycle()
    val baselineSnapshot by vm.baselineSnapshot.collectAsStateWithLifecycle()

    val activity = ctx as? Activity
    var configsInitialSubTab by remember { mutableIntStateOf(0) }
    var settingsTargetApp by remember { mutableStateOf<InstalledGameApp?>(null) }
    var showPerformanceSidebar by remember { mutableStateOf(false) }

    val activeDownloadCount = downloadTasks.count { it.status == DownloadStatus.ACTIVE }

    DisposableEffect(activity) {
        val detach = if (activity != null) RealFrameMonitor.attach(activity) else ({})
        onDispose { detach() }
    }

    LaunchedEffect(activity) {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity?.display
        } else {
            @Suppress("DEPRECATION")
            activity?.windowManager?.defaultDisplay
        }
        vm.refreshDeviceCaps(display)
    }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.consumeSnackbar()
    }

    val openExternalUrl: (String) -> Unit = { url ->
        runCatching {
            CustomTabsIntent.Builder().build().launchUrl(ctx, Uri.parse(url))
        }.onFailure {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    val topDestinations = remember {
        listOf(
            TopNavItem(GameLibraryRoute, R.string.nav_library, Icons.Filled.SportsEsports, "nav_library"),
            TopNavItem(BoosterRoute, R.string.nav_booster, Icons.Filled.RocketLaunch, "nav_booster"),
            TopNavItem(ToolsRoute, R.string.nav_tools, Icons.Filled.Tune, "nav_tools")
        )
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    val isDownloadsScreen = currentDest?.hasRoute(DownloadsRoute::class) == true
    val isDriversScreen = currentDest?.hasRoute(ComponentsRoute::class) == true
    val isConfigsScreen = currentDest?.hasRoute(ConfigsRoute::class) == true
    val isSubScreen = isDownloadsScreen || isDriversScreen || isConfigsScreen

    fun navigateTop(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    if (!isDownloadsScreen) {
                        val barTitle = when {
                            isDriversScreen -> stringResource(R.string.nav_components)
                            isConfigsScreen -> stringResource(R.string.nav_configs)
                            else -> stringResource(R.string.app_name)
                        }
                        TopAppBar(
                            title = { Text(barTitle) },
                            navigationIcon = {
                                if (isDriversScreen || isConfigsScreen) {
                                    IconButton(
                                        onClick = { navController.popBackStack() },
                                        modifier = Modifier.testTag("top_back_button")
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowBack,
                                            contentDescription = stringResource(R.string.cd_back)
                                        )
                                    }
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background
                            ),
                            actions = {
                                IconButton(
                                    onClick = { showPerformanceSidebar = !showPerformanceSidebar },
                                    modifier = Modifier.testTag("open_performance_sidebar_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Speed,
                                        contentDescription = "Open Performance Sidebar Overlay",
                                        tint = if (showPerformanceSidebar || hudDetailedConfig.overlayEnabled) HudNeonGreen else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                if (activeDownloadCount > 0) {
                                    DownloadsHeaderButton(
                                        activeCount = activeDownloadCount,
                                        onClick = { navController.navigate(DownloadsRoute) }
                                    )
                                }
                            }
                        )
                    }
                },
                bottomBar = {
                    if (!useRail && !isSubScreen) {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                            topDestinations.forEach { item ->
                                val selected = currentDest?.hasRoute(item.route::class) == true
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTop(item.route) },
                                    icon = { Icon(item.icon, contentDescription = null) },
                                    label = { Text(stringResource(item.labelRes)) },
                                    modifier = Modifier.testTag(item.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail && !isSubScreen) {
                        NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                            topDestinations.forEach { item ->
                                val selected = currentDest?.hasRoute(item.route::class) == true
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTop(item.route) },
                                    icon = { Icon(item.icon, contentDescription = null) },
                                    label = { Text(stringResource(item.labelRes)) },
                                    modifier = Modifier.testTag(item.testTag)
                                )
                            }
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = GameLibraryRoute,
                        modifier = Modifier.weight(1f)
                    ) {
                        composable<GameLibraryRoute> {
                            GameLibraryScreen(
                                installedApps = installedApps,
                                allLaunchableApps = allLaunchableApps,
                                savedProfiles = savedGameProfiles,
                                activeProfile = gsfgProfile,
                                graphicsEnhancement = graphicsEnhancement,
                                telemetry = telemetry,
                                deviceCaps = deviceCaps,
                                privilegeStatus = privilegeStatus,
                                includeAllApps = includeAllApps,
                                lastBoostSummary = lastBoostSummary,
                                onSelectApp = vm::selectGsfgApp,
                                onBoostAndLaunchApp = { app -> vm.boostAndLaunchApp(activity, app) },
                                onMaxOutApp = { app ->
                                    vm.selectGsfgApp(app.packageName, app.label)
                                    vm.maxOutGsfg(activity)
                                },
                                onOpenGameSettings = { app ->
                                    vm.selectGsfgApp(app.packageName, app.label)
                                    vm.loadPerGameConfig(app.packageName, app.label)
                                    settingsTargetApp = app
                                },
                                onTogglePinApp = vm::togglePinApp,
                                onRefreshApps = { vm.refreshInstalledApps(includeAllApps) },
                                onToggleIncludeAllApps = vm::refreshInstalledApps,
                                onUpdateProfile = { transform -> vm.updateGsfgProfile(activity, transform) }
                            )
                        }
                        composable<BoosterRoute> {
                            BoosterScreen(
                                profile = gsfgProfile,
                                graphicsEnhancement = graphicsEnhancement,
                                deviceCaps = deviceCaps,
                                privilegeStatus = privilegeStatus,
                                telemetry = telemetry,
                                installedApps = installedApps,
                                savedProfiles = savedGameProfiles,
                                includeAllApps = includeAllApps,
                                onMaxOutGsfg = { vm.maxOutGsfg(activity) },
                                gameModeStatus = gameModeStatus,
                                gameModeBusy = gameModeBusy,
                                onApplyShizukuGameMode = vm::applyShizukuGameMode,
                                onVerifyShizukuPrivilege = vm::verifyShizukuPrivilege,
                                onApplyPreset = { preset -> vm.applyGsfgPreset(activity, preset) },
                                onUpdateProfile = { transform -> vm.updateGsfgProfile(activity, transform) },
                                onSelectApp = vm::selectGsfgApp,
                                onBoostAndLaunchApp = { app -> vm.boostAndLaunchApp(activity, app) },
                                onToggleIncludeAllApps = vm::refreshInstalledApps,
                                onRefreshApps = { vm.refreshInstalledApps(includeAllApps) },
                                onOpenPerformanceSidebar = { showPerformanceSidebar = true }
                            )
                        }
                        composable<ToolsRoute> {
                            ToolsScreen(
                                telemetry = telemetry,
                                profile = gsfgProfile,
                                privilegeStatus = privilegeStatus,
                                hudOpacity = hudOpacity,
                                hudVertical = hudVertical,
                                hudExtraDetailed = hudExtraDetailed,
                                hudKonkrStyle = hudKonkrStyle,
                                perGameConfig = perGameConfig,
                                useExternalSd = useExternalSd,
                                voiceState = voiceState,
                                onSetHudOpacity = vm::setHudOpacity,
                                onSetHudVertical = vm::setHudVertical,
                                onSetHudExtraDetailed = vm::setHudExtraDetailed,
                                onSetHudKonkrStyle = vm::setHudKonkrStyle,
                                onUpdatePerGameConfig = vm::updatePerGameConfig,
                                onTestHaptic = vm::triggerTestHapticPulse,
                                onSetUseExternalSd = vm::setUseExternalSd,
                                onUpdateVoiceNick = vm::updateVoiceNickname,
                                onUpdateVoiceRoom = vm::updateVoiceRoomCode,
                                onClaimVoiceNick = vm::claimVoiceNickname,
                                onJoinVoiceRoom = { openExternalUrl(vm.buildVoiceRoomUrl()) },
                                onOpenDrivers = { navController.navigate(ComponentsRoute) },
                                onOpenConfigs = {
                                    configsInitialSubTab = 0
                                    navController.navigate(ConfigsRoute)
                                },
                                onOpenPerformanceSidebar = { showPerformanceSidebar = true },
                                onCopyAdbCommand = vm::copyAdbInterventionToClipboard
                            )
                        }
                        composable<ComponentsRoute> {
                            ComponentsScreen(
                                installed = installedComponents,
                                selectedRepo = selectedRepo,
                                repoAssetsState = repoAssets,
                                onInjectArchive = vm::injectLocalArchive,
                                onBackup = vm::backupComponent,
                                onRestore = vm::restoreComponent,
                                onRemove = vm::removeComponent,
                                onRemoveAllManaged = vm::removeAllManagedComponents,
                                onOpenRepo = vm::openRepo,
                                onCloseRepo = vm::closeRepo,
                                onDownloadAsset = vm::downloadRemoteAsset
                            )
                        }
                        composable<ConfigsRoute> {
                            ConfigsScreen(
                                communityGamesState = communityGames,
                                selectedGame = selectedCommunityGame,
                                gameConfigsState = gameConfigs,
                                selectedDetail = selectedConfigDetail,
                                myUploads = myUploads,
                                perGameConfig = perGameConfig,
                                deviceSoc = telemetry.socName,
                                initialSubTab = configsInitialSubTab,
                                onRefreshGames = vm::refreshCommunityGames,
                                onSelectCommunityGame = { g -> vm.openCommunityGame(g, false) },
                                onCloseCommunityGame = vm::closeCommunityGame,
                                onOpenConfigDetail = vm::openConfigDetail,
                                onCloseConfigDetail = vm::closeConfigDetail,
                                onVoteConfig = vm::voteSelectedConfig,
                                onReportConfig = vm::reportSelectedConfig,
                                onSubmitComment = vm::submitComment,
                                onApplyConfig = vm::applySelectedCommunityConfig,
                                onUpdatePerGameConfig = vm::updatePerGameConfig,
                                onUploadConfig = vm::uploadCurrentConfigToCommunity,
                                onUpdateUploadDesc = vm::updateMyUploadDescription,
                                onDeleteUpload = vm::deleteMyUpload
                            )
                        }
                        composable<DownloadsRoute> {
                            DownloadsScreen(
                                tasks = downloadTasks,
                                onBack = { navController.popBackStack() },
                                onCancelTask = vm::cancelDownload,
                                onClearCompleted = vm::clearCompletedDownloads
                            )
                        }
                    }
                }
            }
        }

        val cornerAlign = when (hudDetailedConfig.corner) {
            OverlayCorner.TOP_LEFT -> Alignment.TopStart
            OverlayCorner.TOP_RIGHT -> Alignment.TopEnd
            OverlayCorner.BOTTOM_LEFT -> Alignment.BottomStart
            OverlayCorner.BOTTOM_RIGHT -> Alignment.BottomEnd
        }

        AnimatedVisibility(
            visible = hudDetailedConfig.overlayEnabled && !boostOverlay.active,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(cornerAlign)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(
                    start = 10.dp,
                    end = 10.dp,
                    top = 58.dp,
                    bottom = if (isSubScreen) 12.dp else 84.dp
                )
        ) {
            CornerOverlayHud(
                telemetry = telemetry,
                frameStats = frameStats,
                baseline = baselineSnapshot,
                profile = gsfgProfile,
                graphicsEnhancement = graphicsEnhancement,
                hudConfig = hudDetailedConfig,
                onCycleCorner = vm::cycleOverlayCorner,
                onOpenSidebar = { showPerformanceSidebar = true }
            )
        }

        AnimatedVisibility(
            visible = showPerformanceSidebar,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            PerformanceSidebarOverlay(
                profile = gsfgProfile,
                graphicsEnhancement = graphicsEnhancement,
                hudConfig = hudDetailedConfig,
                runningProcesses = runningProcesses,
                activeThreads = activeThreads,
                onDismiss = { showPerformanceSidebar = false },
                onJumpToGames = { navigateTop(GameLibraryRoute) },
                onJumpToSettings = { navigateTop(ToolsRoute) },
                onJumpToDrivers = { navController.navigate(ComponentsRoute) },
                onSetGpuPassthrough = { enabled -> vm.setGpuPassthrough(activity, enabled) },
                onToggleFrameGen = { enabled -> vm.updateGsfgProfile(activity) { it.copy(enabled = enabled) } },
                onSetMultiplier = { mult -> vm.setGsfgMultiplier(activity, mult) },
                onApplyPreset = { preset -> vm.applyGsfgPreset(activity, preset) },
                onUpdateGraphics = { transform -> vm.updateGraphicsEnhancement(activity, transform) },
                onUpdateHudConfig = vm::updateHudDetailedConfig,
                onCaptureBaseline = vm::captureBaselineSnapshot,
                onRefreshProcesses = vm::refreshProcessManager,
                onKillProcess = vm::killBackgroundProcess
            )
        }

        AnimatedVisibility(
            visible = boostOverlay.active,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            BoostLaunchOverlay(state = boostOverlay)
        }
    }

    settingsTargetApp?.let { targetApp ->
        GameSettingsSheet(
            appName = targetApp.label,
            profile = gsfgProfile,
            deviceCaps = deviceCaps,
            telemetry = telemetry,
            perGameConfig = perGameConfig,
            hudOpacity = hudOpacity,
            hudVertical = hudVertical,
            hudExtraDetailed = hudExtraDetailed,
            onDismiss = { settingsTargetApp = null },
            onMaxOut = { vm.maxOutGsfg(activity) },
            onApplyPreset = { preset -> vm.applyGsfgPreset(activity, preset) },
            onUpdateProfile = { transform -> vm.updateGsfgProfile(activity, transform) },
            onUpdatePerGameConfig = vm::updatePerGameConfig,
            onTestHaptic = vm::triggerTestHapticPulse,
            onSetHudOpacity = vm::setHudOpacity,
            onSetHudVertical = vm::setHudVertical,
            onSetHudExtraDetailed = vm::setHudExtraDetailed,
            onPlayGame = {
                settingsTargetApp = null
                vm.boostAndLaunchApp(activity, targetApp)
            }
        )
    }
}

@Composable
private fun BoostLaunchOverlay(state: BoostOverlayState) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.78f))
            .testTag("boost_launch_overlay"),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .padding(24.dp)
                .widthIn(max = 360.dp)
                .fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.5.dp, EmberOrange)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = HudNeonGreen,
                    modifier = Modifier.size(36.dp)
                )
                Text(
                    text = "Boosting ${state.appName}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = state.stageLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(2.dp))
                LinearProgressIndicator(
                    progress = { state.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = EmberOrange
                )
            }
        }
    }
}
