package com.aistudio.gamershub.data.network

import android.content.Context
import android.util.Base64
import com.aistudio.gamershub.data.local.PrefsStore
import com.aistudio.gamershub.data.model.StoreGame
import com.aistudio.gamershub.data.model.StoreType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

object StoreClients {
    // ── GOG OAuth2 & Library ─────────────────────────────────────────────────
    const val GOG_AUTH_URL =
        "https://auth.gog.com/auth" +
            "?client_id=46899977096215655" +
            "&redirect_uri=https%3A%2F%2Fembed.gog.com%2Fon_login_success%3Forigin%3Dclient" +
            "&response_type=token&layout=client2"
    const val GOG_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) GOG Galaxy/2.0"

    private const val GOG_REFRESH_URL =
        "https://auth.gog.com/token" +
            "?client_id=46899977096215655" +
            "&client_secret=9d85c43b1482497dbbce61f6e4aa173a433796eeae2ca8c5f6129f2dc4de46d9" +
            "&grant_type=refresh_token&refresh_token="

    suspend fun completeGogImplicitLogin(
        ctx: Context,
        accessToken: String,
        refreshToken: String?,
        userId: String?
    ): Result<String> {
        val username = HttpClients.getString(
            "https://embed.gog.com/userData.json",
            mapOf("Authorization" to "Bearer $accessToken")
        ).getOrNull()?.let { JSONObject(it).optString("username", "") }.orEmpty().ifEmpty { "GOG Player" }

        PrefsStore.saveGogTokens(ctx, accessToken, refreshToken, userId, username)
        return Result.success(username)
    }

    suspend fun getValidGogToken(ctx: Context): String? {
        val prefs = PrefsStore.gogPrefs(ctx)
        val token = prefs.getString("access_token", null) ?: return null
        val loginTime = prefs.getInt("bh_gog_login_time", 0)
        val expiresIn = prefs.getInt("bh_gog_expires_in", 3600)
        val now = (System.currentTimeMillis() / 1000L).toInt()
        if (loginTime > 0 && now < loginTime + expiresIn - 60) {
            return token
        }
        val refreshToken = prefs.getString("refresh_token", null) ?: return token
        val refreshed = HttpClients.getString(GOG_REFRESH_URL + refreshToken).getOrNull() ?: return token
        val json = runCatching { JSONObject(refreshed) }.getOrNull() ?: return token
        val newAccess = json.optString("access_token", "").ifEmpty { return token }
        val newRefresh = json.optString("refresh_token", "").ifEmpty { refreshToken }
        PrefsStore.saveGogTokens(ctx, newAccess, newRefresh, prefs.getString("user_id", null), prefs.getString("username", "GOG Player") ?: "GOG Player")
        return newAccess
    }

    suspend fun fetchGogLibrary(ctx: Context): Result<List<StoreGame>> = withContext(Dispatchers.IO) {
        runCatching {
            val token = getValidGogToken(ctx) ?: error("Sign in to GOG first")
            val ownedIdsResp = HttpClients.getString(
                "https://embed.gog.com/user/data/games",
                mapOf("Authorization" to "Bearer $token")
            ).getOrThrow()
            val ownedArr = JSONObject(ownedIdsResp).optJSONArray("owned") ?: JSONArray()
            val gogPrefs = PrefsStore.gogPrefs(ctx)
            val games = mutableListOf<StoreGame>()
            for (i in 0 until ownedArr.length()) {
                val gid = ownedArr.optString(i, "")
                if (gid.isEmpty()) continue
                val prodJson = HttpClients.getString(
                    "https://api.gog.com/products/$gid?expand=downloads,description",
                    mapOf("Authorization" to "Bearer $token")
                ).getOrNull()
                if (prodJson != null) {
                    val obj = JSONObject(prodJson)
                    val title = obj.optString("title", "GOG #$gid")
                    val images = obj.optJSONObject("images")
                    var thumb = images?.optString("logo2x", "").orEmpty()
                    if (thumb.isEmpty()) thumb = images?.optString("logo", "").orEmpty()
                    if (thumb.startsWith("//")) thumb = "https:$thumb"
                    val descObj = obj.optJSONObject("description")
                    val desc = descObj?.optString("lead", "").orEmpty()
                        .ifEmpty { descObj?.optString("full", "").orEmpty() }
                        .replace(Regex("<[^>]*>"), " ")
                        .trim()
                    val gameType = obj.optString("game_type", "game")
                    games += StoreGame(
                        id = gid,
                        store = StoreType.GOG,
                        title = title,
                        imageUrl = thumb,
                        description = desc,
                        developer = obj.optJSONArray("developers")?.optString(0, "").orEmpty(),
                        publisher = obj.optJSONArray("publishers")?.optString(0, "").orEmpty(),
                        category = gameType,
                        releaseDate = obj.optString("release_date", "").take(10),
                        generation = 2,
                        installDir = gogPrefs.getString("gog_dir_$gid", "").orEmpty(),
                        exePath = gogPrefs.getString("gog_exe_$gid", "").orEmpty(),
                        cloudSaveDir = gogPrefs.getString("gog_cloud_dir_$gid", "").orEmpty(),
                        isPartial = gogPrefs.contains("gog_partial_$gid"),
                        isDlc = gameType.equals("dlc", ignoreCase = true)
                    )
                }
            }
            PrefsStore.cacheStoreGames(ctx, StoreType.GOG, games)
            games
        }
    }

    suspend fun fetchGogBuildCheck(ctx: Context, gameId: String): Result<String> {
        val token = getValidGogToken(ctx)
        val url = "https://content-system.gog.com/products/$gameId/os/windows/builds?generation=2"
        val headers = if (token != null) mapOf("Authorization" to "Bearer $token") else emptyMap()
        return HttpClients.getString(url, headers).mapCatching { body ->
            val items = JSONObject(body).optJSONArray("items")
            if (items != null && items.length() > 0) {
                val b = items.optJSONObject(0)
                val ver = b?.optString("version_name", "Latest") ?: "Latest"
                val bid = b?.optString("build_id", "") ?: ""
                "Build $ver ($bid) ready on GOG Gen 2 CDN"
            } else {
                "No Windows Gen 2 build listed; Gen 1 fallback available"
            }
        }
    }

    // ── Epic Games OAuth2 & Library ──────────────────────────────────────────
    const val EPIC_AUTH_URL =
        "https://www.epicgames.com/id/login" +
            "?redirectUrl=https%3A%2F%2Fwww.epicgames.com%2Fid%2Fapi%2Fredirect" +
            "%3FclientId%3D34a02cf8f4414e29b15921876da36f9a%26responseType%3Dcode"

    private const val EPIC_BASIC_AUTH =
        "Basic MzRhMDJjZjg0NDExNGUyOWIxNTkyMTg3NmRhMzZmOWE6ZGFhZmJjY2M3Mzc3NDUwMzlkZmZlNTNkOTRmYzc2Y2Y="
    private const val EPIC_TOKEN_URL =
        "https://account-public-service-prod03.ol.epicgames.com/account/api/oauth/token"

    suspend fun exchangeEpicAuthCode(ctx: Context, code: String): Result<String> {
        return HttpClients.postForm(
            EPIC_TOKEN_URL,
            mapOf("grant_type" to "authorization_code", "code" to code, "token_type" to "eg1"),
            mapOf("Authorization" to EPIC_BASIC_AUTH)
        ).mapCatching { body ->
            val obj = JSONObject(body)
            val access = obj.optString("access_token", "")
            if (access.isEmpty()) error("Missing Epic access token")
            val refresh = obj.optString("refresh_token", "")
            val display = obj.optString("displayName", obj.optString("account_id", "Epic Player"))
            PrefsStore.saveEpicTokens(ctx, access, refresh, display)
            display
        }
    }

    suspend fun getValidEpicToken(ctx: Context): String? {
        val prefs = PrefsStore.epicPrefs(ctx)
        val token = prefs.getString("access_token", null) ?: return null
        val loginTime = prefs.getInt("login_time", 0)
        val now = (System.currentTimeMillis() / 1000L).toInt()
        if (loginTime > 0 && now < loginTime + 3500) return token
        val refresh = prefs.getString("refresh_token", null) ?: return token
        val resp = HttpClients.postForm(
            EPIC_TOKEN_URL,
            mapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "token_type" to "eg1"),
            mapOf("Authorization" to EPIC_BASIC_AUTH)
        ).getOrNull() ?: return token
        val obj = runCatching { JSONObject(resp) }.getOrNull() ?: return token
        val newAccess = obj.optString("access_token", "").ifEmpty { return token }
        val newRefresh = obj.optString("refresh_token", "").ifEmpty { refresh }
        val display = obj.optString("displayName", prefs.getString("username", "Epic Player") ?: "Epic Player")
        PrefsStore.saveEpicTokens(ctx, newAccess, newRefresh, display)
        return newAccess
    }

    suspend fun fetchEpicLibrary(ctx: Context): Result<List<StoreGame>> = withContext(Dispatchers.IO) {
        runCatching {
            val token = getValidEpicToken(ctx) ?: error("Sign in to Epic Games first")
            val games = mutableListOf<StoreGame>()
            var cursor: String? = null
            val epicPrefs = PrefsStore.epicPrefs(ctx)
            do {
                val url = "https://library-service.live.use1a.on.epicgames.com/library/api/public/items?includeMetadata=true" +
                    if (cursor != null) "&cursor=$cursor" else ""
                val resp = HttpClients.getString(
                    url,
                    mapOf("Authorization" to "Bearer $token", "User-Agent" to "Legendary/0.1.0 (GameNative)")
                ).getOrThrow()
                val json = JSONObject(resp)
                val records = json.optJSONArray("records") ?: JSONArray()
                for (i in 0 until records.length()) {
                    val rec = records.optJSONObject(i) ?: continue
                    val appName = rec.optString("appName", "")
                    val ns = rec.optString("namespace", "")
                    if (appName.isEmpty() || appName == "1" || ns == "ue" || ns == "89efe5924d3d467c839449ab6ab52e7f") continue
                    if (rec.optString("sandboxType") == "PRIVATE") continue
                    val catId = rec.optString("catalogItemId", "")
                    var title = appName
                    var dev = ""
                    var desc = ""
                    var art = ""
                    if (ns.isNotEmpty() && catId.isNotEmpty()) {
                        val catResp = HttpClients.getString(
                            "https://catalog-public-service-prod06.ol.epicgames.com/catalog/api/shared/namespace/$ns/bulk/items?id=$catId&includeDLCDetails=true&includeMainGameDetails=true&country=US",
                            mapOf("Authorization" to "Bearer $token", "User-Agent" to "Legendary/0.1.0 (GameNative)")
                        ).getOrNull()
                        if (catResp != null) {
                            val item = JSONObject(catResp).optJSONObject(catId)
                            if (item != null) {
                                title = item.optString("title", appName)
                                dev = item.optString("developer", "")
                                desc = item.optString("description", "")
                                val imgs = item.optJSONArray("keyImages")
                                if (imgs != null) {
                                    for (j in 0 until imgs.length()) {
                                        val img = imgs.optJSONObject(j) ?: continue
                                        val type = img.optString("type", "")
                                        val u = img.optString("url", "")
                                        if (u.isNotEmpty() && (type == "DieselGameBoxTall" || type == "DieselGameBox" || art.isEmpty())) {
                                            art = u
                                        }
                                    }
                                }
                            }
                        }
                    }
                    games += StoreGame(
                        id = appName,
                        store = StoreType.EPIC,
                        title = title,
                        imageUrl = art,
                        description = desc,
                        developer = dev,
                        namespace = ns,
                        catalogItemId = catId,
                        appName = appName,
                        installDir = epicPrefs.getString("epic_dir_$appName", "").orEmpty(),
                        exePath = epicPrefs.getString("epic_exe_$appName", "").orEmpty(),
                        eosSdkDetected = epicPrefs.getBoolean("epic_eos_$appName", false)
                    )
                }
                val nextCursor = json.optJSONObject("responseMetadata")?.optString("nextCursor", "").orEmpty()
                cursor = if (nextCursor.isEmpty() || nextCursor == cursor) null else nextCursor
            } while (cursor != null)
            PrefsStore.cacheStoreGames(ctx, StoreType.EPIC, games)
            games
        }
    }

    // ── Amazon Games PKCE OAuth2 & Entitlements ──────────────────────────────
    data class AmazonPkceSession(
        val verifier: String,
        val deviceSerial: String,
        val clientId: String,
        val authUrl: String
    )

    fun createAmazonAuthSession(): AmazonPkceSession {
        val random = SecureRandom()
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        val verifier = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val challengeBytes = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.encodeToString(challengeBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val deviceSerial = UUID.randomUUID().toString().replace("-", "").uppercase().take(32)
        val clientIdHex = sha256Hex("$deviceSerial#A2UMVHOX7UP4V7")
        val authUrl = "https://www.amazon.com/ap/signin" +
            "?openid.ns=http%3A%2F%2Fspecs.openid.net%2Fauth%2F2.0" +
            "&openid.claimed_id=http%3A%2F%2Fspecs.openid.net%2Fauth%2F2.0%2Fidentifier_select" +
            "&openid.identity=http%3A%2F%2Fspecs.openid.net%2Fauth%2F2.0%2Fidentifier_select" +
            "&openid.mode=checkid_setup" +
            "&openid.assoc_handle=amzn_sonic_games_launcher" +
            "&openid.return_to=https%3A%2F%2Fwww.amazon.com" +
            "&openid.oa2.response_type=code" +
            "&openid.oa2.client_id=device%3A$clientIdHex" +
            "&openid.oa2.code_challenge=$challenge" +
            "&openid.oa2.code_challenge_method=S256" +
            "&openid.oa2.scope=device_auth_access" +
            "&accountStatusPolicy=P1" +
            "&forceMobileLayout=true"
        return AmazonPkceSession(verifier, deviceSerial, clientIdHex, authUrl)
    }

    suspend fun exchangeAmazonAuthCode(
        ctx: Context,
        code: String,
        session: AmazonPkceSession
    ): Result<String> {
        val regBody = JSONObject().apply {
            put("auth_data", JSONObject().apply {
                put("authorization_code", code)
                put("client_domain", "DeviceLegacy")
                put("client_id", session.clientId)
                put("code_algorithm", "SHA-256")
                put("code_verifier", session.verifier)
                put("use_global_authentication", false)
            })
            put("registration_data", JSONObject().apply {
                put("app_name", "AGSLauncher for Windows")
                put("app_version", "3.0.9202.1")
                put("device_model", "Windows")
                put("device_name", JSONObject.NULL)
                put("device_serial", session.deviceSerial)
                put("device_type", "A2UMVHOX7UP4V7")
                put("os_version", "10.0.19044.0")
            })
            put("requested_extensions", JSONArray().put("customer_info").put("device_info"))
            put("requested_token_type", JSONArray().put("bearer").put("mac_dms"))
        }.toString()

        return HttpClients.postJson("https://api.amazon.com/auth/register", regBody).mapCatching { resp ->
            val tokens = JSONObject(resp).optJSONObject("response")
                ?.optJSONObject("success")
                ?.optJSONObject("tokens")
                ?: error("Amazon registration failed")
            val bearer = tokens.optJSONObject("bearer") ?: error("Missing Amazon bearer token")
            val access = bearer.optString("access_token", "")
            val refresh = bearer.optString("refresh_token", "")
            val username = JSONObject(resp).optJSONObject("response")
                ?.optJSONObject("success")
                ?.optJSONObject("extensions")
                ?.optJSONObject("customer_info")
                ?.optString("given_name", "Amazon Player")
                ?: "Amazon Player"
            PrefsStore.saveAmazonTokens(ctx, access, refresh, session.deviceSerial, username)
            username
        }
    }

    suspend fun fetchAmazonLibrary(ctx: Context): Result<List<StoreGame>> = withContext(Dispatchers.IO) {
        runCatching {
            val prefs = PrefsStore.amazonPrefs(ctx)
            val accessToken = prefs.getString("access_token", null) ?: error("Sign in to Amazon Games first")
            val serial = prefs.getString("device_serial", null) ?: error("Missing Amazon device serial")
            val hwHash = sha256Hex(serial).uppercase()
            val seen = linkedMapOf<String, StoreGame>()
            var nextToken: String? = null
            do {
                val reqBody = JSONObject().apply {
                    put("Operation", "GetEntitlements")
                    put("clientId", "Sonic")
                    put("syncPoint", JSONObject.NULL)
                    put("nextToken", nextToken ?: JSONObject.NULL)
                    put("maxResults", 50)
                    put("productIdFilter", JSONObject.NULL)
                    put("keyId", "d5dc8b8b-86c8-4fc4-ae93-18c0def5314d")
                    put("hardwareHash", hwHash)
                }.toString()
                val resp = HttpClients.postJson(
                    "https://gaming.amazon.com/api/distribution/entitlements",
                    reqBody,
                    mapOf(
                        "X-Amz-Target" to "com.amazon.animusdistributionservice.entitlement.AnimusEntitlementsService.GetEntitlements",
                        "x-amzn-token" to accessToken,
                        "User-Agent" to "com.amazon.agslauncher.win/3.0.9202.1",
                        "Content-Encoding" to "amz-1.0"
                    )
                ).getOrThrow()
                val json = JSONObject(resp)
                val entitlements = json.optJSONArray("entitlements") ?: JSONArray()
                for (i in 0 until entitlements.length()) {
                    val e = entitlements.optJSONObject(i) ?: continue
                    val prod = e.optJSONObject("product") ?: continue
                    val pid = prod.optString("id", "")
                    if (pid.isEmpty()) continue
                    val detail = prod.optJSONObject("productDetail")
                    val details = detail?.optJSONObject("details")
                    val art = detail?.optString("iconUrl", "").orEmpty()
                        .ifEmpty { details?.optString("logoUrl", "").orEmpty() }
                    val hero = details?.optString("backgroundUrl1", "").orEmpty()
                    seen[pid] = StoreGame(
                        id = pid,
                        store = StoreType.AMAZON,
                        title = prod.optString("title", "Amazon Game"),
                        imageUrl = art,
                        heroUrl = hero,
                        developer = details?.optString("developer", "").orEmpty(),
                        publisher = details?.optString("publisher", "").orEmpty(),
                        entitlementId = e.optString("id", ""),
                        productSku = prod.optString("sku", ""),
                        installDir = prefs.getString("amazon_dir_$pid", "").orEmpty(),
                        exePath = prefs.getString("amazon_exe_$pid", "").orEmpty()
                    )
                }
                nextToken = json.optString("nextToken", "").ifEmpty { null }
            } while (nextToken != null)
            val list = seen.values.toList()
            PrefsStore.cacheStoreGames(ctx, StoreType.AMAZON, list)
            list
        }
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
