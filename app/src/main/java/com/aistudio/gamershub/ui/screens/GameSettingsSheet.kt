package com.aistudio.gamershub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aistudio.gamershub.data.local.DeviceGraphicsCapabilities
import com.aistudio.gamershub.data.local.GsfgProfile
import com.aistudio.gamershub.data.model.FrameGenPreset
import com.aistudio.gamershub.data.model.HardwareTelemetry
import com.aistudio.gamershub.data.model.PerGameConfig
import com.aistudio.gamershub.data.model.VibrationMode
import com.aistudio.gamershub.ui.theme.ElectricViolet
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.HudNeonGreen
import com.aistudio.gamershub.ui.theme.NeonCyan
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GameSettingsSheet(
    appName: String,
    profile: GsfgProfile,
    deviceCaps: DeviceGraphicsCapabilities,
    telemetry: HardwareTelemetry,
    perGameConfig: PerGameConfig,
    hudOpacity: Int,
    hudVertical: Boolean,
    hudExtraDetailed: Boolean,
    onDismiss: () -> Unit,
    onMaxOut: () -> Unit,
    onApplyPreset: (FrameGenPreset) -> Unit,
    onUpdateProfile: ((GsfgProfile) -> GsfgProfile) -> Unit,
    onUpdatePerGameConfig: ((PerGameConfig) -> PerGameConfig) -> Unit,
    onTestHaptic: () -> Unit,
    onSetHudOpacity: (Int) -> Unit,
    onSetHudVertical: (Boolean) -> Unit,
    onSetHudExtraDetailed: (Boolean) -> Unit,
    onPlayGame: (() -> Unit)?
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tab by remember { mutableIntStateOf(0) }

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
                .testTag("game_settings_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(appName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "Quick Game Boost Profile",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("close_game_settings_btn")) {
                    Icon(Icons.Filled.Close, contentDescription = "Close game settings")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onMaxOut,
                    colors = ButtonDefaults.buttonColors(containerColor = EmberOrange),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("sheet_max_boost_btn")
                ) {
                    Icon(Icons.Filled.RocketLaunch, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Max Ultra + 2x")
                }
                if (onPlayGame != null) {
                    Button(
                        onClick = onPlayGame,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("sheet_play_game_btn")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Boost & Play")
                    }
                }
            }

            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surface) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Graphics & 2x FPS") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("HUD & Haptics") })
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (tab == 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ElectricViolet)
                            Spacer(Modifier.width(6.dp))
                            Text("GSFG 1.1 AI Frame Gen (2x)", style = MaterialTheme.typography.titleSmall)
                        }
                        Switch(
                            checked = profile.enabled,
                            onCheckedChange = { on -> onUpdateProfile { it.copy(enabled = on) } }
                        )
                    }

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
                                label = { Text(label) }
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
                                label = { Text(label) }
                            )
                        }
                    }

                    Text("Target FPS", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(60, 90, 120, 0).forEach { cap ->
                            FilterChip(
                                selected = profile.targetFps == cap,
                                onClick = { onUpdateProfile { it.copy(targetFps = cap) } },
                                label = { Text(if (cap == 0) "Uncapped" else "$cap FPS") }
                            )
                        }
                    }

                    Text("Display Refresh Rate", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        deviceCaps.supportedRefreshRatesHz.forEach { hz ->
                            FilterChip(
                                selected = kotlin.math.abs(profile.preferredRefreshHz - hz) < 1f,
                                onClick = { onUpdateProfile { it.copy(preferredRefreshHz = hz) } },
                                label = { Text("${hz.roundToInt()} Hz") }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Sustained Thermal Performance", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = profile.sustainedPerformance,
                            onCheckedChange = { v -> onUpdateProfile { it.copy(sustainedPerformance = v) } }
                        )
                    }
                } else {
                    val alpha = (hudOpacity / 100f).coerceIn(0.08f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(Color.Black.copy(alpha = alpha))
                            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                            .padding(10.dp)
                    ) {
                        val gpuStatus = if (telemetry.gpuClockMhz > 0) "${telemetry.gpuUsagePct}% @ ${telemetry.gpuClockMhz}MHz" else telemetry.gpuModel
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "GSFG ${if (profile.enabled) "2X" else "1X"} | CPU ${telemetry.cpuUsagePct}% | $gpuStatus",
                                style = MaterialTheme.typography.labelSmall,
                                color = HudNeonGreen
                            )
                            Text(
                                "RAM ${telemetry.ramUsedPct}% | ${telemetry.batteryPct}% / ${telemetry.batteryTempC}°C",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan
                            )
                        }
                    }
                    Text("HUD Opacity: $hudOpacity%", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = hudOpacity.toFloat(),
                        onValueChange = { onSetHudOpacity(it.toInt()) },
                        valueRange = 0f..100f
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = hudVertical,
                            onClick = { onSetHudVertical(!hudVertical) },
                            label = { Text(if (hudVertical) "Vertical HUD" else "Horizontal HUD") }
                        )
                        FilterChip(
                            selected = hudExtraDetailed,
                            onClick = { onSetHudExtraDetailed(!hudExtraDetailed) },
                            label = { Text("Per-Core Clocks") }
                        )
                    }

                    Text("Controller Haptics", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VibrationMode.entries.forEach { mode ->
                            FilterChip(
                                selected = perGameConfig.vibrationMode == mode.code,
                                onClick = { onUpdatePerGameConfig { it.copy(vibrationMode = mode.code) } },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Rumble Intensity: ${perGameConfig.vibrationIntensity}%", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = onTestHaptic) { Text("Test Pulse") }
                    }
                }
            }
        }
    }
}
