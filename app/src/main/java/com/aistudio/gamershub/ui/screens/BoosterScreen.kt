package com.aistudio.gamershub.ui.screens

import android.app.Activity
import android.graphics.drawable.Drawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.aistudio.gamershub.data.model.FrameGenPreset
import com.aistudio.gamershub.data.model.GraphicsEnhancementConfig
import com.aistudio.gamershub.data.model.HardwareTelemetry
import com.aistudio.gamershub.ui.components.GsfgGlShowcase
import com.aistudio.gamershub.ui.components.HubCard
import com.aistudio.gamershub.ui.components.PillBadge
import com.aistudio.gamershub.ui.components.TelemetryStatTile
import com.aistudio.gamershub.ui.theme.ElectricViolet
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.FreePromoGreen
import com.aistudio.gamershub.ui.theme.HudNeonGreen
import com.aistudio.gamershub.ui.theme.NeonCyan
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoosterScreen(
    profile: GsfgProfile,
    graphicsEnhancement: GraphicsEnhancementConfig,
    deviceCaps: DeviceGraphicsCapabilities,
    privilegeStatus: PrivilegeStatus,
    telemetry: HardwareTelemetry,
    installedApps: List<InstalledGameApp>,
    savedProfiles: Map<String, GsfgProfile>,
    includeAllApps: Boolean,
    onMaxOutGsfg: () -> Unit,
    gameModeStatus: String,
    gameModeBusy: Boolean,
    onApplyShizukuGameMode: (Boolean) -> Unit,
    onVerifyShizukuPrivilege: () -> Unit,
    onApplyPreset: (FrameGenPreset) -> Unit,
    onUpdateProfile: ((GsfgProfile) -> GsfgProfile) -> Unit,
    onSelectApp: (String, String) -> Unit,
    onBoostAndLaunchApp: (InstalledGameApp) -> Unit,
    onToggleIncludeAllApps: (Boolean) -> Unit,
    onRefreshApps: () -> Unit,
    onOpenPerformanceSidebar: () -> Unit
) {
    var appQuery by remember { mutableStateOf("") }

    val filteredApps = remember(installedApps, appQuery) {
        if (appQuery.isBlank()) installedApps
        else installedApps.filter {
            it.label.contains(appQuery, ignoreCase = true) ||
                it.packageName.contains(appQuery, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("booster_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // ── One-Tap AI Booster Hero ──────────────────────────────────────────
        item {
            Box(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_gsfg_booster),
                    contentDescription = stringResource(R.string.cd_gsfg_hero),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.35f),
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.94f)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PillBadge(
                            text = if (profile.enabled) "GSFG • PROFILE ONLY" else "GSFG • OFF",
                            color = if (profile.enabled) HudNeonGreen else EmberOrange
                        )
                        PillBadge(
                            text = if (privilegeStatus.hasRoot) "Root Boost" else "${deviceCaps.activeRefreshRateHz.toInt()} Hz",
                            color = NeonCyan
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "AI Frame Gen & Max Booster",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "${profile.appName} • ${profile.graphicsQualityTier}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onMaxOutGsfg,
                            colors = ButtonDefaults.buttonColors(containerColor = EmberOrange),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("gsfg_max_boost_button")
                        ) {
                            Icon(Icons.Filled.RocketLaunch, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Save max profile", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onOpenPerformanceSidebar,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("booster_open_sidebar_btn")
                        ) {
                            Text("Sidebar")
                        }
                        if (profile.packageName != GsfgProfile.GLOBAL_PACKAGE) {
                            OutlinedButton(
                                onClick = { onSelectApp(GsfgProfile.GLOBAL_PACKAGE, "Global GSFG 1.1 Engine") },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("gsfg_global_profile_btn")
                            ) {
                                Text("Global")
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Profiles and the animation below are previews only. GSFG and graphics settings are not connected to other Android games.",
                modifier = Modifier.widthIn(max = 960.dp).padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }

        item {
            HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Android Game Mode via Shizuku", style = MaterialTheme.typography.titleMedium)
                    Text("Select a game below, start Shizuku, then request performance mode. Device and game support varies; this does not enable frame generation.", style = MaterialTheme.typography.bodySmall)
                    Text("Selected: ${profile.appName}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onApplyShizukuGameMode(true) }, enabled = !gameModeBusy && profile.packageName != GsfgProfile.GLOBAL_PACKAGE) {
                            Text("Performance")
                        }
                        OutlinedButton(onClick = { onApplyShizukuGameMode(false) }, enabled = !gameModeBusy && profile.packageName != GsfgProfile.GLOBAL_PACKAGE) {
                            Text("Standard")
                        }
                    }
                    OutlinedButton(onClick = onVerifyShizukuPrivilege, enabled = !gameModeBusy) {
                        Text("Check Shizuku root access")
                    }
                    if (gameModeStatus.isNotEmpty()) Text(gameModeStatus, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // In-app graphics demonstration; it does not process frames from other apps.
        item {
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
                },
                modifier = Modifier.widthIn(max = 960.dp)
            )
        }

        // ── Simple 3-Step Boost Controls ─────────────────────────────────────
        item {
            HubCard(
                modifier = Modifier.widthIn(max = 960.dp),
                borderColor = ElectricViolet.copy(alpha = 0.5f)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ElectricViolet)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("GSFG 1.1 AI Frame Gen (2x)", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Smooths motion & doubles output frame rate",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = profile.enabled,
                            onCheckedChange = { enabled -> onUpdateProfile { it.copy(enabled = enabled) } },
                            modifier = Modifier.testTag("gsfg_enable_switch")
                        )
                    }

                    Text("Frame Gen Mode", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            FrameGenPreset.OFF to "Off",
                            FrameGenPreset.BALANCED to "Balanced 2x",
                            FrameGenPreset.MAX to "Max 120 FPS"
                        ).forEach { (preset, label) ->
                            val selected = if (!preset.enabled) !profile.enabled else {
                                profile.enabled && kotlin.math.abs(profile.flowScale - preset.flowScale) < 0.1f
                            }
                            FilterChip(
                                selected = selected,
                                onClick = { onApplyPreset(preset) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("gsfg_preset_${preset.name.lowercase()}")
                            )
                        }
                    }

                    Text("Graphics Quality", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "720p Perf" to "Speed (720p)",
                            "1080p Balanced" to "HD (1080p)",
                            "Max Ultra" to "Max Ultra"
                        ).forEach { (tier, label) ->
                            FilterChip(
                                selected = profile.graphicsQualityTier == tier ||
                                    (tier == "Max Ultra" && profile.graphicsQualityTier == "Native Ultra"),
                                onClick = { onUpdateProfile { it.copy(graphicsQualityTier = tier) } },
                                label = { Text(label) },
                                modifier = Modifier.testTag("booster_tier_${tier.lowercase().replace(" ", "_")}")
                            )
                        }
                    }

                    Text("Target FPS & Refresh Rate", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(60, 90, 120, 0).forEach { cap ->
                            FilterChip(
                                selected = profile.targetFps == cap,
                                onClick = { onUpdateProfile { it.copy(targetFps = cap) } },
                                label = { Text(if (cap == 0) "Uncapped" else "$cap FPS") },
                                modifier = Modifier.testTag("gsfg_fps_$cap")
                            )
                        }
                        deviceCaps.supportedRefreshRatesHz.forEach { hz ->
                            FilterChip(
                                selected = kotlin.math.abs(profile.preferredRefreshHz - hz) < 1f,
                                onClick = { onUpdateProfile { it.copy(preferredRefreshHz = hz) } },
                                label = { Text("${hz.roundToInt()} Hz") },
                                modifier = Modifier.testTag("gsfg_hz_${hz.roundToInt()}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Sustained Performance", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Prevents sudden thermal FPS drops",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = profile.sustainedPerformance,
                            onCheckedChange = { v -> onUpdateProfile { it.copy(sustainedPerformance = v) } },
                            modifier = Modifier.testTag("gsfg_sustained_switch")
                        )
                    }
                }
            }
        }

        // ── Live Hardware Health Strip ───────────────────────────────────────
        item {
            HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Device Performance", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryStatTile(
                            label = "CPU",
                            value = "${telemetry.cpuUsagePct}%",
                            sub = if (telemetry.cpuTempC > 0) "${telemetry.cpuTempC}°C" else telemetry.socName,
                            accent = HudNeonGreen,
                            modifier = Modifier.weight(1f)
                        )
                        TelemetryStatTile(
                            label = "GPU",
                            value = if (telemetry.gpuClockMhz > 0) "${telemetry.gpuClockMhz}MHz" else "GLES ${deviceCaps.glEsVersion}",
                            sub = telemetry.gpuModel,
                            accent = EmberOrange,
                            modifier = Modifier.weight(1f)
                        )
                        TelemetryStatTile(
                            label = "RAM FREE",
                            value = "${deviceCaps.availableMemoryMb} MB",
                            sub = "of ${deviceCaps.totalMemoryMb} MB",
                            accent = NeonCyan,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // ── Quick Boost & Launch List ────────────────────────────────────────
        item {
            HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.SportsEsports, contentDescription = null, tint = EmberOrange)
                            Spacer(Modifier.width(8.dp))
                            Text("Launch apps (${filteredApps.size})", style = MaterialTheme.typography.titleMedium)
                        }
                        IconButton(onClick = onRefreshApps, modifier = Modifier.testTag("refresh_games_list")) {
                            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.cd_refresh))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = appQuery,
                            onValueChange = { appQuery = it },
                            placeholder = { Text("Search games...") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("booster_game_search")
                        )
                        FilterChip(
                            selected = includeAllApps,
                            onClick = { onToggleIncludeAllApps(!includeAllApps) },
                            label = { Text(if (includeAllApps) "All Apps" else "Games") },
                            modifier = Modifier.testTag("booster_all_apps_chip")
                        )
                    }
                }
            }
        }

        items(filteredApps, key = { it.packageName }) { app ->
            val saved = savedProfiles[app.packageName]
            val isSelected = profile.packageName == app.packageName
            Surface(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable { onSelectApp(app.packageName, app.label) }
                    .testTag("booster_app_${app.packageName}"),
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(
                    1.dp,
                    if (isSelected) EmberOrange else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                )
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AppDrawableIcon(drawable = app.icon, label = app.label)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(app.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (app.isGameCategory) PillBadge(text = "GAME", color = FreePromoGreen)
                            if (saved != null) {
                                PillBadge(
                                    text = "${if (saved.enabled) "GSFG 2x" else "Standard"} • ${saved.graphicsQualityTier}",
                                    color = ElectricViolet
                                )
                            }
                        }
                    }
                    Button(
                        onClick = { onBoostAndLaunchApp(app) },
                        colors = ButtonDefaults.buttonColors(containerColor = EmberOrange),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("boost_launch_${app.packageName}")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Launch")
                    }
                }
            }
        }
    }
}

@Composable
private fun AppDrawableIcon(drawable: Drawable?, label: String) {
    val bmp = remember(drawable) {
        runCatching { drawable?.toBitmap(width = 96, height = 96)?.asImageBitmap() }.getOrNull()
    }
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = label,
            modifier = Modifier
                .size(48.dp)
                .clip(MaterialTheme.shapes.small)
        )
    } else {
        Box(
            modifier = Modifier
                .size(48.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Bolt, contentDescription = label, tint = EmberOrange)
        }
    }
}
