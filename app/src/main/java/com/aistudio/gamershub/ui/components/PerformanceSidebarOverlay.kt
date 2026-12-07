package com.aistudio.gamershub.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aistudio.gamershub.data.local.GsfgProfile
import com.aistudio.gamershub.data.model.FrameGenPreset
import com.aistudio.gamershub.data.model.GraphicsEnhancementConfig
import com.aistudio.gamershub.data.model.HudDetailedConfig
import com.aistudio.gamershub.data.model.OverlayCorner
import com.aistudio.gamershub.data.model.ProcessEntryItem
import com.aistudio.gamershub.data.model.ThreadSnapshotItem
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.HudNeonGreen
import com.aistudio.gamershub.ui.theme.NeonCyan
import kotlin.math.roundToInt

private enum class SidebarSubPage {
    PERFORMANCE_ROOT,
    GRAPHICS_ENHANCEMENT,
    PROCESS_MANAGER,
    HUD_DETAILED_CONFIG
}

private val sidebarPresets = listOf(
    FrameGenPreset.ECO,
    FrameGenPreset.FLOW,
    FrameGenPreset.BALANCED,
    FrameGenPreset.BOOST,
    FrameGenPreset.CLEAR,
    FrameGenPreset.MAX
)

/**
 * GameHub-style right-side Performance Sidebar overlay with real working controls for:
 * GPU Passthrough, Frame Generation (2x–4x Multiplier & Presets), Graphics Enhancement
 * (HDR Level 1–5, CRT effect, Super resolution + Sharpness 0–100%), Process Manager
 * (threads, stack traces, background process termination), and HUD Detailed Config.
 */
