package com.aistudio.gamershub.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aistudio.gamershub.R
import com.aistudio.gamershub.data.model.ComponentCategory
import com.aistudio.gamershub.data.model.ComponentEntry
import com.aistudio.gamershub.data.model.RemoteAsset
import com.aistudio.gamershub.data.model.RemoteRepo
import com.aistudio.gamershub.data.network.ComponentReposClient
import com.aistudio.gamershub.ui.UiState
import com.aistudio.gamershub.ui.components.ErrorRetryBox
import com.aistudio.gamershub.ui.components.HubCard
import com.aistudio.gamershub.ui.components.LoadingStateBox
import com.aistudio.gamershub.ui.components.PillBadge
import com.aistudio.gamershub.ui.components.componentCategoryColor
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.FreePromoGreen

@Composable
fun ComponentsScreen(
    installed: List<ComponentEntry>,
    selectedRepo: RemoteRepo?,
    repoAssetsState: UiState<List<RemoteAsset>>,
    onInjectArchive: (Uri, String) -> Unit,
    onBackup: (String) -> Unit,
    onRestore: (String) -> Unit,
    onRemove: (String) -> Unit,
    onRemoveAllManaged: () -> Unit,
    onOpenRepo: (RemoteRepo) -> Unit,
    onCloseRepo: () -> Unit,
    onDownloadAsset: (RemoteAsset) -> Unit
) {
    val ctx = LocalContext.current
    var activeTab by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf<String?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = resolveDisplayName(ctx, uri)
            onInjectArchive(uri, name)
        }
    }

    if (activeTab == 1 && selectedRepo != null) {
        BackHandler { onCloseRepo() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("components_screen"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabRow(selectedTabIndex = activeTab, containerColor = MaterialTheme.colorScheme.surface) {
            Tab(
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                text = { Text("Installed (${installed.size})") },
                modifier = Modifier.testTag("components_tab_installed")
            )
            Tab(
                selected = activeTab == 1,
                onClick = { activeTab = 1 },
                text = { Text("Online Repos") },
                modifier = Modifier.testTag("components_tab_online")
            )
        }

        if (activeTab == 0) {
            val filtered = remember(installed, search) {
                if (search.isBlank()) installed
                else installed.filter {
                    it.name.contains(search, ignoreCase = true) ||
                        it.category.badge.contains(search, ignoreCase = true)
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { filePicker.launch(arrayOf("*/*")) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("inject_component_button")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Inject WCP / ZIP")
                        }
                        if (installed.any { it.isBannerHubManaged }) {
                            OutlinedButton(
                                onClick = onRemoveAllManaged,
                                modifier = Modifier.testTag("remove_managed_components_button")
                            ) {
                                Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Clean Managed")
                            }
                        }
                    }
                }

                item {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Filter DXVK, VKD3D, Box64, FEXCore, Turnip...") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("components_search_input")
                    )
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
                                        .height(140.dp)
                                        .clip(MaterialTheme.shapes.medium)
                                )
                                Text("No components installed", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Inject a local .wcp, .zip, .tar.zst, or .tar.xz package, or browse Online Repos to download DXVK, VKD3D-Proton, Box64, FEXCore, and Turnip GPU drivers.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(filtered, key = { it.name }) { comp ->
                        InstalledComponentCard(
                            comp = comp,
                            onBackup = { onBackup(comp.name) },
                            onRestore = { onRestore(comp.name) },
                            onRemove = { onRemove(comp.name) }
                        )
                    }
                }
            }
        } else {
            if (selectedRepo == null) {
                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = 960.dp)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text("Community Component Repositories", style = MaterialTheme.typography.titleLarge)
                    }
                    items(ComponentReposClient.repositories, key = { it.id }) { repo ->
                        HubCard(
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.medium)
                                .clickable {
                                    categoryFilter = null
                                    onOpenRepo(repo)
                                }
                                .testTag("repo_card_${repo.id}")
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(repo.name, style = MaterialTheme.typography.titleMedium)
                                Text(repo.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = 960.dp)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onCloseRepo, modifier = Modifier.testTag("repo_back_button")) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                            }
                            Spacer(Modifier.width(4.dp))
                            Text(selectedRepo.name, style = MaterialTheme.typography.titleLarge)
                        }
                    }

                    item {
                        val categories = listOf("DXVK", "VKD3D", "Box64", "FEXCore", "GPU Driver")
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = categoryFilter == null,
                                    onClick = { categoryFilter = null },
                                    label = { Text("All") }
                                )
                            }
                            items(categories) { cat ->
                                FilterChip(
                                    selected = categoryFilter == cat,
                                    onClick = { categoryFilter = if (categoryFilter == cat) null else cat },
                                    label = { Text(cat) }
                                )
                            }
                        }
                    }

                    when (repoAssetsState) {
                        is UiState.Loading -> item { LoadingStateBox("Fetching ${selectedRepo.name} manifest...") }
                        is UiState.Error -> item { ErrorRetryBox(repoAssetsState.message) { onOpenRepo(selectedRepo) } }
                        is UiState.Success -> {
                            val list = repoAssetsState.data.filter {
                                categoryFilter == null || it.category.equals(categoryFilter, ignoreCase = true)
                            }
                            if (list.isEmpty()) {
                                item {
                                    Text(
                                        "No assets matching this category.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                items(list, key = { it.downloadUrl }) { asset ->
                                    val catEnum = ComponentCategory.entries.firstOrNull { it.badge == asset.category }
                                        ?: ComponentCategory.OTHER
                                    HubCard(modifier = Modifier.testTag("remote_asset_${asset.name}")) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    PillBadge(text = asset.category, color = componentCategoryColor(catEnum))
                                                    if (asset.isDownloaded) {
                                                        Icon(
                                                            Icons.Filled.CheckCircle,
                                                            contentDescription = "Already downloaded",
                                                            tint = FreePromoGreen,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                }
                                                Text(
                                                    asset.name,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (asset.version.isNotEmpty()) {
                                                    Text(
                                                        "Version: ${asset.version}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                            Button(
                                                onClick = { onDownloadAsset(asset) },
                                                modifier = Modifier.testTag("download_asset_${asset.name}")
                                            ) {
                                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Get")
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
private fun InstalledComponentCard(
    comp: ComponentEntry,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    onRemove: () -> Unit
) {
    HubCard(modifier = Modifier.testTag("installed_component_${comp.name}")) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(comp.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${comp.fileCount} files • ${comp.sizeBytes / 1024} KB",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                PillBadge(text = comp.category.badge, color = componentCategoryColor(comp.category))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onBackup,
                    modifier = Modifier.testTag("backup_component_${comp.name}")
                ) {
                    Icon(Icons.Filled.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Backup")
                }
                if (comp.hasBackup) {
                    OutlinedButton(
                        onClick = onRestore,
                        modifier = Modifier.testTag("restore_component_${comp.name}")
                    ) {
                        Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Restore")
                    }
                }
                OutlinedButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("remove_component_${comp.name}")
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

private fun resolveDisplayName(ctx: android.content.Context, uri: Uri): String {
    ctx.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) {
            return cursor.getString(idx) ?: "component.wcp"
        }
    }
    return uri.lastPathSegment ?: "component.wcp"
}
