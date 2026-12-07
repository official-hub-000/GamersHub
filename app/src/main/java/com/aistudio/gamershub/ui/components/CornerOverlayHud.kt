package com.aistudio.gamershub.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.gamershub.data.local.GsfgProfile
import com.aistudio.gamershub.data.model.GraphicsEnhancementConfig
import com.aistudio.gamershub.data.model.HardwareTelemetry
import com.aistudio.gamershub.data.model.HudDetailedConfig
import com.aistudio.gamershub.data.model.RealFrameStats
import com.aistudio.gamershub.data.model.TelemetryBaselineSnapshot
import com.aistudio.gamershub.ui.theme.ElectricViolet
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.HudNeonGreen
import com.aistudio.gamershub.ui.theme.NeonCyan
import com.aistudio.gamershub.ui.theme.WarningAmber
import kotlin.math.roundToInt

/**
 * Floating customizable Corner HUD Overlay displaying real Window.OnFrameMetricsAvailableListener
 * frame rates, real GPU/CPU/RAM/Battery hardware telemetry, and real Before vs After baseline comparison.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CornerOverlayHud(
    telemetry: HardwareTelemetry,
    frameStats: RealFrameStats,
    baseline: TelemetryBaselineSnapshot,
    profile: GsfgProfile,
    graphicsEnhancement: GraphicsEnhancementConfig,
    hudConfig: HudDetailedConfig,
    onCycleCorner: () -> Unit,
    onOpenSidebar: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scale = (hudConfig.scalePct / 100f).coerceIn(0.65f, 1.35f)
    val bgAlpha = (hudConfig.opacityPct / 100f).coerceIn(0.08f, 0.96f)
    val colorIntensity = when (hudConfig.colorLevel) {
        0 -> 0.65f
        1 -> 0.88f
        else -> 1.0f
    }

    val bgColor = when (hudConfig.skin) {
        1 -> Color(0xFF0E0B1E).copy(alpha = bgAlpha)
        2 -> Color(0xFF141414).copy(alpha = bgAlpha)
        else -> Color(0xFF090D14).copy(alpha = bgAlpha)
    }
    val primaryAccent = when (hudConfig.skin) {
        1 -> ElectricViolet.copy(alpha = colorIntensity)
        2 -> Color.White.copy(alpha = colorIntensity)
        else -> HudNeonGreen.copy(alpha = colorIntensity)
    }
    val secondaryAccent = when (hudConfig.skin) {
        1 -> NeonCyan.copy(alpha = colorIntensity)
        2 -> Color(0xFFB8C0CC).copy(alpha = colorIntensity)
        else -> NeonCyan.copy(alpha = colorIntensity)
    }
    val warnAccent = when (hudConfig.skin) {
        2 -> Color(0xFFD6DCE5).copy(alpha = colorIntensity)
        else -> WarningAmber.copy(alpha = colorIntensity)
    }
    val beforeAccent = when (hudConfig.skin) {
        2 -> Color(0xFF9CA3AF).copy(alpha = colorIntensity)
        else -> EmberOrange.copy(alpha = colorIntensity)
    }

    val outlineStroke = when (hudConfig.outlineLevel) {
        0 -> null
        1 -> BorderStroke(1.dp, secondaryAccent.copy(alpha = 0.42f))
        else -> BorderStroke(1.6.dp, primaryAccent.copy(alpha = 0.92f))
    }

    val liveFps = if (frameStats.currentFps > 0f) {
        frameStats.currentFps.roundToInt()
    } else {
        frameStats.displayRefreshHz.roundToInt()
    }
    val liveFrameMs = if (frameStats.avgFrameMs > 0f) {
        frameStats.avgFrameMs
    } else {
        1000f / frameStats.displayRefreshHz.coerceAtLeast(30f)
    }
    val displayHz = frameStats.displayRefreshHz.roundToInt().coerceAtLeast(60)

    val labelSp = (10f * scale).sp
    val valueSp = (11f * scale).sp
    val headerSp = (10f * scale).sp
    val maxCardWidth = if (hudConfig.verticalHud) (208f * scale).dp else (296f * scale).dp

    Surface(
        modifier = modifier
            .widthIn(min = (164f * scale).dp, max = maxCardWidth)
            .clickable(onClick = onOpenSidebar)
            .testTag("corner_overlay_hud"),
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        border = outlineStroke,
        shadowElevation = 6.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // ── Header with Real FPS + Hz & Corner/Sidebar Buttons ───────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (hudConfig.showEngineName) {
                        val engineShort = if (profile.gpuPassthrough) "VK-PT" else telemetry.graphicsApiLabel
                        Text(
                            text = engineShort,
                            fontSize = headerSp,
                            fontWeight = FontWeight.ExtraBold,
                            color = primaryAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (hudConfig.showFrameRate) {
                        Text(
                            text = "$liveFps FPS • ${String.format("%.1f", liveFrameMs)}ms",
                            fontSize = valueSp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onCycleCorner,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("corner_overlay_move_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.OpenWith,
                            contentDescription = "Move overlay corner (${hudConfig.corner.label})",
                            tint = secondaryAccent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(
                        onClick = onOpenSidebar,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("corner_overlay_tune_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = "Open Performance Sidebar",
                            tint = primaryAccent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // ── Real Measured Before vs After Comparison ─────────────────────
            if (hudConfig.showBeforeAfter) {
                val beforeFps = if (baseline.fps > 0) baseline.fps else liveFps
                val beforeMs = if (baseline.frameMs > 0f) baseline.frameMs else liveFrameMs
                val activeGfx = buildString {
                    if (graphicsEnhancement.hdrEnabled) append("HDR${graphicsEnhancement.hdrLevel} ")
                    if (graphicsEnhancement.superResolution) append("SR${graphicsEnhancement.sharpnessPct}% ")
                    if (graphicsEnhancement.crtEnabled) append("CRT ")
                    if (profile.enabled) append("GSFG ${profile.multiplier}x ")
                    if (isEmpty()) append("Native ")
                }.trim()

                Surface(
                    color = Color.Black.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(0.8.dp, secondaryAccent.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "BEFORE (${baseline.refreshHz.roundToInt()}Hz)",
                                fontSize = (8.5f * scale).sp,
                                fontWeight = FontWeight.Bold,
                                color = beforeAccent
                            )
                            Text(
                                text = "$beforeFps FPS • ${String.format("%.1f", beforeMs)}ms • ${baseline.graphicsLabel}",
                                fontSize = (9.5f * scale).sp,
                                color = Color.White.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(
                                text = "AFTER (${displayHz}Hz)",
                                fontSize = (8.5f * scale).sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryAccent
                            )
                            Text(
                                text = "$liveFps FPS • ${String.format("%.1f", liveFrameMs)}ms • $activeGfx",
                                fontSize = (9.5f * scale).sp,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // ── Real Frame Rate History Sparkline ────────────────────────────
            if (hudConfig.showFrameGraph) {
                val samples = if (frameStats.fpsHistory.size >= 2) {
                    frameStats.fpsHistory
                } else {
                    listOf(liveFps.toFloat(), liveFps.toFloat())
                }
                val maxScaleHz = frameStats.displayRefreshHz.coerceAtLeast(60f)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((22f * scale).dp)
                        .testTag("corner_overlay_frame_graph")
                ) {
                    val w = size.width
                    val h = size.height
                    val step = if (samples.size > 1) w / (samples.size - 1) else w
                    val path = Path()
                    samples.forEachIndexed { idx, v ->
                        val norm = (v / maxScaleHz).coerceIn(0.08f, 1f)
                        val x = idx * step
                        val y = h - norm * (h - 4f) - 2f
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawLine(
                        color = Color.White.copy(alpha = 0.14f),
                        start = Offset(0f, h * 0.5f),
                        end = Offset(w, h * 0.5f),
                        strokeWidth = 1f
                    )
                    drawPath(
                        path = path,
                        color = primaryAccent,
                        style = Stroke(width = 2.2f, cap = StrokeCap.Round)
                    )
                }
            }

            // ── Real Hardware Telemetry Metrics ──────────────────────────────
            val metrics = buildList<Pair<String, Color>> {
                if (hudConfig.showGpuModel) {
                    add(telemetry.gpuModel.take(22) to secondaryAccent)
                }
                if (hudConfig.showCpuUsage) {
                    add("CPU ${telemetry.cpuUsagePct}%" to Color.White)
                }
                if (hudConfig.showCpu) {
                    val tempOrState = if (telemetry.cpuTempC > 0) "${telemetry.cpuTempC}°C" else telemetry.thermalStatusLabel
                    add("Therm $tempOrState" to warnAccent)
                }
                if (hudConfig.showGpuUsage) {
                    val gpuDetail = when {
                        telemetry.gpuClockMhz > 0 -> "GPU ${telemetry.gpuUsagePct}% @${telemetry.gpuClockMhz}M"
                        telemetry.gpuFrameMs > 0f -> "GPU ${telemetry.gpuUsagePct}% (${String.format("%.1f", telemetry.gpuFrameMs)}ms)"
                        else -> "GPU ${telemetry.gpuUsagePct}%"
                    }
                    add(gpuDetail to beforeAccent)
                }
                if (hudConfig.showMemoryUsage) {
                    add("RAM ${telemetry.ramUsedPct}% (${String.format("%.1f", telemetry.ramUsedGb)}/${String.format("%.1f", telemetry.ramTotalGb)}G)" to secondaryAccent)
                }
                if (hudConfig.showPower) {
                    val pwr = when {
                        telemetry.batteryWatts > 0f && telemetry.isCharging -> String.format("PWR +%.1fW", telemetry.batteryWatts)
                        telemetry.batteryWatts > 0f -> String.format("PWR %.1fW", telemetry.batteryWatts)
                        telemetry.isCharging -> "PWR AC"
                        else -> "PWR ${telemetry.batteryPct}%"
                    }
                    add(pwr to warnAccent)
                }
                if (hudConfig.showBattery) {
                    val batText = if (telemetry.batteryTempC > 0) {
                        "BAT ${telemetry.batteryPct}% • ${telemetry.batteryTempC}°C"
                    } else {
                        "BAT ${telemetry.batteryPct}%"
                    }
                    add(batText to primaryAccent)
                }
            }

            if (metrics.isNotEmpty()) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                if (hudConfig.verticalHud) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        metrics.forEach { (text, tint) ->
                            Text(
                                text = text,
                                fontSize = labelSp,
                                color = tint,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        metrics.forEach { (text, tint) ->
                            Text(
                                text = text,
                                fontSize = labelSp,
                                color = tint,
                                fontWeight = FontWeight.Medium,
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
