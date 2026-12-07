package com.aistudio.gamershub.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aistudio.gamershub.data.local.GsfgEngine
import com.aistudio.gamershub.data.local.GsfgProfile
import com.aistudio.gamershub.data.local.PrivilegeStatus
import com.aistudio.gamershub.data.model.AudioMode
import com.aistudio.gamershub.data.model.HardwareTelemetry
import com.aistudio.gamershub.data.model.PerGameConfig
import com.aistudio.gamershub.data.model.VibrationMode
import com.aistudio.gamershub.data.model.VoiceRoomState
import com.aistudio.gamershub.ui.components.HubCard
import com.aistudio.gamershub.ui.components.PillBadge
import com.aistudio.gamershub.ui.theme.ElectricViolet
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.FreePromoGreen
import com.aistudio.gamershub.ui.theme.HudNeonGreen
import com.aistudio.gamershub.ui.theme.NeonCyan
import com.aistudio.gamershub.ui.theme.WarningAmber

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsScreen(
    telemetry: HardwareTelemetry,
    profile: GsfgProfile,
    privilegeStatus: PrivilegeStatus,
    hudOpacity: Int,
    hudVertical: Boolean,
    hudExtraDetailed: Boolean,
    hudKonkrStyle: Boolean,
    perGameConfig: PerGameConfig,
    useExternalSd: Boolean,
    voiceState: VoiceRoomState,
    onSetHudOpacity: (Int) -> Unit,
    onSetHudVertical: (Boolean) -> Unit,
    onSetHudExtraDetailed: (Boolean) -> Unit,
    onSetHudKonkrStyle: (Boolean) -> Unit,
    onUpdatePerGameConfig: ((PerGameConfig) -> PerGameConfig) -> Unit,
    onTestHaptic: () -> Unit,
    onSetUseExternalSd: (Boolean) -> Unit,
    onUpdateVoiceNick: (String) -> Unit,
    onUpdateVoiceRoom: (String) -> Unit,
    onClaimVoiceNick: () -> Unit,
    onJoinVoiceRoom: () -> Unit,
    onOpenDrivers: () -> Unit,
    onOpenConfigs: () -> Unit,
    onOpenPerformanceSidebar: () -> Unit,
    onCopyAdbCommand: () -> Unit
) {
    val ctx = LocalContext.current
    var showSystemAdvanced by remember { mutableStateOf(false) }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onJoinVoiceRoom()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("tools_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Optional Extras & Power User Tools (kept out of primary screens)
        item {
            HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("GameHub Extras", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClick = onOpenDrivers)
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 8.dp, vertical = 10.dp)
                            .testTag("settings_open_drivers"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Extension, contentDescription = null, tint = NeonCyan)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("GPU Drivers & Components", style = MaterialTheme.typography.titleSmall)
                            Text("Turnip, AdrenoTools & DXVK packs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClick = onOpenConfigs)
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 8.dp, vertical = 10.dp)
                            .testTag("settings_open_configs"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = null, tint = ElectricViolet)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Community Game Configs", style = MaterialTheme.typography.titleSmall)
                            Text("Browse shared optimization profiles", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { showSystemAdvanced = !showSystemAdvanced }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 8.dp, vertical = 10.dp)
                            .testTag("settings_toggle_advanced_boost"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Speed, contentDescription = null, tint = if (privilegeStatus.hasRoot) HudNeonGreen else WarningAmber)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("System Game Mode (Root / ADB)", style = MaterialTheme.typography.titleSmall)
                            Text(privilegeStatus.modeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                    if (showSystemAdvanced) {
                        Text(
                            text = GsfgEngine.buildAdbOneLiner(profile),
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonCyan
                        )
                        OutlinedButton(
                            onClick = onCopyAdbCommand,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("settings_copy_adb_btn")
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Copy ADB Game Mode Command")
                        }
                    }
                }
            }
        }

        // Live Telemetry HUD Inspector
        item {
            HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Speed, contentDescription = null, tint = HudNeonGreen)
                            Spacer(Modifier.width(8.dp))
                            Text("Telemetry HUD Preview", style = MaterialTheme.typography.titleMedium)
                        }
                        PillBadge(
                            text = if (hudKonkrStyle) "Konkr" else if (hudExtraDetailed) "Detailed" else "Compact",
                            color = HudNeonGreen
                        )
                    }

                    // Simulated Translucent Overlay Window using live hardware data
                    val bgAlpha = (hudOpacity / 100f).coerceIn(0.05f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(Color.Black.copy(alpha = bgAlpha))
                            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                            .padding(10.dp)
                    ) {
                        val hasCoreFreqs = telemetry.coreFreqsMhz.any { it > 0 }
                        val coreSummary = if (hasCoreFreqs) {
                            telemetry.coreFreqsMhz.mapIndexed { idx, mhz -> "C$idx:$mhz" }.joinToString(" ")
                        } else {
                            "DVFS Auto (${Runtime.getRuntime().availableProcessors()} Cores)"
                        }
                        val tempOrState = if (telemetry.cpuTempC > 0) "${telemetry.cpuTempC}°C" else telemetry.thermalStatusLabel
                        val gpuLabel = when {
                            telemetry.gpuClockMhz > 0 -> "GPU ${telemetry.gpuUsagePct}% @ ${telemetry.gpuClockMhz}MHz"
                            telemetry.gpuFrameMs > 0f -> "GPU ${telemetry.gpuUsagePct}% (${String.format("%.1f", telemetry.gpuFrameMs)}ms) • ${telemetry.gpuModel}"
                            else -> "GPU ${telemetry.gpuUsagePct}% • ${telemetry.gpuModel}"
                        }
                        val powerLabel = when {
                            telemetry.batteryWatts > 0f && telemetry.isCharging -> String.format("CHRG +%.1fW • %d%%", telemetry.batteryWatts, telemetry.batteryPct)
                            telemetry.batteryWatts > 0f -> String.format("BAT %.1fW • %d°C", telemetry.batteryWatts, telemetry.batteryTempC)
                            telemetry.isCharging -> "AC CHRG • ${telemetry.batteryPct}%"
                            else -> "BAT ${telemetry.batteryPct}% / ${telemetry.batteryTempC}°C"
                        }
                        if (hudVertical) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "${telemetry.graphicsApiLabel} | ${telemetry.timeLabel}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ElectricViolet
                                )
                                Text(
                                    "CPU ${telemetry.cpuUsagePct}% / $tempOrState",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White
                                )
                                Text(
                                    gpuLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = EmberOrange
                                )
                                if (hudExtraDetailed) {
                                    Text(
                                        coreSummary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeonCyan
                                    )
                                }
                                Text(
                                    String.format("RAM %d%% | %.1f/%.1fG", telemetry.ramUsedPct, telemetry.ramUsedGb, telemetry.ramTotalGb),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeonCyan
                                )
                                Text(
                                    powerLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = WarningAmber
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "${telemetry.timeLabel} | CPU ${telemetry.cpuUsagePct}%/${telemetry.cpuTempC}°C | $powerLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                                Text(
                                    "$gpuLabel | $coreSummary | RAM ${telemetry.ramUsedPct}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = HudNeonGreen
                                )
                            }
                        }
                    }

                    Text("HUD Opacity: $hudOpacity%", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = hudOpacity.toFloat(),
                        onValueChange = { onSetHudOpacity(it.toInt()) },
                        valueRange = 0f..100f,
                        modifier = Modifier.testTag("hud_opacity_slider")
                    )

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = hudVertical,
                            onClick = { onSetHudVertical(!hudVertical) },
                            label = { Text(if (hudVertical) "Vertical HUD" else "Horizontal HUD") },
                            modifier = Modifier.testTag("hud_orientation_chip")
                        )
                        FilterChip(
                            selected = hudExtraDetailed,
                            onClick = { onSetHudExtraDetailed(!hudExtraDetailed) },
                            label = { Text("Per-Core Clocks") }
                        )
                        FilterChip(
                            selected = hudKonkrStyle,
                            onClick = { onSetHudKonkrStyle(!hudKonkrStyle) },
                            label = { Text("Konkr Style") }
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenPerformanceSidebar,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("settings_open_performance_sidebar_btn")
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = null, tint = NeonCyan)
                        Spacer(Modifier.width(8.dp))
                        Text("Customize Corner Overlay & Performance Sidebar")
                    }
                }
            }
        }

        // BannerHub Voice Chat Room
        item {
            HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.HeadsetMic, contentDescription = null, tint = NeonCyan)
                        Spacer(Modifier.width(8.dp))
                        Text("Voice Chat Rooms (WebRTC)", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedTextField(
                        value = voiceState.nickname,
                        onValueChange = onUpdateVoiceNick,
                        label = { Text("Nickname") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_nickname_input")
                    )
                    OutlinedTextField(
                        value = voiceState.roomCode,
                        onValueChange = onUpdateVoiceRoom,
                        label = { Text("Room Code") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_room_input")
                    )
                    if (voiceState.statusMessage.isNotBlank()) {
                        Text(
                            voiceState.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (voiceState.isNickClaimed) FreePromoGreen else EmberOrange
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onClaimVoiceNick,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("claim_voice_nick_button")
                        ) {
                            Text("Claim Nickname")
                        }
                        Button(
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    onJoinVoiceRoom()
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("join_voice_room_button")
                        ) {
                            Text("Join Room")
                        }
                    }
                }
            }
        }

        // PC Vibration / Haptics & Audio Mode
        item {
            HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Vibration, contentDescription = null, tint = EmberOrange)
                        Spacer(Modifier.width(8.dp))
                        Text("Controller Haptics & Audio", style = MaterialTheme.typography.titleMedium)
                    }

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
                        Text("Intensity: ${perGameConfig.vibrationIntensity}%", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = onTestHaptic, modifier = Modifier.testTag("test_haptic_button")) {
                            Text("Test Pulse")
                        }
                    }
                    Slider(
                        value = perGameConfig.vibrationIntensity.toFloat(),
                        onValueChange = { v -> onUpdatePerGameConfig { it.copy(vibrationIntensity = v.toInt()) } },
                        valueRange = 0f..100f
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.VolumeUp, contentDescription = null, tint = ElectricViolet)
                        Spacer(Modifier.width(8.dp))
                        Text("Audio Pipeline", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioMode.entries.forEach { mode ->
                            FilterChip(
                                selected = perGameConfig.audioMode == mode.code,
                                onClick = { onUpdatePerGameConfig { it.copy(audioMode = mode.code) } },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                }
            }
        }

        // Storage Preferences
        item {
            HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Filled.SdStorage, contentDescription = null, tint = WarningAmber)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Prefer External SD Card Storage", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Routes staged store directories to app-private external volume when mounted.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = useExternalSd,
                        onCheckedChange = onSetUseExternalSd,
                        modifier = Modifier.testTag("switch_external_sd")
                    )
                }
            }
        }
    }
}
