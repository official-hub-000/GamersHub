package com.aistudio.gamershub.data.network

import android.net.Uri
import org.json.JSONObject

object VoiceSignalingClient {
    private const val BASE = "https://bannerhub-api.the412banner.workers.dev"

    suspend fun checkNicknameAvailable(nick: String): Result<Boolean> {
        val url = "$BASE/voice/nick/check?nick=${Uri.encode(nick)}"
        return HttpClients.getString(url).mapCatching { body ->
            val obj = JSONObject(body)
            obj.optBoolean("available", false)
        }
    }

    suspend fun claimNickname(nick: String, clientId: String): Result<Boolean> {
        val body = JSONObject().apply {
            put("nick", nick)
            put("client_id", clientId)
        }.toString()
        return HttpClients.postJson("$BASE/voice/nick/claim", body).mapCatching { resp ->
            val obj = JSONObject(resp)
            obj.optBoolean("ok", obj.optBoolean("success", true))
        }
    }

    fun buildRoomUrl(roomCode: String, clientId: String, nickname: String): String {
        return "$BASE/voice/room?room=${Uri.encode(roomCode)}" +
            "&self=${Uri.encode(clientId)}" +
            "&name=${Uri.encode(nickname)}"
    }
}