@Composable
fun PerformanceSidebarOverlay(
    profile: GsfgProfile,
    graphicsEnhancement: GraphicsEnhancementConfig,
    hudConfig: HudDetailedConfig,
    runningProcesses: List<ProcessEntryItem>,
    activeThreads: List<ThreadSnapshotItem>,
    onDismiss: () -> Unit,
    onJumpToGames: () -> Unit,
    onJumpToSettings: () -> Unit,
    onJumpToDrivers: () -> Unit,
    onSetGpuPassthrough: (Boolean) -> Unit,
    onToggleFrameGen: (Boolean) -> Unit,
    onSetMultiplier: (Int) -> Unit,
    onApplyPreset: (FrameGenPreset) -> Unit,
    onUpdateGraphics: ((GraphicsEnhancementConfig) -> GraphicsEnhancementConfig) -> Unit,
    onUpdateHudConfig: ((HudDetailedConfig) -> HudDetailedConfig) -> Unit,
    onCaptureBaseline: () -> Unit,
    onRefreshProcesses: () -> Unit,
    onKillProcess: (String) -> Unit
) {
    var subPage by remember { mutableStateOf(SidebarSubPage.PERFORMANCE_ROOT) }
    var fgExpanded by remember { mutableStateOf(true) }

    BackHandler(enabled = true) {
        if (subPage != SidebarSubPage.PERFORMANCE_ROOT) {
            subPage = SidebarSubPage.PERFORMANCE_ROOT
        } else {
            onDismiss()
        }
    }

    LaunchedEffect(subPage) {
        if (subPage == SidebarSubPage.PROCESS_MANAGER) {
            onRefreshProcesses()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .testTag("performance_sidebar_backdrop"),
        contentAlignment = Alignment.CenterEnd
    ) {
        Surface(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(8.dp)
                .widthIn(min = 310.dp, max = 420.dp)
                .fillMaxWidth(0.92f)
                .fillMaxHeight()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .testTag("performance_sidebar_panel"),
            shape = RoundedCornerShape(22.dp),
            color = Color(0xFF101720),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            shadowElevation = 12.dp
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                // ── Left Navigation Rail ─────────────────────────────────────
                Column(
                    modifier = Modifier
                        .width(74.dp)
                        .fillMaxHeight()
                        .background(Color(0xFF141C26))
                        .padding(vertical = 12.dp, horizontal = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SidebarRailButton(
                        icon = Icons.Filled.SportsEsports,
                        label = "Games",
                        selected = false,
                        testTag = "sidebar_rail_games",
                        onClick = {
                            onDismiss()
                            onJumpToGames()
                        }
                    )
                    SidebarRailButton(
                        icon = Icons.Filled.ShowChart,
                        label = "Perf",
                        selected = true,
                        testTag = "sidebar_rail_performance",
                        onClick = { subPage = SidebarSubPage.PERFORMANCE_ROOT }
                    )
                    SidebarRailButton(
                        icon = Icons.Filled.Settings,
                        label = "Settings",
                        selected = false,
                        testTag = "sidebar_rail_settings",
                        onClick = {
                            onDismiss()
                            onJumpToSettings()
                        }
                    )
                    SidebarRailButton(
                        icon = Icons.Filled.Tune,
                        label = "Drivers",
                        selected = false,
                        testTag = "sidebar_rail_drivers",
                        onClick = {
                            onDismiss()
                            onJumpToDrivers()
                        }
                    )
                    Spacer(Modifier.weight(1f))
                    HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                    SidebarRailButton(
                        icon = Icons.AutoMirrored.Filled.ExitToApp,
                        label = "Exit",
                        selected = false,
                        testTag = "sidebar_rail_exit",
                        onClick = onDismiss
                    )
                }

                // ── Right Content Pane ───────────────────────────────────────
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    when (subPage) {
                        SidebarSubPage.PERFORMANCE_ROOT -> PerformanceRootContent(
                            profile = profile,
                            fgExpanded = fgExpanded,
                            onToggleFgAccordion = { fgExpanded = !fgExpanded },
                            onSetGpuPassthrough = onSetGpuPassthrough,
                            onToggleFrameGen = onToggleFrameGen,
                            onSetMultiplier = onSetMultiplier,
                            onApplyPreset = onApplyPreset,
                            onOpenSubPage = { subPage = it }
                        )
                        SidebarSubPage.GRAPHICS_ENHANCEMENT -> GraphicsEnhancementContent(
                            config = graphicsEnhancement,
                            onBack = { subPage = SidebarSubPage.PERFORMANCE_ROOT },
                            onUpdate = onUpdateGraphics
                        )
                        SidebarSubPage.PROCESS_MANAGER -> ProcessManagerContent(
                            processes = runningProcesses,
                            threads = activeThreads,
                            onBack = { subPage = SidebarSubPage.PERFORMANCE_ROOT },
                            onRefresh = onRefreshProcesses,
                            onKillProcess = onKillProcess
                        )
                        SidebarSubPage.HUD_DETAILED_CONFIG -> HudDetailedConfigContent(
                            config = hudConfig,
                            onBack = { subPage = SidebarSubPage.PERFORMANCE_ROOT },
                            onUpdate = onUpdateHudConfig,
                            onCaptureBaseline = onCaptureBaseline
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarRailButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) Color(0xFF232F3E) else Color.Transparent
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) Color.White else Color(0xFF8B99AA),
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) Color.White else Color(0xFF8B99AA),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SubPageHeader(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onBack)
                .padding(end = 8.dp)
                .testTag("sidebar_subpage_back"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = "Back to Performance",
                tint = Color(0xFF9FB0C2)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (trailing != null) {
            trailing()
        }
    }
}

@Composable
private fun PerformanceRootContent(
    profile: GsfgProfile,
    fgExpanded: Boolean,
    onToggleFgAccordion: () -> Unit,
    onSetGpuPassthrough: (Boolean) -> Unit,
    onToggleFrameGen: (Boolean) -> Unit,
    onSetMultiplier: (Int) -> Unit,
    onApplyPreset: (FrameGenPreset) -> Unit,
    onOpenSubPage: (SidebarSubPage) -> Unit
) {
    val activePreset = remember(profile.enabled, profile.flowScale, profile.aiModel) {
        if (!profile.enabled) {
            FrameGenPreset.OFF
        } else {
            sidebarPresets.minByOrNull { p ->
                kotlin.math.abs(p.flowScale - profile.flowScale) +
                    (if (p.model != profile.aiModel) 0.35f else 0f)
            } ?: FrameGenPreset.MAX
        }
    }
    val presetIdx = sidebarPresets.indexOf(activePreset).coerceAtLeast(0)

    Text(
        text = "Performance",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = Color.White
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "GPU Passthrough",
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White
        )
        Switch(
            checked = profile.gpuPassthrough,
            onCheckedChange = onSetGpuPassthrough,
            modifier = Modifier.testTag("sidebar_gpu_passthrough_switch")
        )
    }

    // Frame Generation Accordion Card
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF17212D),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(onClick = onToggleFgAccordion)
                    .testTag("sidebar_frame_gen_accordion"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Frame Generation",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (profile.enabled) "${profile.multiplier}×, ${activePreset.label}" else "Off",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (profile.enabled) NeonCyan else Color(0xFF8B99AA)
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = if (fgExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = Color(0xFF8B99AA)
                    )
                }
            }

            AnimatedVisibility(visible = fgExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Enable frame generation",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White
                        )
                        Switch(
                            checked = profile.enabled,
                            onCheckedChange = onToggleFrameGen,
                            modifier = Modifier.testTag("sidebar_fg_enable_switch")
                        )
                    }

                    // Multiplier Slider (2x, 3x, 4x)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Multiplier", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                            Text("${profile.multiplier}×", style = MaterialTheme.typography.bodyMedium, color = NeonCyan, fontWeight = FontWeight.Bold)
                        }
                        Slider(
                            value = profile.multiplier.coerceIn(2, 4).toFloat(),
                            onValueChange = { onSetMultiplier(it.roundToInt().coerceIn(2, 4)) },
                            valueRange = 2f..4f,
                            steps = 1,
                            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = NeonCyan),
                            modifier = Modifier.testTag("sidebar_fg_multiplier_slider")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            listOf("2", "3", "4").forEachIndexed { idx, label ->
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (profile.multiplier == idx + 2) Color.White else Color(0xFF8B99AA),
                                    fontWeight = if (profile.multiplier == idx + 2) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }

                    // Preset Slider (Eco, Flow, Bal, Boost, Clear, Max)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Preset", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                            Text(activePreset.title, style = MaterialTheme.typography.bodySmall, color = NeonCyan, fontWeight = FontWeight.SemiBold)
                        }
                        Slider(
                            value = presetIdx.toFloat(),
                            onValueChange = { raw ->
                                val idx = raw.roundToInt().coerceIn(0, sidebarPresets.lastIndex)
                                onApplyPreset(sidebarPresets[idx])
                            },
                            valueRange = 0f..5f,
                            steps = 4,
                            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = NeonCyan),
                            modifier = Modifier.testTag("sidebar_fg_preset_slider")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            sidebarPresets.forEachIndexed { idx, p ->
                                Text(
                                    text = p.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (idx == presetIdx) Color.White else Color(0xFF8B99AA),
                                    fontWeight = if (idx == presetIdx) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                        Text(
                            text = activePreset.summary,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF8B99AA)
                        )
                    }
                }
            }
        }
    }

    SidebarNavRow(
        title = "Graphics Enhancement",
        subtitle = "Personalized graphics enhancement tuning",
        testTag = "sidebar_nav_graphics",
        onClick = { onOpenSubPage(SidebarSubPage.GRAPHICS_ENHANCEMENT) }
    )
    SidebarNavRow(
        title = "Process Manager",
        subtitle = "View threads, stacks, and end processes",
        testTag = "sidebar_nav_process",
        onClick = { onOpenSubPage(SidebarSubPage.PROCESS_MANAGER) }
    )
    SidebarNavRow(
        title = "HUD Detailed Config",
        subtitle = "Personalize HUD metrics & corner overlay",
        testTag = "sidebar_nav_hud",
        onClick = { onOpenSubPage(SidebarSubPage.HUD_DETAILED_CONFIG) }
    )
}

