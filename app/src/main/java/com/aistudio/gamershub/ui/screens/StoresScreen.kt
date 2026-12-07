package com.aistudio.gamershub.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import com.aistudio.gamershub.data.model.StoreGame
import com.aistudio.gamershub.data.model.StoreType
import com.aistudio.gamershub.ui.UiState
import com.aistudio.gamershub.ui.components.ErrorRetryBox
import com.aistudio.gamershub.ui.components.HubCard
import com.aistudio.gamershub.ui.components.LoadingStateBox
import com.aistudio.gamershub.ui.components.PillBadge
import com.aistudio.gamershub.ui.components.storeBrandColor
import com.aistudio.gamershub.ui.theme.ElectricViolet
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.FreePromoGreen
import com.aistudio.gamershub.ui.theme.NeonCyan
import com.aistudio.gamershub.ui.theme.WarningAmber

@Composable
fun StoresScreen(
    activeStore: StoreType,
    storeGames: Map<StoreType, List<StoreGame>>,
    storeUsernames: Map<StoreType, String?>,
    storeSyncing: Boolean,
    selectedGame: StoreGame?,
    gogBuildCheckResult: String?,
    freeGamesState: UiState<List<FreeGamePromo>>,
    onSelectStore: (StoreType) -> Unit,
    onLaunchOAuth: (StoreType) -> Unit,
    onSyncStore: (StoreType) -> Unit,
    onSignOutStore: (StoreType) -> Unit,
    onOpenGameDetail: (StoreGame) -> Unit,
    onCloseGameDetail: () -> Unit,
    onStageInstall: (StoreGame) -> Unit,
    onCheckGogUpdates: (StoreGame) -> Unit,
    onSetCloudSaveDir: (StoreGame, Uri) -> Unit,
    onSetExe: (StoreGame, Uri) -> Unit,
    onClearInstall: (StoreGame) -> Unit,
    onEditGameConfig: (StoreGame) -> Unit,
    onRefreshFreeGames: () -> Unit,
    onOpenPromoUrl: (String) -> Unit
) {
    if (selectedGame != null) {
        BackHandler { onCloseGameDetail() }
        StoreGameDetailView(
            game = selectedGame,
            gogBuildCheckResult = gogBuildCheckResult,
            onBack = onCloseGameDetail,
            onStageInstall = { onStageInstall(selectedGame) },
            onCheckGogUpdates = { onCheckGogUpdates(selectedGame) },
            onSetCloudSaveDir = { uri -> onSetCloudSaveDir(selectedGame, uri) },
            onSetExe = { uri -> onSetExe(selectedGame, uri) },
            onClearInstall = { onClearInstall(selectedGame) },
            onEditGameConfig = { onEditGameConfig(selectedGame) }
        )
        return
    }

    // 0 = Free Deals, 1 = GOG, 2 = Epic, 3 = Amazon
    var selectedTab by remember(activeStore) {
        mutableIntStateOf(
            when (activeStore) {
                StoreType.GOG -> 1
                StoreType.EPIC -> 2
                StoreType.AMAZON -> 3
            }
        )
    }
    var searchQuery by remember { mutableStateOf("") }
    var posterView by remember { mutableStateOf(false) }

    val tabTitles = listOf("Free Deals", "GOG", "Epic Games", "Amazon")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("stores_screen"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ScrollableTabRow(
            selectedTabIndex = selectedTab,
            edgePadding = 12.dp,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            tabTitles.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = {
                        selectedTab = idx
                        when (idx) {
                            1 -> onSelectStore(StoreType.GOG)
                            2 -> onSelectStore(StoreType.EPIC)
                            3 -> onSelectStore(StoreType.AMAZON)
                        }
                    },
                    text = { Text(title) },
                    modifier = Modifier.testTag("store_tab_$idx")
                )
            }
        }

        if (selectedTab == 0) {
            EpicFreeGamesView(
                state = freeGamesState,
                onRefresh = onRefreshFreeGames,
                onOpenUrl = onOpenPromoUrl
            )
        } else {
            val currentStore = when (selectedTab) {
                1 -> StoreType.GOG
                2 -> StoreType.EPIC
                else -> StoreType.AMAZON
            }
            val username = storeUsernames[currentStore]
            val games = storeGames[currentStore].orEmpty()
            val filtered = remember(games, searchQuery) {
                if (searchQuery.isBlank()) games
                else games.filter {
                    it.title.contains(searchQuery, ignoreCase = true) ||
                        it.developer.contains(searchQuery, ignoreCase = true)
                }
            }

            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    HubCard(borderColor = storeBrandColor(currentStore).copy(alpha = 0.5f)) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    PillBadge(text = currentStore.label, color = storeBrandColor(currentStore))
                                    Column {
                                        Text(
                                            text = username ?: "Not Connected",
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Text(
                                            text = "${games.size} titles in cached library",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            if (storeSyncing) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = storeBrandColor(currentStore))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (username == null) {
                                    Button(
                                        onClick = { onLaunchOAuth(currentStore) },
                                        colors = ButtonDefaults.buttonColors(containerColor = storeBrandColor(currentStore)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("store_signin_button")
                                    ) {
                                        Icon(Icons.Filled.Login, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Sign In to ${currentStore.label}")
                                    }
                                } else {
                                    Button(
                                        onClick = { onSyncStore(currentStore) },
                                        enabled = !storeSyncing,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("store_sync_button")
                                    ) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Sync Library")
                                    }
                                    OutlinedButton(
                                        onClick = { onSignOutStore(currentStore) },
                                        modifier = Modifier.testTag("store_signout_button")
                                    ) {
                                        Icon(Icons.Filled.Logout, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Sign Out")
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Filter ${currentStore.label} library...") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("store_search_input")
                        )
                        IconButton(
                            onClick = { posterView = !posterView },
                            modifier = Modifier.testTag("store_layout_toggle")
                        ) {
                            Icon(
                                imageVector = if (posterView) Icons.Filled.ViewList else Icons.Filled.GridView,
                                contentDescription = "Toggle list or poster view"
                            )
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    item {
                        HubCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.img_empty_library),
                                    contentDescription = stringResource(R.string.cd_empty_library),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(150.dp)
                                        .clip(MaterialTheme.shapes.medium)
                                )
                                Text(
                                    text = if (username == null) "Sign in to sync your ${currentStore.label} PC library" else "No matching games found",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Supports OAuth2 login, library caching, cloud save folder linking, executable selection, and per-game optimization profiles.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else if (posterView) {
                    items(filtered.chunked(2), key = { row -> row.joinToString { it.id } }) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { game ->
                                StorePosterCard(
                                    game = game,
                                    onClick = { onOpenGameDetail(game) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else {
                    items(filtered, key = { "${it.store}_${it.id}" }) { game ->
                        StoreListCard(game = game, onClick = { onOpenGameDetail(game) })
                    }
                }
            }
        }
    }
}

@Composable
private fun EpicFreeGamesView(
    state: UiState<List<FreeGamePromo>>,
    onRefresh: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .widthIn(max = 960.dp)
            .fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(stringResource(R.string.free_games_title), style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Live feed from Epic Games Store promotions",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onRefresh, modifier = Modifier.testTag("free_games_refresh")) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.cd_refresh))
                }
            }
        }

        when (state) {
            is UiState.Loading -> item { LoadingStateBox("Loading Epic Free Games...") }
            is UiState.Error -> item { ErrorRetryBox(state.message, onRefresh) }
            is UiState.Success -> {
                val nowList = state.data.filter { it.isFreeNow }
                val soonList = state.data.filter { !it.isFreeNow }
                if (nowList.isNotEmpty()) {
                    item {
                        Text(stringResource(R.string.free_this_week), style = MaterialTheme.typography.titleMedium, color = FreePromoGreen)
                    }
                    items(nowList, key = { "now_${it.id}" }) { promo ->
                        FreePromoCard(promo = promo, onOpenUrl = { onOpenUrl(promo.storeUrl) })
                    }
                }
                if (soonList.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.free_coming_soon), style = MaterialTheme.typography.titleMedium, color = ElectricViolet)
                    }
                    items(soonList, key = { "soon_${it.id}" }) { promo ->
                        FreePromoCard(promo = promo, onOpenUrl = { onOpenUrl(promo.storeUrl) })
                    }
                }
            }
        }
    }
}

@Composable
private fun FreePromoCard(
    promo: FreeGamePromo,
    onOpenUrl: () -> Unit
) {
    HubCard(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onOpenUrl)
            .testTag("free_promo_card_${promo.id}")
    ) {
        Column {
            if (promo.imageUrl.isNotEmpty()) {
                AsyncImage(
                    model = promo.imageUrl,
                    contentDescription = promo.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(172.dp)
                )
            }
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PillBadge(
                        text = if (promo.isFreeNow) "FREE THIS WEEK" else "COMING SOON",
                        color = if (promo.isFreeNow) FreePromoGreen else ElectricViolet
                    )
                    if (promo.originalPrice.isNotEmpty()) {
                        Text(
                            text = "Reg. ${promo.originalPrice}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(promo.title, style = MaterialTheme.typography.titleMedium)
                if (promo.description.isNotBlank()) {
                    Text(
                        text = promo.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${promo.seller} • ${promo.dateWindowLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = onOpenUrl,
                        modifier = Modifier.testTag("claim_free_btn_${promo.id}")
                    ) {
                        Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Store Page")
                    }
                }
            }
        }
    }
}

@Composable
private fun StoreListCard(game: StoreGame, onClick: () -> Unit) {
    HubCard(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("game_card_${game.id}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (game.imageUrl.isNotEmpty()) {
                AsyncImage(
                    model = game.imageUrl,
                    contentDescription = game.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(MaterialTheme.shapes.small)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(MaterialTheme.shapes.small),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.SportsEsports, contentDescription = null, tint = storeBrandColor(game.store))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = game.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (game.developer.isNotEmpty()) {
                    Text(
                        text = game.developer,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PillBadge(text = game.store.label, color = storeBrandColor(game.store))
                    if (game.isInstalled) PillBadge(text = "Staged", color = FreePromoGreen)
                    if (game.isPartial) PillBadge(text = "Partial", color = WarningAmber)
                    if (game.eosSdkDetected) PillBadge(text = "EOS", color = NeonCyan)
                }
            }
        }
    }
}

@Composable
private fun StorePosterCard(
    game: StoreGame,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("game_poster_${game.id}"),
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium
    ) {
        Column {
            AsyncImage(
                model = game.imageUrl,
                contentDescription = game.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(145.dp)
            )
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(game.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (game.isInstalled) {
                    PillBadge(text = "Staged", color = FreePromoGreen)
                }
            }
        }
    }
}

@Composable
private fun StoreGameDetailView(
    game: StoreGame,
    gogBuildCheckResult: String?,
    onBack: () -> Unit,
    onStageInstall: () -> Unit,
    onCheckGogUpdates: () -> Unit,
    onSetCloudSaveDir: (Uri) -> Unit,
    onSetExe: (Uri) -> Unit,
    onClearInstall: () -> Unit,
    onEditGameConfig: () -> Unit
) {
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onSetCloudSaveDir(uri)
    }
    val exeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onSetExe(uri)
    }

    LazyColumn(
        modifier = Modifier
            .widthIn(max = 960.dp)
            .fillMaxSize()
            .testTag("game_detail_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("game_detail_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = game.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (game.imageUrl.isNotEmpty() || game.heroUrl.isNotEmpty()) {
            item {
                AsyncImage(
                    model = game.heroUrl.ifEmpty { game.imageUrl },
                    contentDescription = game.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(MaterialTheme.shapes.large)
                )
            }
        }

        item {
            HubCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillBadge(text = game.store.label, color = storeBrandColor(game.store))
                        if (game.isInstalled) PillBadge(text = "Staged Locally", color = FreePromoGreen)
                        if (game.isDlc) PillBadge(text = "DLC", color = ElectricViolet)
                    }
                    if (game.developer.isNotEmpty()) {
                        Text("Developer: ${game.developer}", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (game.releaseDate.isNotEmpty()) {
                        Text("Release: ${game.releaseDate}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (game.description.isNotBlank()) {
                        Text(game.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        item {
            HubCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Container & Install Pipeline", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Install path: ${game.installDir.ifEmpty { "Not staged yet" }}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Executable: ${game.exePath.ifEmpty { "Auto-detect / not linked" }}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onStageInstall,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("stage_install_button")
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (game.isInstalled) "Re-stage" else "Stage Install")
                        }
                        OutlinedButton(
                            onClick = { exeLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pick_exe_button")
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Set .exe")
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onEditGameConfig,
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("edit_game_config_button")
                        ) {
                            Icon(Icons.Filled.Tune, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Edit Game Config")
                        }
                        if (game.isInstalled) {
                            OutlinedButton(
                                onClick = onClearInstall,
                                modifier = Modifier.testTag("clear_install_button")
                            ) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        if (game.store == StoreType.GOG) {
            item {
                HubCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("GOG Content System & Cloud Saves", style = MaterialTheme.typography.titleMedium)
                        if (gogBuildCheckResult != null) {
                            Text(gogBuildCheckResult, style = MaterialTheme.typography.bodySmall, color = NeonCyan)
                        }
                        if (game.cloudSaveDir.isNotEmpty()) {
                            Text(
                                "Cloud save directory: ${game.cloudSaveDir}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onCheckGogUpdates,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("gog_check_updates_button")
                            ) {
                                Icon(Icons.Filled.Update, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Check Builds")
                            }
                            OutlinedButton(
                                onClick = { folderLauncher.launch(null) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("gog_cloud_folder_button")
                            ) {
                                Icon(Icons.Filled.CloudUpload, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Cloud Folder")
                            }
                        }
                    }
                }
            }
        }
    }
}
