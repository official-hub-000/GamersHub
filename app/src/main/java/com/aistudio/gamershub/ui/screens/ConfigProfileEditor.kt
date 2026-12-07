package com.aistudio.gamershub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.aistudio.gamershub.data.model.FrameGenPreset
import com.aistudio.gamershub.data.model.PerGameConfig
import com.aistudio.gamershub.ui.components.HubCard
import com.aistudio.gamershub.ui.components.PillBadge
import com.aistudio.gamershub.ui.theme.ElectricViolet
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.NeonCyan
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConfigProfileEditor(
    config: PerGameConfig,
    socName: String,
    onUpdate: ((PerGameConfig) -> PerGameConfig) -> Unit,
    onUploadCommunity: (String) -> Unit
) {
    var uploadGameTitle by remember(config.gameName) { mutableStateOf(config.gameName) }

    LazyColumn(
        modifier = Modifier
            .widthIn(max = 960.dp)
            .fillMaxSize()
            .testTag("profile_editor_view"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            HubCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(config.gameName, style = MaterialTheme.typography.titleLarge)
                        PillBadge(text = socName, color = NeonCyan)
                    }
                    Text(
                        "Settings persist to pc_g_setting & 10-byte gamescope.control mmap.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // VRAM & Translator & FPS
        item {
            HubCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Memory, contentDescription = null, tint = EmberOrange)
                        Spacer(Modifier.width(8.dp))
                        Text("Container Runtime", style = MaterialTheme.typography.titleMedium)
                    }

                    Text(
                        "VRAM Limit: ${config.vramLimitMb} MB",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = config.vramLimitMb.toFloat(),
                        onValueChange = { raw ->
                            val snapped = ((raw / 512f).roundToInt() * 512).coerceIn(512, 16384)
                            onUpdate { it.copy(vramLimitMb = snapped) }
                        },
                        valueRange = 512f..16384f,
                        modifier = Modifier.testTag("vram_limit_slider")
                    )

                    Text("CPU Translator", style = MaterialTheme.typography.titleSmall)
                    val translators = listOf(0 to "Wine", 1 to "Box64", 2 to "FEXCore")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        translators.forEach { (code, label) ->
                            FilterChip(
                                selected = config.cpuTranslator == code,
                                onClick = { onUpdate { it.copy(cpuTranslator = code) } },
                                label = { Text(label) }
                            )
                        }
                    }

                    Text("FPS Cap", style = MaterialTheme.typography.titleSmall)
                    val fpsCaps = listOf(30, 45, 60, 90, 120, 0)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        fpsCaps.forEach { cap ->
                            FilterChip(
                                selected = config.fpsLimit == cap,
                                onClick = { onUpdate { it.copy(fpsLimit = cap) } },
                                label = { Text(if (cap == 0) "Uncapped" else "$cap FPS") }
                            )
                        }
                    }

                    SettingSwitchRow(
                        label = "DXVK Async Shader Cache",
                        checked = config.dxvkAsync,
                        testTag = "switch_dxvk_async",
                        onCheckedChange = { v -> onUpdate { it.copy(dxvkAsync = v) } }
                    )
                    SettingSwitchRow(
                        label = "ESync Event Synchronization",
                        checked = config.esync,
                        testTag = "switch_esync",
                        onCheckedChange = { v -> onUpdate { it.copy(esync = v) } }
                    )
                    SettingSwitchRow(
                        label = "RTS Touch Gesture Controls",
                        checked = config.rtsTouchEnabled,
                        testTag = "switch_rts_touch",
                        onCheckedChange = { v -> onUpdate { it.copy(rtsTouchEnabled = v) } }
                    )
                }
            }
        }

        // CPU Core Affinity (0..7)
        item {
            HubCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("CPU Core Affinity Mask", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Toggle cores C0-C7 (E = Efficiency, P = Performance, X = Prime)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (core in 0 until 8) {
                            val role = when (core) {
                                in 0..3 -> "E"
                                in 4..6 -> "P"
                                else -> "X"
                            }
                            val enabled = (config.cpuAffinityMask and (1 shl core)) != 0
                            FilterChip(
                                selected = enabled,
                                onClick = {
                                    val nextMask = config.cpuAffinityMask xor (1 shl core)
                                    onUpdate { it.copy(cpuAffinityMask = if (nextMask == 0) (1 shl core) else nextMask) }
                                },
                                label = { Text("C$core $role") },
                                modifier = Modifier.testTag("cpu_core_$core")
                            )
                        }
                    }
                }
            }
        }

        // AI Frame Generation (2x)
        item {
            HubCard(borderColor = ElectricViolet.copy(alpha = 0.5f)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ElectricViolet)
                        Spacer(Modifier.width(8.dp))
                        Text("AI Frame Generation (2x)", style = MaterialTheme.typography.titleMedium)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FrameGenPreset.entries.forEach { preset ->
                            val active = if (!preset.enabled) {
                                !config.frameGenEnabled
                            } else {
                                config.frameGenEnabled &&
                                    config.frameGenModel == preset.model &&
                                    kotlin.math.abs(config.frameGenFlowScale - preset.flowScale) < 0.08f
                            }
                            FilterChip(
                                selected = active,
                                onClick = {
                                    onUpdate {
                                        it.copy(
                                            frameGenEnabled = preset.enabled,
                                            frameGenFlowScale = preset.flowScale,
                                            frameGenModel = preset.model
                                        )
                                    }
                                },
                                label = { Text(preset.label) },
                                modifier = Modifier.testTag("fg_preset_${preset.name.lowercase()}")
                            )
                        }
                    }
                    Text(
                        text = "Optical Flow Scale: ${(config.frameGenFlowScale * 100).roundToInt()}% (${if (config.frameGenModel == 1) "Clear AI Model" else "Standard AI Model"})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = config.frameGenFlowScale,
                        onValueChange = { v ->
                            onUpdate { it.copy(frameGenEnabled = true, frameGenFlowScale = v.coerceIn(0.2f, 1.0f)) }
                        },
                        valueRange = 0.2f..1.0f,
                        modifier = Modifier.testTag("fg_flow_slider")
                    )
                }
            }
        }

        // Upload to Community
        item {
            HubCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Share to BannerHub Community", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = uploadGameTitle,
                        onValueChange = { uploadGameTitle = it },
                        label = { Text("Game Folder Title") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("upload_game_title_input")
                    )
                    Button(
                        onClick = { onUploadCommunity(uploadGameTitle) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("upload_config_button")
                    ) {
                        Icon(Icons.Filled.CloudUpload, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Upload Config JSON")
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    label: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
