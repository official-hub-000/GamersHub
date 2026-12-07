package com.aistudio.gamershub.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.aistudio.gamershub.R
import com.aistudio.gamershub.data.model.FreeGamePromo
import com.aistudio.gamershub.data.model.HardwareTelemetry
import com.aistudio.gamershub.data.model.StoreType
import com.aistudio.gamershub.ui.UiState
import com.aistudio.gamershub.ui.components.HubCard
import com.aistudio.gamershub.ui.components.PillBadge
import com.aistudio.gamershub.ui.components.TelemetryStatTile
import com.aistudio.gamershub.ui.components.storeBrandColor
import com.aistudio.gamershub.ui.theme.ElectricViolet
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.FreePromoGreen
import com.aistudio.gamershub.ui.theme.HudNeonGreen
import com.aistudio.gamershub.ui.theme.NeonCyan
import com.aistudio.gamershub.ui.theme.WarningAmber

@Composable
fun HomeScreen(
    telemetry: HardwareTelemetry,
    freeGamesState: UiState<List<FreeGamePromo>>,
    storeUsernames: Map<StoreType, String?>,
    storeGameCounts: Map<StoreType, Int>,
    installedComponentCount: Int,
    activeDownloadCount: Int,
    onNavigateStores: () -> Unit,
    onNavigateComponents: () -> Unit,
    onNavigateConfigs: () -> Unit,
    onNavigateTools: () -> Unit,
    onNavigateDownloads: () -> Unit,
    onOpenPromoUrl: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("home_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Hero Banner Card
        item {
            Box(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxWidth()
                    .height(188.dp)
                    .clip(MaterialTheme.shapes.large)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_hero_hub),
                    contentDescription = stringResource(R.string.cd_app_hero),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.28f),
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.92f)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PillBadge(text = "SoC: ${telemetry.socName}", color = EmberOrange)
                        PillBadge(
                            text = if (activeDownloadCount > 0) "$activeDownloadCount Active DL" else "Ready",
                            color = if (activeDownloadCount > 0) NeonCyan else FreePromoGreen
                        )
                    }
                    Column {
                        Text(
                            text = "GamersHub",
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "${telemetry.deviceName} • ${telemetry.gpuModel}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Live Hardware Telemetry Strip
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
                            Text("Live Hardware Telemetry", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            text = telemetry.timeLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryStatTile(
                            label = "CPU",
                            value = "${telemetry.cpuUsagePct}%",
                            sub = if (telemetry.cpuTempC > 0) "${telemetry.cpuTempC}°C" else "Online",
                            accent = HudNeonGreen,
                            modifier = Modifier.weight(1f)
                        )
                        TelemetryStatTile(
                            label = "GPU",
                            value = if (telemetry.gpuClockMhz > 0) "${telemetry.gpuClockMhz} MHz" else "${telemetry.gpuUsagePct}%",
                            sub = "${telemetry.gpuUsagePct}% load",
                            accent = EmberOrange,
                            modifier = Modifier.weight(1f)
                        )
                        TelemetryStatTile(
                            label = "RAM",
                            value = "${telemetry.ramUsedPct}%",
                            sub = String.format("%.1f/%.1fG", telemetry.ramUsedGb, telemetry.ramTotalGb),
                            accent = NeonCyan,
                            modifier = Modifier.weight(1f)
                        )
                        TelemetryStatTile(
                            label = if (telemetry.isCharging) "CHRG" else "POWER",
                            value = "${telemetry.batteryPct}%",
                            sub = if (telemetry.batteryWatts > 0f) String.format("%.1fW %d°C", telemetry.batteryWatts, telemetry.batteryTempC) else "${telemetry.batteryTempC}°C",
                            accent = WarningAmber,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Quick Launch Actions Grid
        item {
            Column(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Control Modules", style = MaterialTheme.typography.titleLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    QuickModuleTile(
                        title = "PC Stores",
                        subtitle = "${storeGameCounts.values.sum()} synced",
                        icon = Icons.Filled.Storefront,
                        accent = ElectricViolet,
                        testTag = "home_quick_stores",
                        onClick = onNavigateStores,
                        modifier = Modifier.weight(1f)
                    )
                    QuickModuleTile(
                        title = "Components",
                        subtitle = "$installedComponentCount installed",
                        icon = Icons.Filled.Extension,
                        accent = EmberOrange,
                        testTag = "home_quick_components",
                        onClick = onNavigateComponents,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    QuickModuleTile(
                        title = "Game Configs",
                        subtitle = "Community + FrameGen",
                        icon = Icons.Filled.Tune,
                        accent = NeonCyan,
                        testTag = "home_quick_configs",
                        onClick = onNavigateConfigs,
                        modifier = Modifier.weight(1f)
                    )
                    QuickModuleTile(
                        title = "HUD & Voice",
                        subtitle = if (activeDownloadCount > 0) "$activeDownloadCount DL active" else "Telemetry & Tools",
                        icon = Icons.Filled.Build,
                        accent = FreePromoGreen,
                        testTag = "home_quick_tools",
                        onClick = onNavigateTools,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Connected Storefronts Summary
        item {
            HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Storefront Sessions", style = MaterialTheme.typography.titleMedium)
                        Button(
                            onClick = onNavigateDownloads,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            modifier = Modifier.testTag("home_downloads_btn")
                        ) {
                            Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp), tint = EmberOrange)
                            Spacer(Modifier.width(6.dp))
                            Text("Downloads ($activeDownloadCount)", color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    StoreType.entries.forEach { store ->
                        val user = storeUsernames[store]
                        val count = storeGameCounts[store] ?: 0
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable { onNavigateStores() }
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PillBadge(text = store.label, color = storeBrandColor(store))
                                Text(
                                    text = user ?: "Not signed in",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (user != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "$count games",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Epic Free Games Feed Preview
        item {
            Column(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CardGiftcard, contentDescription = null, tint = FreePromoGreen)
                        Spacer(Modifier.width(8.dp))
                        Text("Epic Free Games", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        text = "View All",
                        style = MaterialTheme.typography.labelLarge,
                        color = EmberOrange,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onNavigateStores() }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }

                when (freeGamesState) {
                    is UiState.Loading -> {
                        Text(
                            "Fetching live Epic Games promotions...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is UiState.Error -> {
                        Text(
                            "Free Games unavailable offline (${freeGamesState.message})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is UiState.Success -> {
                        if (freeGamesState.data.isEmpty()) {
                            Text(
                                "No active free game promos returned.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(freeGamesState.data, key = { it.id }) { promo ->
                                    Surface(
                                        modifier = Modifier
                                            .width(240.dp)
                                            .clip(MaterialTheme.shapes.medium)
                                            .clickable { onOpenPromoUrl(promo.storeUrl) }
                                            .testTag("home_promo_${promo.id}"),
                                        color = MaterialTheme.colorScheme.surface,
                                        shape = MaterialTheme.shapes.medium
                                    ) {
                                        Column {
                                            AsyncImage(
                                                model = promo.imageUrl,
                                                contentDescription = promo.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(126.dp)
                                            )
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                PillBadge(
                                                    text = if (promo.isFreeNow) "FREE NOW" else "COMING SOON",
                                                    color = if (promo.isFreeNow) FreePromoGreen else ElectricViolet
                                                )
                                                Text(
                                                    text = promo.title,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = promo.dateWindowLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickModuleTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag(testTag),
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(accent.copy(alpha = 0.16f), MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
