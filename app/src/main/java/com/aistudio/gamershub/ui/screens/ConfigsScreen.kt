package com.aistudio.gamershub.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aistudio.gamershub.R
import com.aistudio.gamershub.data.model.CommunityConfigItem
import com.aistudio.gamershub.data.model.CommunityGameSummary
import com.aistudio.gamershub.data.model.MyUploadedConfig
import com.aistudio.gamershub.data.model.PerGameConfig
import com.aistudio.gamershub.ui.ConfigDetailState
import com.aistudio.gamershub.ui.UiState
import com.aistudio.gamershub.ui.components.ErrorRetryBox
import com.aistudio.gamershub.ui.components.HubCard
import com.aistudio.gamershub.ui.components.LoadingStateBox
import com.aistudio.gamershub.ui.components.PillBadge
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.FreePromoGreen
import com.aistudio.gamershub.ui.theme.NeonCyan
import com.aistudio.gamershub.ui.theme.WarningAmber

@Composable
fun ConfigsScreen(
    communityGamesState: UiState<List<CommunityGameSummary>>,
    selectedGame: CommunityGameSummary?,
    gameConfigsState: UiState<List<CommunityConfigItem>>,
    selectedDetail: ConfigDetailState?,
    myUploads: List<MyUploadedConfig>,
    perGameConfig: PerGameConfig,
    deviceSoc: String,
    initialSubTab: Int = 0,
    onRefreshGames: (Boolean) -> Unit,
    onSelectCommunityGame: (CommunityGameSummary) -> Unit,
    onCloseCommunityGame: () -> Unit,
    onOpenConfigDetail: (CommunityConfigItem) -> Unit,
    onCloseConfigDetail: () -> Unit,
    onVoteConfig: () -> Unit,
    onReportConfig: () -> Unit,
    onSubmitComment: (String) -> Unit,
    onApplyConfig: (Boolean) -> Unit,
    onUpdatePerGameConfig: ((PerGameConfig) -> PerGameConfig) -> Unit,
    onUploadConfig: (String) -> Unit,
    onUpdateUploadDesc: (MyUploadedConfig, String) -> Unit,
    onDeleteUpload: (MyUploadedConfig) -> Unit
) {
    var tab by remember(initialSubTab) { mutableIntStateOf(initialSubTab) }

    if (tab == 0 && selectedDetail != null) {
        BackHandler { onCloseConfigDetail() }
    } else if (tab == 0 && selectedGame != null) {
        BackHandler { onCloseCommunityGame() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("configs_screen"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surface) {
            Tab(
                selected = tab == 0,
                onClick = { tab = 0 },
                text = { Text("Community") },
                modifier = Modifier.testTag("configs_tab_community")
            )
            Tab(
                selected = tab == 1,
                onClick = { tab = 1 },
                text = { Text("Profile Editor") },
                modifier = Modifier.testTag("configs_tab_editor")
            )
            Tab(
                selected = tab == 2,
                onClick = { tab = 2 },
                text = { Text("My Uploads (${myUploads.size})") },
                modifier = Modifier.testTag("configs_tab_uploads")
            )
        }

        when (tab) {
            0 -> {
                if (selectedDetail != null) {
                    ConfigDetailView(
                        detail = selectedDetail,
                        deviceSoc = deviceSoc,
                        onBack = onCloseConfigDetail,
                        onVote = onVoteConfig,
                        onReport = onReportConfig,
                        onSubmitComment = onSubmitComment,
                        onApply = onApplyConfig
                    )
                } else if (selectedGame != null) {
                    GameConfigListView(
                        game = selectedGame,
                        state = gameConfigsState,
                        deviceSoc = deviceSoc,
                        onBack = onCloseCommunityGame,
                        onRefresh = { onSelectCommunityGame(selectedGame) },
                        onSelectConfig = onOpenConfigDetail
                    )
                } else {
                    CommunityGamesListView(
                        state = communityGamesState,
                        onRefresh = { onRefreshGames(true) },
                        onSelectGame = onSelectCommunityGame
                    )
                }
            }
            1 -> ConfigProfileEditor(
                config = perGameConfig,
                socName = deviceSoc,
                onUpdate = onUpdatePerGameConfig,
                onUploadCommunity = onUploadConfig
            )
            2 -> MyUploadsView(
                uploads = myUploads,
                onUpdateDescription = onUpdateUploadDesc,
                onDelete = onDeleteUpload
            )
        }
    }
}

@Composable
private fun CommunityGamesListView(
    state: UiState<List<CommunityGameSummary>>,
    onRefresh: () -> Unit,
    onSelectGame: (CommunityGameSummary) -> Unit
) {
    var query by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .widthIn(max = 960.dp)
            .fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search community games...") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("community_games_search")
                )
                IconButton(onClick = onRefresh, modifier = Modifier.testTag("community_games_refresh")) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.cd_refresh))
                }
            }
        }

        when (state) {
            is UiState.Loading -> item { LoadingStateBox("Fetching community game index...") }
            is UiState.Error -> item { ErrorRetryBox(state.message, onRefresh) }
            is UiState.Success -> {
                val filtered = state.data.filter {
                    query.isBlank() || it.displayName.contains(query, ignoreCase = true)
                }
                items(filtered, key = { it.gameFolder }) { game ->
                    HubCard(
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onSelectGame(game) }
                            .testTag("community_game_${game.gameFolder}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                game.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            PillBadge(text = "${game.configCount} configs", color = EmberOrange)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GameConfigListView(
    game: CommunityGameSummary,
    state: UiState<List<CommunityConfigItem>>,
    deviceSoc: String,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSelectConfig: (CommunityConfigItem) -> Unit
) {
    var socFilter by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .widthIn(max = 960.dp)
            .fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("community_list_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                }
                Text(
                    game.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.cd_refresh))
                }
            }
        }

        when (state) {
            is UiState.Loading -> item { LoadingStateBox("Loading ${game.displayName} configurations...") }
            is UiState.Error -> item { ErrorRetryBox(state.message, onRefresh) }
            is UiState.Success -> {
                val distinctSocs = state.data.mapNotNull { it.soc.takeIf { s -> s.isNotBlank() } }.distinct()
                if (distinctSocs.isNotEmpty()) {
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = socFilter == null,
                                    onClick = { socFilter = null },
                                    label = { Text("All SoCs") }
                                )
                            }
                            items(distinctSocs) { soc ->
                                FilterChip(
                                    selected = socFilter == soc,
                                    onClick = { socFilter = if (socFilter == soc) null else soc },
                                    label = { Text(soc) }
                                )
                            }
                        }
                    }
                }
                val visible = state.data.filter { socFilter == null || it.soc == socFilter }
                items(visible, key = { it.sha.ifEmpty { it.filename } }) { cfg ->
                    val socMatches = cfg.soc.isNotBlank() &&
                        (cfg.soc.contains(deviceSoc, ignoreCase = true) || deviceSoc.contains(cfg.soc, ignoreCase = true))
                    HubCard(
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onSelectConfig(cfg) }
                            .testTag("config_item_${cfg.filename}")
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(cfg.device, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text(
                                    "▲ ${cfg.votes}  ↓ ${cfg.downloads}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = EmberOrange
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (cfg.soc.isNotBlank()) {
                                    PillBadge(text = cfg.soc, color = if (socMatches) FreePromoGreen else NeonCyan)
                                }
                                if (socMatches) {
                                    PillBadge(text = "My SoC", color = FreePromoGreen)
                                }
                                if (cfg.ageDays > 180) {
                                    PillBadge(text = "Older >6mo", color = WarningAmber)
                                }
                            }
                            Text(
                                text = "Date: ${cfg.date}",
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

@Composable
private fun ConfigDetailView(
    detail: ConfigDetailState,
    deviceSoc: String,
    onBack: () -> Unit,
    onVote: () -> Unit,
    onReport: () -> Unit,
    onSubmitComment: (String) -> Unit,
    onApply: (Boolean) -> Unit
) {
    var commentDraft by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .widthIn(max = 960.dp)
            .fillMaxSize()
            .testTag("config_detail_view"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("config_detail_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(detail.item.device, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${detail.item.soc.ifBlank { deviceSoc }} • ${detail.item.date}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (detail.loading) {
            item { LoadingStateBox("Downloading configuration details...") }
        } else if (detail.error != null) {
            item {
                HubCard {
                    Text(
                        "Error: ${detail.error}",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            item {
                HubCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (detail.description.isNotBlank()) {
                            Text("Author Notes", style = MaterialTheme.typography.titleSmall)
                            Text(detail.description, style = MaterialTheme.typography.bodyMedium)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onVote,
                                enabled = !detail.hasVoted,
                                modifier = Modifier.testTag("vote_config_button")
                            ) {
                                Icon(Icons.Filled.ThumbUp, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (detail.hasVoted) "Voted (${detail.item.votes})" else "Upvote (${detail.item.votes})")
                            }
                            OutlinedButton(
                                onClick = onReport,
                                enabled = !detail.hasReported,
                                modifier = Modifier.testTag("report_config_button")
                            ) {
                                Icon(Icons.Filled.Flag, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (detail.hasReported) "Reported" else "Report")
                            }
                        }

                        if (detail.missingComponents.isNotEmpty()) {
                            Text(
                                "Missing components: ${detail.missingComponents.joinToString()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = WarningAmber
                            )
                            Button(
                                onClick = { onApply(true) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("apply_and_download_components_btn")
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Apply & Download Missing Components")
                            }
                        }
                        Button(
                            onClick = { onApply(false) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("apply_config_only_btn")
                        ) {
                            Text("Apply Settings to Local Profile")
                        }
                    }
                }
            }

            detail.parsed?.let { parsed ->
                item {
                    HubCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Included Settings (${parsed.settings.size})", style = MaterialTheme.typography.titleMedium)
                            parsed.settings.entries.take(14).forEach { (k, v) ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(k, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(v, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }

            item {
                HubCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Community Comments (${detail.comments.size})", style = MaterialTheme.typography.titleMedium)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = commentDraft,
                                onValueChange = { commentDraft = it },
                                placeholder = { Text("Share performance feedback...") },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("comment_input")
                            )
                            IconButton(
                                onClick = {
                                    onSubmitComment(commentDraft)
                                    commentDraft = ""
                                },
                                modifier = Modifier.testTag("send_comment_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Post comment", tint = EmberOrange)
                            }
                        }
                        detail.comments.forEach { c ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "${c.device.replace('_', ' ')} • ${c.date}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonCyan
                                )
                                Text(c.text, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MyUploadsView(
    uploads: List<MyUploadedConfig>,
    onUpdateDescription: (MyUploadedConfig, String) -> Unit,
    onDelete: (MyUploadedConfig) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .widthIn(max = 960.dp)
            .fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (uploads.isEmpty()) {
            item {
                HubCard {
                    Text(
                        "No configs uploaded from this device yet. Create one in Profile Editor.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(uploads, key = { it.sha.ifEmpty { it.filename } }) { upload ->
                var descDraft by remember { mutableStateOf("") }
                HubCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(upload.game.replace('_', ' '), style = MaterialTheme.typography.titleMedium)
                        Text(upload.filename, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = descDraft,
                            onValueChange = { descDraft = it },
                            label = { Text("Update Uploader Note") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onUpdateDescription(upload, descDraft) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save Note")
                            }
                            OutlinedButton(onClick = { onDelete(upload) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete upload", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}