@Composable
private fun SidebarNavRow(
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Color.White, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = Color(0xFF8B99AA))
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = Color(0xFF8B99AA)
        )
    }
}

@Composable
private fun GraphicsEnhancementContent(
    config: GraphicsEnhancementConfig,
    onBack: () -> Unit,
    onUpdate: ((GraphicsEnhancementConfig) -> GraphicsEnhancementConfig) -> Unit
) {
    SubPageHeader(title = "Graphics Enhancement", onBack = onBack)

    // HDR
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("HDR", style = MaterialTheme.typography.bodyLarge, color = Color.White)
        Switch(
            checked = config.hdrEnabled,
            onCheckedChange = { enabled -> onUpdate { it.copy(hdrEnabled = enabled) } },
            modifier = Modifier.testTag("sidebar_hdr_switch")
        )
    }

    AnimatedVisibility(visible = config.hdrEnabled) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Level", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                Text("${config.hdrLevel}", style = MaterialTheme.typography.bodyMedium, color = NeonCyan, fontWeight = FontWeight.Bold)
            }
            Slider(
                value = config.hdrLevel.coerceIn(1, 5).toFloat(),
                onValueChange = { v -> onUpdate { it.copy(hdrLevel = v.roundToInt().coerceIn(1, 5)) } },
                valueRange = 1f..5f,
                steps = 3,
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = NeonCyan),
                modifier = Modifier.testTag("sidebar_hdr_level_slider")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                (1..5).forEach { lvl ->
                    Text(
                        text = "$lvl",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (config.hdrLevel == lvl) Color.White else Color(0xFF8B99AA),
                        fontWeight = if (config.hdrLevel == lvl) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }

    // CRT effect
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("CRT effect", style = MaterialTheme.typography.bodyLarge, color = Color.White)
        Switch(
            checked = config.crtEnabled,
            onCheckedChange = { enabled -> onUpdate { it.copy(crtEnabled = enabled) } },
            modifier = Modifier.testTag("sidebar_crt_switch")
        )
    }

    // Super resolution
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Super resolution", style = MaterialTheme.typography.bodyLarge, color = Color.White)
        Switch(
            checked = config.superResolution,
            onCheckedChange = { enabled -> onUpdate { it.copy(superResolution = enabled) } },
            modifier = Modifier.testTag("sidebar_superres_switch")
        )
    }

    AnimatedVisibility(visible = config.superResolution) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Sharpness", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                Text("${config.sharpnessPct}%", style = MaterialTheme.typography.bodyMedium, color = NeonCyan, fontWeight = FontWeight.Bold)
            }
            Slider(
                value = config.sharpnessLevel.coerceIn(0, 5).toFloat(),
                onValueChange = { v -> onUpdate { it.copy(sharpnessLevel = v.roundToInt().coerceIn(0, 5)) } },
                valueRange = 0f..5f,
                steps = 4,
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = NeonCyan),
                modifier = Modifier.testTag("sidebar_sharpness_slider")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                (0..5).forEach { lvl ->
                    Text(
                        text = "$lvl",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (config.sharpnessLevel == lvl) Color.White else Color(0xFF8B99AA),
                        fontWeight = if (config.sharpnessLevel == lvl) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun ProcessManagerContent(
    processes: List<ProcessEntryItem>,
    threads: List<ThreadSnapshotItem>,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onKillProcess: (String) -> Unit
) {
    var showThreads by remember { mutableStateOf(false) }
    var expandedThreadId by remember { mutableStateOf<Long?>(null) }

    SubPageHeader(
        title = "Process Manager",
        onBack = onBack,
        trailing = {
            IconButton(
                onClick = onRefresh,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("sidebar_process_refresh")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh processes and threads", tint = NeonCyan)
            }
        }
    )

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = !showThreads,
            onClick = { showThreads = false },
            label = { Text("Processes (${processes.size})") },
            modifier = Modifier.testTag("sidebar_pm_tab_processes")
        )
        FilterChip(
            selected = showThreads,
            onClick = { showThreads = true },
            label = { Text("Threads (${threads.size})") },
            modifier = Modifier.testTag("sidebar_pm_tab_threads")
        )
    }

    if (!showThreads) {
        if (processes.isEmpty()) {
            Text(
                text = "Tap refresh to inspect active & standby packages.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF8B99AA)
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                processes.forEach { proc ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF17212D),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.Memory, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = proc.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val detail = buildString {
                                    append(proc.importanceLabel)
                                    if (proc.pid > 0) append(" • PID ${proc.pid}")
                                    if (proc.memoryMb > 0) append(" • ${proc.memoryMb} MB")
                                }
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF8B99AA),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (proc.isBackgroundKillable) {
                                OutlinedButton(
                                    onClick = { onKillProcess(proc.packageName) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("sidebar_kill_${proc.packageName}")
                                ) {
                                    Text("End", color = EmberOrange)
                                }
                            } else {
                                PillBadge(text = "Active", color = HudNeonGreen)
                            }
                        }
                    }
                }
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            threads.forEach { t ->
                val isExpanded = expandedThreadId == t.id
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { expandedThreadId = if (isExpanded) null else t.id },
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF17212D),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = t.name,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${t.state} • P${t.priority}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (t.state == "RUNNABLE") HudNeonGreen else NeonCyan
                            )
                        }
                        if (isExpanded && t.stackLines.isNotEmpty()) {
                            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                            t.stackLines.forEach { frame ->
                                Text(
                                    text = "at $frame",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF9FB0C2),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HudDetailedConfigContent(
    config: HudDetailedConfig,
    onBack: () -> Unit,
    onUpdate: ((HudDetailedConfig) -> HudDetailedConfig) -> Unit,
    onCaptureBaseline: () -> Unit
) {
    SubPageHeader(title = "HUD Detailed Config", onBack = onBack)

    OutlinedButton(
        onClick = onCaptureBaseline,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("sidebar_capture_baseline_btn")
    ) {
        Icon(Icons.Filled.Refresh, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Sample Current State as 'Before' Baseline", color = Color.White)
    }

    // Corner Overlay Visibility, Before/After toggle & Corner picker
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Show Corner Overlay", style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text("Pin live HUD in screen corner", style = MaterialTheme.typography.labelSmall, color = Color(0xFF8B99AA))
        }
        Switch(
            checked = config.overlayEnabled,
            onCheckedChange = { enabled -> onUpdate { it.copy(overlayEnabled = enabled) } },
            modifier = Modifier.testTag("sidebar_overlay_enable_switch")
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Before / After Comparison", style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text("Compare Raw vs Boosted FPS & Graphics", style = MaterialTheme.typography.labelSmall, color = Color(0xFF8B99AA))
        }
        Switch(
            checked = config.showBeforeAfter,
            onCheckedChange = { enabled -> onUpdate { it.copy(showBeforeAfter = enabled) } },
            modifier = Modifier.testTag("sidebar_before_after_switch")
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Overlay Corner", style = MaterialTheme.typography.bodyMedium, color = Color.White)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OverlayCorner.entries.forEach { corner ->
                FilterChip(
                    selected = config.corner == corner,
                    onClick = { onUpdate { it.copy(corner = corner) } },
                    label = { Text(corner.label) },
                    modifier = Modifier.testTag("sidebar_corner_${corner.name.lowercase()}")
                )
            }
        }
    }

    HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

    // 2-Column Checkbox Grid matching GameHub screenshot
    val metricRows = listOf(
        Pair(
            Triple("GPU model", config.showGpuModel) { v: Boolean -> onUpdate { it.copy(showGpuModel = v) } },
            Triple("Engine name", config.showEngineName) { v: Boolean -> onUpdate { it.copy(showEngineName = v) } }
        ),
        Pair(
            Triple("CPU usage", config.showCpuUsage) { v: Boolean -> onUpdate { it.copy(showCpuUsage = v) } },
            Triple("GPU usage", config.showGpuUsage) { v: Boolean -> onUpdate { it.copy(showGpuUsage = v) } }
        ),
        Pair(
            Triple("Power", config.showPower) { v: Boolean -> onUpdate { it.copy(showPower = v) } },
            Triple("Frame rate", config.showFrameRate) { v: Boolean -> onUpdate { it.copy(showFrameRate = v) } }
        ),
        Pair(
            Triple("Frame graph", config.showFrameGraph) { v: Boolean -> onUpdate { it.copy(showFrameGraph = v) } },
            Triple("Memory usage", config.showMemoryUsage) { v: Boolean -> onUpdate { it.copy(showMemoryUsage = v) } }
        ),
        Pair(
            Triple("CPU", config.showCpu) { v: Boolean -> onUpdate { it.copy(showCpu = v) } },
            Triple("Battery", config.showBattery) { v: Boolean -> onUpdate { it.copy(showBattery = v) } }
        )
    )

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        metricRows.forEach { (left, right) ->
            Row(modifier = Modifier.fillMaxWidth()) {
                HudMetricCheckbox(
                    label = left.first,
                    checked = left.second,
                    onCheckedChange = left.third,
                    modifier = Modifier.weight(1f)
                )
                HudMetricCheckbox(
                    label = right.first,
                    checked = right.second,
                    onCheckedChange = right.third,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    // Dual-battery power fix
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Dual-battery power fix", style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text("Fix low power readings", style = MaterialTheme.typography.labelSmall, color = Color(0xFF8B99AA))
        }
        Switch(
            checked = config.dualBatteryPowerFix,
            onCheckedChange = { enabled -> onUpdate { it.copy(dualBatteryPowerFix = enabled) } },
            modifier = Modifier.testTag("sidebar_dual_battery_switch")
        )
    }

    // HUD opacity
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("HUD opacity", style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text("${config.opacityPct}%", style = MaterialTheme.typography.bodyMedium, color = NeonCyan)
        }
        Slider(
            value = config.opacityPct.toFloat(),
            onValueChange = { v -> onUpdate { it.copy(opacityPct = v.roundToInt().coerceIn(0, 100)) } },
            valueRange = 0f..100f,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = NeonCyan),
            modifier = Modifier.testTag("sidebar_hud_opacity_slider")
        )
    }

    // HUD color: Soft / Mid / Vivid
    DiscreteThreeSlider(
        title = "HUD color",
        labels = listOf("Soft", "Mid", "Vivid"),
        selectedIndex = config.colorLevel,
        testTag = "sidebar_hud_color_slider",
        onSelect = { idx -> onUpdate { it.copy(colorLevel = idx) } }
    )

    // HUD outline: Off / Soft / Strong
    DiscreteThreeSlider(
        title = "HUD outline",
        labels = listOf("Off", "Soft", "Strong"),
        selectedIndex = config.outlineLevel,
        testTag = "sidebar_hud_outline_slider",
        onSelect = { idx -> onUpdate { it.copy(outlineLevel = idx) } }
    )

    // HUD scale (50% - 150%)
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("HUD scale", style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text("${config.scalePct}%", style = MaterialTheme.typography.bodyMedium, color = NeonCyan)
        }
        Slider(
            value = config.scalePct.coerceIn(50, 150).toFloat(),
            onValueChange = { v -> onUpdate { it.copy(scalePct = v.roundToInt().coerceIn(50, 150)) } },
            valueRange = 50f..150f,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = NeonCyan),
            modifier = Modifier.testTag("sidebar_hud_scale_slider")
        )
    }

    // HUD skin: Classic / Neon / Mono
    DiscreteThreeSlider(
        title = "HUD skin",
        labels = listOf("Classic", "Neon", "Mono"),
        selectedIndex = config.skin,
        testTag = "sidebar_hud_skin_slider",
        onSelect = { idx -> onUpdate { it.copy(skin = idx) } }
    )

    // Vertical HUD
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Vertical HUD", style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text("Show HUD as a vertical list", style = MaterialTheme.typography.labelSmall, color = Color(0xFF8B99AA))
        }
        Switch(
            checked = config.verticalHud,
            onCheckedChange = { enabled -> onUpdate { it.copy(verticalHud = enabled) } },
            modifier = Modifier.testTag("sidebar_hud_vertical_switch")
        )
    }
}

@Composable
private fun HudMetricCheckbox(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DiscreteThreeSlider(
    title: String,
    labels: List<String>,
    selectedIndex: Int,
    testTag: String,
    onSelect: (Int) -> Unit
) {
    val idx = selectedIndex.coerceIn(0, labels.lastIndex)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text(labels[idx], style = MaterialTheme.typography.bodyMedium, color = NeonCyan)
        }
        Slider(
            value = idx.toFloat(),
            onValueChange = { onSelect(it.roundToInt().coerceIn(0, labels.lastIndex)) },
            valueRange = 0f..labels.lastIndex.toFloat(),
            steps = (labels.size - 2).coerceAtLeast(0),
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = NeonCyan),
            modifier = Modifier.testTag(testTag)
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            labels.forEachIndexed { i, lbl ->
                Text(
                    text = lbl,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (i == idx) Color.White else Color(0xFF8B99AA),
                    fontWeight = if (i == idx) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
}
