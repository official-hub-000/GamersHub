package com.aistudio.gamershub.data.local

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.aistudio.gamershub.data.model.ConfigComponentRef
import com.aistudio.gamershub.data.model.GraphicsEnhancementConfig
import com.aistudio.gamershub.data.model.HudDetailedConfig
import com.aistudio.gamershub.data.model.MyUploadedConfig
import com.aistudio.gamershub.data.model.PerGameConfig
import com.aistudio.gamershub.data.model.StoreGame
import com.aistudio.gamershub.data.model.StoreType
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object PrefsStore {
    private val json = Json { ignoreUnknownKeys = true }

    fun mainPrefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("bh_prefs", Context.MODE_PRIVATE)

    fun gogPrefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("bh_gog_prefs", Context.MODE_PRIVATE)

    fun epicPrefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("bh_epic_prefs", Context.MODE_PRIVATE)

    fun amazonPrefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("bh_amazon_prefs", Context.MODE_PRIVATE)

    fun sourcesPrefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("banners_sources", Context.MODE_PRIVATE)

    fun votesPrefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("bh_config_votes", Context.MODE_PRIVATE)

    fun reportsPrefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("bh_config_reports", Context.MODE_PRIVATE)

    fun libraryPrefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("bh_library", Context.MODE_PRIVATE)

    fun gameConfigPrefs(ctx: Context, gameId: String): SharedPreferences =
        ctx.getSharedPreferences("pc_g_setting$gameId", Context.MODE_PRIVATE)

    // ── Store Auth Helpers ───────────────────────────────────────────────────
    fun saveGogTokens(
        ctx: Context,
        accessToken: String,
        refreshToken: String?,
        userId: String?,
        username: String
    ) {
        val now = (System.currentTimeMillis() / 1000L).toInt()
        gogPrefs(ctx).edit().apply {
            putString("access_token", accessToken)
            if (!refreshToken.isNullOrEmpty()) putString("refresh_token", refreshToken)
            if (!userId.isNullOrEmpty()) putString("user_id", userId)
            putString("username", username)
            putInt("bh_gog_login_time", now)
            putInt("bh_gog_expires_in", 3600)
        }.apply()
    }

    fun saveEpicTokens(ctx: Context, accessToken: String, refreshToken: String, username: String) {
        val now = (System.currentTimeMillis() / 1000L).toInt()
        epicPrefs(ctx).edit()
            .putString("access_token", accessToken)
            .putString("refresh_token", refreshToken)
            .putString("username", username)
            .putInt("login_time", now)
            .apply()
    }

    fun saveAmazonTokens(
        ctx: Context,
        accessToken: String,
        refreshToken: String,
        deviceSerial: String,
        username: String
    ) {
        amazonPrefs(ctx).edit()
            .putString("access_token", accessToken)
            .putString("refresh_token", refreshToken)
            .putString("device_serial", deviceSerial)
            .putString("username", username)
            .apply()
    }

    fun getStoreUsername(ctx: Context, store: StoreType): String? = when (store) {
        StoreType.GOG -> {
            val p = gogPrefs(ctx)
            if (p.getString("access_token", null) != null) p.getString("username", "GOG Player") else null
        }
        StoreType.EPIC -> {
            val p = epicPrefs(ctx)
            if (p.getString("access_token", null) != null) p.getString("username", "Epic Player") else null
        }
        StoreType.AMAZON -> {
            val p = amazonPrefs(ctx)
            if (p.getString("access_token", null) != null) p.getString("username", "Amazon Player") else null
        }
    }

    fun signOutStore(ctx: Context, store: StoreType) {
        when (store) {
            StoreType.GOG -> gogPrefs(ctx).edit().remove("access_token").remove("refresh_token").remove("username").apply()
            StoreType.EPIC -> epicPrefs(ctx).edit().remove("access_token").remove("refresh_token").remove("username").apply()
            StoreType.AMAZON -> amazonPrefs(ctx).edit().remove("access_token").remove("refresh_token").remove("username").apply()
        }
    }

    // ── Cached Store Games ───────────────────────────────────────────────────
    fun cacheStoreGames(ctx: Context, store: StoreType, games: List<StoreGame>) {
        mainPrefs(ctx).edit()
            .putString("cached_games_${store.name}", json.encodeToString(games))
            .apply()
    }

    fun loadCachedStoreGames(ctx: Context, store: StoreType): List<StoreGame> {
        val raw = mainPrefs(ctx).getString("cached_games_${store.name}", null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<StoreGame>>(raw) }.getOrDefault(emptyList())
    }

    // ── Per-Game Settings (pc_g_setting<gameId>) ─────────────────────────────
    fun loadPerGameConfig(ctx: Context, gameId: String, gameName: String = "Default Profile"): PerGameConfig {
        val p = gameConfigPrefs(ctx, gameId)
        val fg = ctx.getSharedPreferences("bh_framegen", Context.MODE_PRIVATE)
        val main = mainPrefs(ctx)
        return PerGameConfig(
            gameId = gameId,
            gameName = p.getString("game_name", gameName) ?: gameName,
            vramLimitMb = p.getInt("vram_limit_mb", 4096),
            cpuAffinityMask = p.getInt("cpu_affinity_mask", 0xFF),
            cpuTranslator = p.getInt("cpu_translator", 2),
            fpsLimit = p.getInt("fps_limit", 60),
            dxvkAsync = p.getBoolean("dxvk_async", true),
            esync = p.getBoolean("esync", true),
            frameGenEnabled = fg.getBoolean("fg_enabled", false),
            frameGenFlowScale = fg.getFloat("fg_flow_scale", 0.5f),
            frameGenModel = fg.getInt("fg_model", 0),
            vibrationMode = p.getInt("vibration_mode", main.getInt("vibration_mode", 1)),
            vibrationIntensity = p.getInt("vibration_intensity", main.getInt("vibration_intensity", 80)),
            audioMode = p.getInt("audio_mode", main.getInt("audio_mode", 0)),
            rtsTouchEnabled = p.getBoolean("rts_touch_enabled", false)
        )
    }

    fun savePerGameConfig(ctx: Context, cfg: PerGameConfig) {
        gameConfigPrefs(ctx, cfg.gameId).edit()
            .putString("game_name", cfg.gameName)
            .putInt("vram_limit_mb", cfg.vramLimitMb)
            .putInt("cpu_affinity_mask", cfg.cpuAffinityMask)
            .putInt("cpu_translator", cfg.cpuTranslator)
            .putInt("fps_limit", cfg.fpsLimit)
            .putBoolean("dxvk_async", cfg.dxvkAsync)
            .putBoolean("esync", cfg.esync)
            .putInt("vibration_mode", cfg.vibrationMode)
            .putInt("vibration_intensity", cfg.vibrationIntensity)
            .putInt("audio_mode", cfg.audioMode)
            .putBoolean("rts_touch_enabled", cfg.rtsTouchEnabled)
            .apply()

        ctx.getSharedPreferences("bh_framegen", Context.MODE_PRIVATE).edit()
            .putBoolean("fg_enabled", cfg.frameGenEnabled)
            .putFloat("fg_flow_scale", cfg.frameGenFlowScale)
            .putInt("fg_model", cfg.frameGenModel)
            .apply()

        mainPrefs(ctx).edit()
            .putInt("vibration_mode", cfg.vibrationMode)
            .putInt("vibration_intensity", cfg.vibrationIntensity)
            .putInt("audio_mode", cfg.audioMode)
            .apply()
    }

    fun exportPerGameConfigJson(
        ctx: Context,
        cfg: PerGameConfig,
        socName: String,
        uploadToken: String
    ): String {
        val sp = sourcesPrefs(ctx)
        val comps = JSONArray()
        for ((k, v) in sp.all) {
            if (k.startsWith("url_for:")) {
                val compName = k.removePrefix("url_for:")
                val typeName = sp.getString("$compName:type", "Component") ?: "Component"
                comps.put(
                    JSONObject().apply {
                        put("name", compName)
                        put("url", v.toString())
                        put("type", typeName)
                    }
                )
            }
        }
        val settingsObj = JSONObject().apply {
            put("vram_limit_mb", cfg.vramLimitMb)
            put("cpu_affinity_mask", cfg.cpuAffinityMask)
            put("cpu_translator", cfg.cpuTranslator)
            put("fps_limit", cfg.fpsLimit)
            put("dxvk_async", cfg.dxvkAsync)
            put("esync", cfg.esync)
            put("fg_enabled", cfg.frameGenEnabled)
            put("fg_flow_scale", cfg.frameGenFlowScale.toDouble())
            put("fg_model", cfg.frameGenModel)
            put("vibration_mode", cfg.vibrationMode)
            put("vibration_intensity", cfg.vibrationIntensity)
            put("audio_mode", cfg.audioMode)
            put("rts_touch_enabled", cfg.rtsTouchEnabled)
        }
        val metaObj = JSONObject().apply {
            put("app_source", "bannerhub")
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            put("soc", socName)
            put("bh_version", "3.7.5")
            put("upload_token", uploadToken)
            put("settings_count", settingsObj.length())
            put("components_count", comps.length())
        }
        return JSONObject().apply {
            put("meta", metaObj)
            put("settings", settingsObj)
            put("components", comps)
        }.toString(2)
    }

    fun applyImportedSettings(ctx: Context, gameId: String, gameName: String, settings: Map<String, String>) {
        val base = loadPerGameConfig(ctx, gameId, gameName)
        val updated = base.copy(
            vramLimitMb = settings["vram_limit_mb"]?.toIntOrNull() ?: base.vramLimitMb,
            cpuAffinityMask = settings["cpu_affinity_mask"]?.toIntOrNull() ?: base.cpuAffinityMask,
            cpuTranslator = settings["cpu_translator"]?.toIntOrNull() ?: base.cpuTranslator,
            fpsLimit = settings["fps_limit"]?.toIntOrNull() ?: base.fpsLimit,
            dxvkAsync = settings["dxvk_async"]?.toBooleanStrictOrNull() ?: base.dxvkAsync,
            esync = settings["esync"]?.toBooleanStrictOrNull() ?: base.esync,
            frameGenEnabled = settings["fg_enabled"]?.toBooleanStrictOrNull() ?: base.frameGenEnabled,
            frameGenFlowScale = settings["fg_flow_scale"]?.toFloatOrNull() ?: base.frameGenFlowScale,
            frameGenModel = settings["fg_model"]?.toIntOrNull() ?: base.frameGenModel,
            vibrationMode = settings["vibration_mode"]?.toIntOrNull() ?: base.vibrationMode,
            vibrationIntensity = settings["vibration_intensity"]?.toIntOrNull() ?: base.vibrationIntensity,
            audioMode = settings["audio_mode"]?.toIntOrNull() ?: base.audioMode,
            rtsTouchEnabled = settings["rts_touch_enabled"]?.toBooleanStrictOrNull() ?: base.rtsTouchEnabled
        )
        savePerGameConfig(ctx, updated)
    }

    // ── Community Votes, Reports & My Uploads ────────────────────────────────
    fun hasVoted(ctx: Context, sha: String): Boolean = votesPrefs(ctx).getBoolean(sha, false)
    fun markVoted(ctx: Context, sha: String) = votesPrefs(ctx).edit().putBoolean(sha, true).apply()

    fun hasReported(ctx: Context, sha: String): Boolean = reportsPrefs(ctx).getBoolean(sha, false)
    fun markReported(ctx: Context, sha: String) = reportsPrefs(ctx).edit().putBoolean(sha, true).apply()

    fun saveMyUpload(ctx: Context, item: MyUploadedConfig) {
        val current = loadMyUploads(ctx).toMutableList()
        current.removeAll { it.sha == item.sha }
        current.add(0, item)
        val arr = JSONArray()
        current.forEach { u ->
            arr.put(
                JSONObject().apply {
                    put("game", u.game)
                    put("filename", u.filename)
                    put("sha", u.sha)
                    put("upload_token", u.uploadToken)
                    put("uploaded_at", u.uploadedAt)
                }
            )
        }
        mainPrefs(ctx).edit().putString("bh_my_uploads_json", arr.toString()).apply()
    }

    fun removeMyUpload(ctx: Context, sha: String) {
        val current = loadMyUploads(ctx).filterNot { it.sha == sha }
        val arr = JSONArray()
        current.forEach { u ->
            arr.put(
                JSONObject().apply {
                    put("game", u.game)
                    put("filename", u.filename)
                    put("sha", u.sha)
                    put("upload_token", u.uploadToken)
                    put("uploaded_at", u.uploadedAt)
                }
            )
        }
        mainPrefs(ctx).edit().putString("bh_my_uploads_json", arr.toString()).apply()
    }

    fun loadMyUploads(ctx: Context): List<MyUploadedConfig> {
        val raw = mainPrefs(ctx).getString("bh_my_uploads_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        MyUploadedConfig(
                            game = o.optString("game", ""),
                            filename = o.optString("filename", ""),
                            sha = o.optString("sha", ""),
                            uploadToken = o.optString("upload_token", ""),
                            uploadedAt = o.optString("uploaded_at", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    // ── Voice Chat Identity ──────────────────────────────────────────────────
    fun getOrCreateVoiceClientId(ctx: Context): String {
        val sp = mainPrefs(ctx)
        val existing = sp.getString("voice_client_id", null)
        if (!existing.isNullOrEmpty()) return existing
        val created = UUID.randomUUID().toString()
        sp.edit().putString("voice_client_id", created).apply()
        return created
    }

    // ── Graphics Enhancement & Detailed HUD Persistence ──────────────────────
    fun loadGraphicsEnhancement(ctx: Context): GraphicsEnhancementConfig {
        val raw = mainPrefs(ctx).getString("bh_graphics_enhance_json", null)
            ?: return GraphicsEnhancementConfig()
        return runCatching { json.decodeFromString<GraphicsEnhancementConfig>(raw) }
            .getOrDefault(GraphicsEnhancementConfig())
    }

    fun saveGraphicsEnhancement(ctx: Context, cfg: GraphicsEnhancementConfig) {
        mainPrefs(ctx).edit()
            .putString("bh_graphics_enhance_json", json.encodeToString(cfg))
            .apply()
    }

    fun loadHudDetailedConfig(ctx: Context): HudDetailedConfig {
        val raw = mainPrefs(ctx).getString("bh_hud_detailed_json", null)
            ?: return HudDetailedConfig()
        return runCatching { json.decodeFromString<HudDetailedConfig>(raw) }
            .getOrDefault(HudDetailedConfig())
    }

    fun saveHudDetailedConfig(ctx: Context, cfg: HudDetailedConfig) {
        mainPrefs(ctx).edit()
            .putString("bh_hud_detailed_json", json.encodeToString(cfg))
            .apply()
    }
}
