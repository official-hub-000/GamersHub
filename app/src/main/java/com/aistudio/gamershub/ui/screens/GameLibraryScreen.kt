package com.aistudio.gamershub.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.aistudio.gamershub.R
import com.aistudio.gamershub.data.local.DeviceGraphicsCapabilities
import com.aistudio.gamershub.data.local.GsfgProfile
import com.aistudio.gamershub.data.local.InstalledGameApp
import com.aistudio.gamershub.data.local.PrivilegeStatus
import com.aistudio.gamershub.data.model.GraphicsEnhancementConfig
import com.aistudio.gamershub.data.model.HardwareTelemetry
import com.aistudio.gamershub.ui.components.GsfgGlShowcase
import com.aistudio.gamershub.ui.components.HubCard
import com.aistudio.gamershub.ui.components.PillBadge
import com.aistudio.gamershub.ui.theme.ElectricViolet
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.FreePromoGreen
import com.aistudio.gamershub.ui.theme.HudNeonGreen
import com.aistudio.gamershub.ui.theme.NeonCyan
import com.aistudio.gamershub.ui.theme.WarningAmber
import kotlin.math.roundToInt

private enum class LibraryFilter(val label: String) {
    ALL("My Games"),
    BOOSTED("GSFG Boosted"),
    RECENT("Recent")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GameLibraryScreen(
    installedApps: List<InstalledGameApp>,
    allLaunchableApps: List<InstalledGameApp>,
    savedProfiles: Map<String, GsfgProfile>,
    activeProfile: GsfgProfile,
    graphicsEnhancement: GraphicsEnhancementConfig,
    telemetry: HardwareTelemetry,
    deviceCaps: DeviceGraphicsCapabilities,
    privilegeStatus: PrivilegeStatus,
    includeAllApps: Boolean,
    lastBoostSummary: String?,
    onSelectApp: (String, String) -> Unit,
    onBoostAndLaunchApp: (InstalledGameApp) -> Unit,
    onMaxOutApp: (InstalledGameApp) -> Unit,
    onOpenGameSettings: (InstalledGameApp) -> Unit,
    onTogglePinApp: (InstalledGameApp) -> Unit,
    onRefreshApps: () -> Unit,
    onToggleIncludeAllApps: (Boolean) -> Unit,
    onUpdateProfile: ((GsfgProfile) -> GsfgProfile) -> Unit
) {
    var selectedPkg by remember { mutableStateOf<String?>(null) }
    var activeFilter by remember { mutableStateOf(LibraryFilter.ALL) }
    var showAppPicker by remember { mutableStateOf(false) }
    var showBenchmark by remember { mutableStateOf(false) }

    val sortedLibrary = remember(installedApps, savedProfiles) {
        installedApps.sortedWith(
            compareByDescending<InstalledGameApp> { savedProfiles[it.packageName]?.lastPlayedAt ?: 0L }
                .thenByDescending { it.isPinned }
                .thenByDescending { it.isGameCategory }
                .thenBy { it.isSystemApp }
                .thenBy { it.label.lowercase() }
        )
    }

    val filteredLibrary = remember(sortedLibrary, savedProfiles, activeFilter) {
        when (activeFilter) {
            LibraryFilter.ALL -> sortedLibrary
            LibraryFilter.BOOSTED -> sortedLibrary.filter { app ->
                val p = savedProfiles[app.packageName]
                p != null && (p.enabled || p.boostCount > 0)
            }
            LibraryFilter.RECENT -> sortedLibrary.filter { app ->
                (savedProfiles[app.packageName]?.lastPlayedAt ?: 0L) > 0L
            }
        }
    }

    val featuredApp = remember(sortedLibrary, selectedPkg) {
        sortedLibrary.firstOrNull { it.packageName == selectedPkg } ?: sortedLibrary.firstOrNull()
    }

    LaunchedEffect(featuredApp?.packageName) {
        if (featuredApp != null && activeProfile.packageName != featuredApp.packageName) {
            onSelectApp(featuredApp.packageName, featuredApp.label)
        }
    }

    val recentGames = remember(sortedLibrary, savedProfiles) {
        sortedLibrary.filter { (savedProfiles[it.packageName]?.lastPlayedAt ?: 0L) > 0L }.take(8)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columnCount = when {
            maxWidth >= 900.dp -> 4
            maxWidth >= 580.dp -> 3
            else -> 2
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("game_library_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                ConsoleTelemetryStrip(
                    telemetry = telemetry,
                    deviceCaps = deviceCaps,
                    privilegeStatus = privilegeStatus,
                    lastBoostSummary = lastBoostSummary,
                    onRefreshApps = onRefreshApps
                )
            }

            item {
                if (featuredApp != null) {
                    val featuredProfile = if (activeProfile.packageName == featuredApp.packageName) {
                        activeProfile
                    } else {
                        savedProfiles[featuredApp.packageName]
                            ?: GsfgProfile(packageName = featuredApp.packageName, appName = featuredApp.label)
                    }
                    FeaturedGameHeroCard(
                        app = featuredApp,
                        profile = featuredProfile,
                        onPlay = { onBoostAndLaunchApp(featuredApp) },
                        onOpenSettings = { onOpenGameSettings(featuredApp) },
                        onMaxOut = { onMaxOutApp(featuredApp) },
                        onTogglePin = { onTogglePinApp(featuredApp) },
                        onToggleAiFrameGen = {
                            onUpdateProfile { it.copy(enabled = !it.enabled) }
                        },
                        onCycleQuality = {
                            val nextTier = if (featuredProfile.graphicsQualityTier == "Max Ultra") "1080p Balanced" else "Max Ultra"
                            onUpdateProfile { it.copy(graphicsQualityTier = nextTier) }
                        },
                        onOpenBenchmark = { showBenchmark = true }
                    )
                } else {
                    EmptyLibraryHeroCard(
                        totalDeviceApps = allLaunchableApps.size,
                        onAddGames = { showAppPicker = true },
                        onScanAllApps = { onToggleIncludeAllApps(true) },
                        onOpenBenchmark = { showBenchmark = true }
                    )
                }
            }

            item {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LibraryFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = activeFilter == filter,
                            onClick = { activeFilter = filter },
                            label = { Text(filter.label) },
                            modifier = Modifier.testTag("library_filter_${filter.name.lowercase()}")
                        )
                    }
                    FilterChip(
                        selected = includeAllApps,
                        onClick = { onToggleIncludeAllApps(!includeAllApps) },
                        label = { Text(if (includeAllApps) "All Apps (${allLaunchableApps.size})" else "Games Only") },
                        modifier = Modifier.testTag("library_include_all_toggle")
                    )
                    OutlinedButton(
                        onClick = { showAppPicker = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("add_app_library_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Add App / Game")
                    }
                    OutlinedButton(
                        onClick = { showBenchmark = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("open_gsfg_benchmark_button")
                    ) {
                        Icon(Icons.Filled.Speed, contentDescription = null, tint = HudNeonGreen)
                        Spacer(Modifier.width(4.dp))
                        Text("FPS Test")
                    }
                }
            }

            if (recentGames.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Quick Launch",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(recentGames, key = { "recent_${it.packageName}" }) { app ->
                                val p = savedProfiles[app.packageName]
                                QuickLaunchTile(
                                    app = app,
                                    profile = p,
                                    selected = featuredApp?.packageName == app.packageName,
                                    onClick = {
                                        selectedPkg = app.packageName
                                        onSelectApp(app.packageName, app.label)
                                    },
                                    onPlay = { onBoostAndLaunchApp(app) }
                                )
                            }
                        }
                    }
                }
            }

            if (filteredLibrary.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Android Game Vault (${filteredLibrary.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Tap card to focus, gear to tune",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                val chunkedRows = filteredLibrary.chunked(columnCount)
                items(chunkedRows.size, key = { "row_$it" }) { rowIdx ->
                    val rowApps = chunkedRows[rowIdx]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowApps.forEach { app ->
                            val isSelected = featuredApp?.packageName == app.packageName
                            val appProfile = if (activeProfile.packageName == app.packageName) {
                                activeProfile
                            } else {
                                savedProfiles[app.packageName]
                            }
                            GameCoverTile(
                                app = app,
                                profile = appProfile,
                                selected = isSelected,
                                onSelect = {
                                    selectedPkg = app.packageName
                                    onSelectApp(app.packageName, app.label)
                                },
                                onOpenSettings = {
                                    selectedPkg = app.packageName
                                    onOpenGameSettings(app)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(columnCount - rowApps.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            } else if (featuredApp != null) {
                item {
                    HubCard {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "No games match \"${activeFilter.label}\"",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Launch a game or switch back to My Games to view your full Android library.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = { activeFilter = LibraryFilter.ALL },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Show My Games")
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showAppPicker) {
        AppPickerModal(
            allApps = allLaunchableApps,
            onTogglePin = onTogglePinApp,
            onDismiss = { showAppPicker = false }
        )
    }

    if (showBenchmark) {
        LiveGsfgBenchmarkModal(
            profile = activeProfile,
            graphicsEnhancement = graphicsEnhancement,
            deviceCaps = deviceCaps,
            onUpdateProfile = onUpdateProfile,
            onDismiss = { showBenchmark = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConsoleTelemetryStrip(
    telemetry: HardwareTelemetry,
    deviceCaps: DeviceGraphicsCapabilities,
    privilegeStatus: PrivilegeStatus,
    lastBoostSummary: String?,
    onRefreshApps: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PillBadge(
                        text = if (privilegeStatus.hasRoot) "Root Boost" else "GSFG 1.1 Ready",
                        color = if (privilegeStatus.hasRoot) HudNeonGreen else NeonCyan
                    )
                    PillBadge(text = "CPU ${telemetry.cpuUsagePct}%", color = EmberOrange)
                    PillBadge(text = "${deviceCaps.activeRefreshRateHz.roundToInt()} Hz", color = HudNeonGreen)
                    PillBadge(text = "${deviceCaps.availableMemoryMb} MB Free", color = WarningAmber)
                }
                IconButton(
                    onClick = onRefreshApps,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("library_refresh_button")
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.cd_refresh))
                }
            }
            if (!lastBoostSummary.isNullOrBlank()) {
                Text(
                    text = lastBoostSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = HudNeonGreen
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeaturedGameHeroCard(
    app: InstalledGameApp,
    profile: GsfgProfile,
    onPlay: () -> Unit,
    onOpenSettings: () -> Unit,
    onMaxOut: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleAiFrameGen: () -> Unit,
    onCycleQuality: () -> Unit,
    onOpenBenchmark: () -> Unit
) {
    val iconBmp = remember(app.packageName) {
        runCatching { app.icon?.toBitmap(160, 160)?.asImageBitmap() }.getOrNull()
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("featured_game_hero_card"),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, EmberOrange.copy(alpha = 0.55f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(id = R.drawable.img_hero_hub),
                contentDescription = stringResource(R.string.cd_app_hero),
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.background.copy(alpha = 0.62f),
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                                MaterialTheme.colorScheme.surface
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier.size(72.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.5.dp, EmberOrange.copy(alpha = 0.7f))
                    ) {
                        if (iconBmp != null) {
                            Image(
                                bitmap = iconBmp,
                                contentDescription = "${app.label} icon",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                Icon(
                                    imageVector = Icons.Filled.SportsEsports,
                                    contentDescription = "${app.label} icon",
                                    tint = EmberOrange,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (app.isGameCategory) "ANDROID GAME" else "GAMING PROFILE",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmberOrange,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = app.label,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = app.packageName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(
                        onClick = onTogglePin,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("library_pin_featured_button")
                    ) {
                        Icon(
                            imageVector = if (app.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                            contentDescription = if (app.isPinned) "Unpin from GameHub" else "Pin to GameHub",
                            tint = if (app.isPinned) EmberOrange else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = profile.enabled,
                        onClick = onToggleAiFrameGen,
                        leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(if (profile.enabled) "AI Frame Gen 2x: ON" else "AI Frame Gen: OFF") },
                        modifier = Modifier.testTag("hero_toggle_ai_fg")
                    )
                    FilterChip(
                        selected = profile.graphicsQualityTier == "Max Ultra",
                        onClick = onCycleQuality,
                        label = { Text("Graphics: ${profile.graphicsQualityTier}") },
                        modifier = Modifier.testTag("hero_toggle_quality")
                    )
                    PillBadge(
                        text = "${profile.preferredRefreshHz.roundToInt()} Hz",
                        color = HudNeonGreen
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onPlay,
                        colors = ButtonDefaults.buttonColors(containerColor = EmberOrange),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .widthIn(min = 148.dp)
                            .testTag("library_play_button")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("BOOST & PLAY", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = onMaxOut,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("library_max_boost_button")
                    ) {
                        Icon(Icons.Filled.RocketLaunch, contentDescription = null, tint = ElectricViolet)
                        Spacer(Modifier.width(6.dp))
                        Text("Max All")
                    }

                    OutlinedButton(
                        onClick = onOpenBenchmark,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("hero_benchmark_button")
                    ) {
                        Icon(Icons.Filled.Speed, contentDescription = null, tint = HudNeonGreen)
                        Spacer(Modifier.width(6.dp))
                        Text("GPU 2x Preview")
                    }

                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("library_game_settings_button")
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = "Game Settings")
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryHeroCard(
    totalDeviceApps: Int,
    onAddGames: () -> Unit,
    onScanAllApps: () -> Unit,
    onOpenBenchmark: () -> Unit
) {
    HubCard(borderColor = ElectricViolet.copy(alpha = 0.5f)) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_library),
                contentDescription = stringResource(R.string.cd_empty_library),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(MaterialTheme.shapes.medium)
            )
            Text(
                text = "Your Android GameHub Vault is Ready",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Found $totalDeviceApps launchable apps on this device, with 0 tagged as Play Store CATEGORY_GAME yet. Tap Show All Apps to load them immediately, pin your favorites, or run the live GSFG 1.1 FPS & Display Benchmark.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onScanAllApps,
                    colors = ButtonDefaults.buttonColors(containerColor = EmberOrange),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("empty_scan_all_button")
                ) {
                    Text("Load Device Apps ($totalDeviceApps)")
                }
                OutlinedButton(
                    onClick = onAddGames,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("empty_add_games_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Pick Apps")
                }
            }
            OutlinedButton(
                onClick = onOpenBenchmark,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("empty_run_benchmark_button")
            ) {
                Icon(Icons.Filled.Speed, contentDescription = null, tint = HudNeonGreen)
                Spacer(Modifier.width(6.dp))
                Text("Run Live GSFG 1.1 Frame-Rate Test")
            }
        }
    }
}

@Composable
private fun QuickLaunchTile(
    app: InstalledGameApp,
    profile: GsfgProfile?,
    selected: Boolean,
    onClick: () -> Unit,
    onPlay: () -> Unit
) {
    val iconBmp = remember(app.packageName) {
        runCatching { app.icon?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull()
    }
    Card(
        modifier = Modifier
            .width(196.dp)
            .clickable(onClick = onClick)
            .testTag("quick_launch_tile_${app.packageName}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.surfaceVariant
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) EmberOrange else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                if (iconBmp != null) {
                    Image(
                        bitmap = iconBmp,
                        contentDescription = "${app.label} icon",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Icon(Icons.Filled.SportsEsports, contentDescription = null, tint = EmberOrange)
                    }
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (profile?.enabled == true) {
                        "GSFG ${if (profile.targetFps == 0) "Max" else "${profile.targetFps} FPS"}"
                    } else {
                        "Ready"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (profile?.enabled == true) HudNeonGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            IconButton(
                onClick = onPlay,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("quick_play_${app.packageName}")
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Launch ${app.label}", tint = EmberOrange)
            }
        }
    }
}

@Composable
private fun GameCoverTile(
    app: InstalledGameApp,
    profile: GsfgProfile?,
    selected: Boolean,
    onSelect: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val iconBmp = remember(app.packageName) {
        runCatching { app.icon?.toBitmap(144, 144)?.asImageBitmap() }.getOrNull()
    }
    val gsfgOn = profile?.enabled == true

    Card(
        modifier = modifier
            .clickable(onClick = onSelect)
            .testTag("game_cover_card_${app.packageName}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.surfaceVariant
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) EmberOrange else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Surface(
                    modifier = Modifier.size(56.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(
                        1.dp,
                        if (gsfgOn) HudNeonGreen.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                    )
                ) {
                    if (iconBmp != null) {
                        Image(
                            bitmap = iconBmp,
                            contentDescription = "${app.label} icon",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Icon(
                                imageVector = Icons.Filled.SportsEsports,
                                contentDescription = "${app.label} icon",
                                tint = EmberOrange
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("game_tile_settings_${app.packageName}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = "Settings for ${app.label}",
                        tint = if (selected) EmberOrange else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                text = app.label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PillBadge(
                    text = if (gsfgOn) "GSFG 2x" else if (app.isGameCategory) "GAME" else "APP",
                    color = if (gsfgOn) HudNeonGreen else if (app.isGameCategory) NeonCyan else ElectricViolet
                )
                if (profile != null) {
                    Text(
                        text = if (profile.targetFps == 0) "Max" else "${profile.targetFps}fps",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppPickerModal(
    allApps: List<InstalledGameApp>,
    onTogglePin: (InstalledGameApp) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    val filtered = remember(allApps, query) {
        val q = query.trim()
        if (q.isEmpty()) allApps else {
            allApps.filter {
                it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .testTag("app_picker_modal"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Add Android Games & Apps", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Pin any installed app (${allApps.size} available) to your GameHub vault",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("close_app_picker_button")
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close app picker")
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                placeholder = { Text("Search installed packages...") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("app_picker_search")
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { "pick_${it.packageName}" }) { app ->
                    val bmp = remember(app.packageName) {
                        runCatching { app.icon?.toBitmap(84, 84)?.asImageBitmap() }.getOrNull()
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onTogglePin(app) }
                            .testTag("picker_toggle_${app.packageName}"),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(
                            1.dp,
                            if (app.isPinned) EmberOrange.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                modifier = Modifier.size(40.dp),
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = "${app.label} icon",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                        Icon(Icons.Filled.SportsEsports, contentDescription = null, tint = EmberOrange)
                                    }
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (app.isGameCategory) {
                                PillBadge(text = "GAME", color = NeonCyan)
                            } else if (!app.isSystemApp) {
                                PillBadge(text = "USER", color = ElectricViolet)
                            } else {
                                PillBadge(text = "SYS", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(
                                imageVector = if (app.isPinned) Icons.Filled.CheckCircle else Icons.Filled.Add,
                                contentDescription = if (app.isPinned) "Pinned" else "Add to GameHub",
                                tint = if (app.isPinned) EmberOrange else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveGsfgBenchmarkModal(
    profile: GsfgProfile,
    graphicsEnhancement: GraphicsEnhancementConfig,
    deviceCaps: DeviceGraphicsCapabilities,
    onUpdateProfile: ((GsfgProfile) -> GsfgProfile) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .testTag("gsfg_live_benchmark_modal"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("GSFG 1.1 Live GPU Preview", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Compare Before vs After Graphics + ${profile.multiplier}x AI Frame Gen",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("close_benchmark_button")
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close benchmark")
                }
            }

            GsfgGlShowcase(
                gsfgEnabled = profile.enabled,
                multiplier = profile.multiplier,
                gpuPassthrough = profile.gpuPassthrough,
                qualityTier = profile.graphicsQualityTier,
                graphicsEnhancement = graphicsEnhancement,
                targetRefreshHz = profile.preferredRefreshHz.coerceAtLeast(deviceCaps.activeRefreshRateHz),
                onToggleMode = { enabled, tier ->
                    onUpdateProfile {
                        it.copy(
                            enabled = enabled,
                            graphicsQualityTier = tier,
                            flowScale = if (enabled) 1.0f else 0.5f
                        )
                    }
                }
            )
        }
    }
}
