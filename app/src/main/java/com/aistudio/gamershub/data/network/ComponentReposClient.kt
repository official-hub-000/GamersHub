package com.aistudio.gamershub.data.network

import android.content.Context
import com.aistudio.gamershub.data.local.PrefsStore
import com.aistudio.gamershub.data.model.ComponentCategory
import com.aistudio.gamershub.data.model.RemoteAsset
import com.aistudio.gamershub.data.model.RemoteRepo
import com.aistudio.gamershub.data.model.RepoKind
import org.json.JSONArray
import org.json.JSONObject

object ComponentReposClient {
    val repositories: List<RemoteRepo> = listOf(
        RemoteRepo(
            id = "kimchi_github_releases",
            name = "Kimchi AdrenoTools Releases (GitHub)",
            subtitle = "Direct Mesa Turnip & Adreno Vulkan drivers",
            url = "https://api.github.com/repos/K11MCH1/AdrenoToolsDrivers/releases?per_page=15",
            kind = RepoKind.GPU_DRIVERS
        ),
        RemoteRepo(
            id = "arihany_wcphub",
            name = "Arihany WCPHub",
            subtitle = "DXVK, VKD3D-Proton, Box64 & FEXCore WCP packs",
            url = "https://raw.githubusercontent.com/Arihany/WinlatorWCPHub/refs/heads/main/pack.json",
            kind = RepoKind.ARIHANY_WCP
        ),
        RemoteRepo(
            id = "banner_nightlies",
            name = "The412Banner Nightlies",
            subtitle = "Latest automated DXVK / VKD3D / FEXCore builds",
            url = "https://raw.githubusercontent.com/The412Banner/Nightlies/refs/heads/main/nightlies_components.json",
            kind = RepoKind.BANNER_NIGHTLIES
        ),
        RemoteRepo(
            id = "kimchi_drivers",
            name = "Kimchi Turnip Manifest",
            subtitle = "Adreno 6xx/7xx Mesa Turnip Vulkan releases",
            url = "https://raw.githubusercontent.com/The412Banner/Nightlies/refs/heads/main/kimchi_drivers.json",
            kind = RepoKind.GPU_DRIVERS
        ),
        RemoteRepo(
            id = "stevenmxz_drivers",
            name = "StevenMXZ GPU Drivers",
            subtitle = "Adreno & Mesa Turnip forks",
            url = "https://raw.githubusercontent.com/The412Banner/Nightlies/refs/heads/main/stevenmxz_drivers.json",
            kind = RepoKind.GPU_DRIVERS
        ),
        RemoteRepo(
            id = "mtr_drivers",
            name = "MTR GPU Drivers",
            subtitle = "Community Turnip / Adreno builds",
            url = "https://raw.githubusercontent.com/The412Banner/Nightlies/refs/heads/main/mtr_drivers.json",
            kind = RepoKind.GPU_DRIVERS
        ),
        RemoteRepo(
            id = "white_drivers",
            name = "Whitebelyash GPU Drivers",
            subtitle = "Qualcomm & Turnip driver packages",
            url = "https://raw.githubusercontent.com/The412Banner/Nightlies/refs/heads/main/white_drivers.json",
            kind = RepoKind.GPU_DRIVERS
        )
    )

    suspend fun fetchRepoAssets(ctx: Context, repo: RemoteRepo): Result<List<RemoteAsset>> {
        val sources = PrefsStore.sourcesPrefs(ctx)
        return HttpClients.getString(
            repo.url,
            mapOf("User-Agent" to "GamersHub/3.7.5", "Accept" to "application/json")
        ).mapCatching { body ->
            val trimmed = body.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("assets")
                        ?: root.optJSONArray("components")
                        ?: root.optJSONArray("drivers")
                        ?: root.optJSONArray("items")
                        ?: JSONArray()
                }
                else -> JSONArray()
            }
            val assets = mutableListOf<RemoteAsset>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                // GitHub Releases object format: has nested "assets" array and "tag_name"
                val nestedAssets = obj.optJSONArray("assets")
                if (nestedAssets != null && !obj.has("remoteUrl") && !obj.has("url")) {
                    val tag = obj.optString("tag_name", obj.optString("name", ""))
                    for (j in 0 until nestedAssets.length()) {
                        val a = nestedAssets.optJSONObject(j) ?: continue
                        val dlUrl = a.optString("browser_download_url", "")
                        if (dlUrl.isEmpty()) continue
                        val fileName = a.optString("name", dlUrl.substringAfterLast('/'))
                        val detected = detectCategory(fileName, "gpu driver")
                        assets += RemoteAsset(
                            name = fileName,
                            category = detected.badge,
                            version = tag,
                            downloadUrl = dlUrl,
                            notes = obj.optString("name", tag),
                            repoId = repo.id,
                            isDownloaded = sources.contains("dl:$dlUrl")
                        )
                    }
                    continue
                }

                val rawType = obj.optString("type", "")
                if (rawType.equals("wine", ignoreCase = true) || rawType.equals("proton", ignoreCase = true)) {
                    continue
                }
                val remoteUrl = obj.optString("remoteUrl", "")
                    .ifEmpty { obj.optString("url", "") }
                    .ifEmpty { obj.optString("browser_download_url", "") }
                if (remoteUrl.isEmpty()) continue

                val verName = obj.optString("verName", obj.optString("version", obj.optString("tag_name", "")))
                val fileName = obj.optString("name", "").ifEmpty {
                    remoteUrl.substringAfterLast('/').ifEmpty {
                        "${rawType.ifEmpty { "component" }}-$verName.wcp"
                    }
                }
                val detected = detectCategory(fileName, rawType)
                assets += RemoteAsset(
                    name = fileName,
                    category = detected.badge,
                    version = verName,
                    downloadUrl = remoteUrl,
                    notes = obj.optString("description", rawType),
                    repoId = repo.id,
                    isDownloaded = sources.contains("dl:$remoteUrl")
                )
            }
            assets
        }
    }

    fun detectCategory(name: String, rawType: String = ""): ComponentCategory {
        val combined = "$name $rawType".lowercase()
        return when {
            "dxvk" in combined -> ComponentCategory.DXVK
            "vkd3d" in combined -> ComponentCategory.VKD3D
            "box64" in combined -> ComponentCategory.BOX64
            "fex" in combined -> ComponentCategory.FEXCORE
            "turnip" in combined || "adreno" in combined || "vulkan" in combined ||
                "driver" in combined || "qualcomm" in combined || "freedreno" in combined ||
                "gpu" in combined -> ComponentCategory.GPU_DRIVER
            else -> ComponentCategory.OTHER
        }
    }
}
