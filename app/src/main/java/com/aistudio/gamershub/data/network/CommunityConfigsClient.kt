package com.aistudio.gamershub.data.network

import android.net.Uri
import android.util.Base64
import com.aistudio.gamershub.data.model.CommunityConfigItem
import com.aistudio.gamershub.data.model.CommunityGameSummary
import com.aistudio.gamershub.data.model.ConfigComment
import com.aistudio.gamershub.data.model.ConfigComponentRef
import com.aistudio.gamershub.data.model.ParsedConfigPackage
import org.json.JSONArray
import org.json.JSONObject

object CommunityConfigsClient {
    private const val WORKER_BASE = "https://bannerhub-configs-worker.the412banner.workers.dev"

    suspend fun fetchGames(refresh: Boolean = false): Result<List<CommunityGameSummary>> {
        val url = "$WORKER_BASE/games" + if (refresh) "?refresh=1" else ""
        return HttpClients.getString(url).mapCatching { body ->
            val trimmed = body.trim()
            val list = mutableListOf<CommunityGameSummary>()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val folder = obj.optString("game", obj.optString("game_folder", obj.optString("name", "")))
                    if (folder.isEmpty()) continue
                    val count = obj.optInt("count", obj.optInt("configs", 0))
                    list += CommunityGameSummary(
                        gameFolder = folder,
                        displayName = folder.replace('_', ' '),
                        configCount = count
                    )
                }
            } else {
                val root = JSONObject(trimmed)
                val nested = root.optJSONArray("games")
                if (nested != null) {
                    for (i in 0 until nested.length()) {
                        val obj = nested.optJSONObject(i) ?: continue
                        val folder = obj.optString("game", obj.optString("game_folder", obj.optString("name", "")))
                        if (folder.isEmpty()) continue
                        val count = obj.optInt("count", obj.optInt("configs", 0))
                        list += CommunityGameSummary(
                            gameFolder = folder,
                            displayName = folder.replace('_', ' '),
                            configCount = count
                        )
                    }
                } else {
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val folder = keys.next()
                        val count = root.optInt(folder, 0)
                        list += CommunityGameSummary(
                            gameFolder = folder,
                            displayName = folder.replace('_', ' '),
                            configCount = count
                        )
                    }
                }
            }
            list.sortedByDescending { it.configCount }
        }
    }

    suspend fun fetchConfigsForGame(
        gameFolder: String,
        refresh: Boolean = false
    ): Result<List<CommunityConfigItem>> {
        val url = "$WORKER_BASE/list?game=${Uri.encode(gameFolder)}" + if (refresh) "&refresh=1" else ""
        return HttpClients.getString(url).mapCatching { body ->
            val trimmed = body.trim()
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("configs") ?: JSONArray()
            }
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        CommunityConfigItem(
                            filename = obj.optString("filename", ""),
                            sha = obj.optString("sha", ""),
                            device = obj.optString("device", "Unknown Device"),
                            soc = obj.optString("soc", ""),
                            date = obj.optString("date", ""),
                            votes = obj.optInt("votes", 0),
                            downloads = obj.optInt("downloads", 0),
                            gameFolder = obj.optString("game_folder", gameFolder),
                            ageDays = obj.optInt("age_days", 0)
                        )
                    )
                }
            }
        }
    }

    suspend fun downloadConfig(
        gameFolder: String,
        filename: String,
        sha: String = ""
    ): Result<ParsedConfigPackage> {
        val shaParam = if (sha.isNotEmpty()) "&sha=${Uri.encode(sha)}" else ""
        val url = "$WORKER_BASE/download?game=${Uri.encode(gameFolder)}&file=${Uri.encode(filename)}$shaParam"
        return HttpClients.getString(url).mapCatching { body ->
            val root = JSONObject(body)
            val meta = root.optJSONObject("meta")
            val settingsObj = root.optJSONObject("settings") ?: if (meta == null) root else JSONObject()
            val settingsMap = linkedMapOf<String, String>()
            val keys = settingsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key == "meta" || key == "components") continue
                settingsMap[key] = settingsObj.opt(key)?.toString().orEmpty()
            }
            val comps = mutableListOf<ConfigComponentRef>()
            val compArr = root.optJSONArray("components")
            if (compArr != null) {
                for (i in 0 until compArr.length()) {
                    val c = compArr.optJSONObject(i) ?: continue
                    val name = c.optString("name", "")
                    if (name.isNotEmpty()) {
                        comps += ConfigComponentRef(
                            name = name,
                            url = c.optString("url", ""),
                            type = c.optString("type", "Component")
                        )
                    }
                }
            }
            ParsedConfigPackage(
                appSource = meta?.optString("app_source", "bannerhub").orEmpty(),
                device = meta?.optString("device", "").orEmpty(),
                soc = meta?.optString("soc", "").orEmpty(),
                bhVersion = meta?.optString("bh_version", "").orEmpty(),
                uploadToken = meta?.optString("upload_token", "").orEmpty(),
                settings = settingsMap,
                components = comps,
                rawJson = body
            )
        }
    }

    suspend fun uploadConfig(
        gameFolder: String,
        filename: String,
        rawJson: String,
        uploadToken: String
    ): Result<String> {
        val encoded = Base64.encodeToString(rawJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("game", gameFolder)
            put("filename", filename)
            put("content", encoded)
            put("upload_token", uploadToken)
        }.toString()
        return HttpClients.postJson("$WORKER_BASE/upload", payload).mapCatching { resp ->
            val obj = JSONObject(resp)
            if (!obj.optBoolean("success", false)) {
                error(obj.optString("error", "Upload failed"))
            }
            obj.optString("sha", "")
        }
    }

    suspend fun voteConfig(sha: String, gameFolder: String, filename: String): Result<Int> {
        val payload = JSONObject().apply {
            put("sha", sha)
            put("game", gameFolder)
            put("filename", filename)
        }.toString()
        return HttpClients.postJson("$WORKER_BASE/vote", payload).mapCatching { resp ->
            JSONObject(resp).optInt("votes", 0)
        }
    }

    suspend fun reportConfig(sha: String): Result<Int> {
        val payload = JSONObject().apply {
            put("sha", sha)
        }.toString()
        return HttpClients.postJson("$WORKER_BASE/report", payload).mapCatching { resp ->
            JSONObject(resp).optInt("reports", 1)
        }
    }

    suspend fun fetchComments(gameFolder: String, filename: String): Result<List<ConfigComment>> {
        val url = "$WORKER_BASE/comments?game=${Uri.encode(gameFolder)}&file=${Uri.encode(filename)}"
        return HttpClients.getString(url).mapCatching { resp ->
            val arr = JSONArray(resp)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        ConfigComment(
                            device = obj.optString("device", "Unknown"),
                            date = obj.optString("date", ""),
                            text = obj.optString("text", "")
                        )
                    )
                }
            }
        }
    }

    suspend fun postComment(
        gameFolder: String,
        filename: String,
        text: String,
        device: String
    ): Result<Int> {
        val payload = JSONObject().apply {
            put("game", gameFolder)
            put("filename", filename)
            put("text", text.take(500))
            put("device", device.replace(' ', '_'))
        }.toString()
        return HttpClients.postJson("$WORKER_BASE/comment", payload).mapCatching { resp ->
            val obj = JSONObject(resp)
            if (!obj.optBoolean("success", true)) {
                error(obj.optString("error", "Failed to post comment"))
            }
            obj.optInt("count", 1)
        }
    }

    suspend fun fetchDescription(sha: String): Result<String> {
        val url = "$WORKER_BASE/desc?sha=${Uri.encode(sha)}"
        return HttpClients.getString(url).mapCatching { resp ->
            JSONObject(resp).optString("text", "")
        }
    }

    suspend fun updateDescription(sha: String, token: String, text: String): Result<Boolean> {
        val payload = JSONObject().apply {
            put("sha", sha)
            put("token", token)
            put("text", text.take(1000))
        }.toString()
        return HttpClients.postJson("$WORKER_BASE/describe", payload).mapCatching { resp ->
            val obj = JSONObject(resp)
            obj.optBoolean("success", false)
        }
    }

    suspend fun deleteConfig(
        sha: String,
        gameFolder: String,
        filename: String,
        uploadToken: String
    ): Result<Boolean> {
        val payload = JSONObject().apply {
            put("sha", sha)
            put("game", gameFolder)
            put("filename", filename)
            put("upload_token", uploadToken)
        }.toString()
        return HttpClients.postJson("$WORKER_BASE/delete", payload).mapCatching { resp ->
            val obj = JSONObject(resp)
            obj.optBoolean("success", false)
        }
    }
}
