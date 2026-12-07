package com.acnekot.nelah.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** mihomo external-controller 的 REST / WebSocket 接口 */
class Controller(private val port: Int, private val secret: String) {
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).proxy(java.net.Proxy.NO_PROXY).build()
    private val json = Json { ignoreUnknownKeys = true }
    private fun url(p: String) = "http://127.0.0.1:$port$p"
    private fun req(p: String) = Request.Builder().url(url(p)).header("Authorization", "Bearer $secret")
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private suspend fun call(r: Request): String = withContext(Dispatchers.IO) {
        http.newCall(r).execute().use { res: Response ->
            val body = res.body?.string() ?: ""
            if (!res.isSuccessful) {
                val msg = runCatching { json.parseToJsonElement(body).jsonObject["message"]?.toString()?.trim('"') }.getOrNull()
                throw IllegalStateException(msg ?: "内核返回 ${res.code}")
            }
            body
        }
    }

    suspend fun version(): String = json.parseToJsonElement(call(req("/version").build())).jsonObject["version"].toString().trim('"')
    suspend fun proxies(): JsonObject = json.parseToJsonElement(call(req("/proxies").build())).jsonObject["proxies"]?.jsonObject ?: JsonObject(emptyMap())
    suspend fun select(group: String, name: String) {
        call(req("/proxies/${enc(group)}").put(buildJsonObject { put("name", name) }.toString().toRequestBody(JSON)).build())
    }
    suspend fun delay(name: String, url: String = TEST_URL, timeout: Int = 5000): Int {
        val o = json.parseToJsonElement(call(req("/proxies/${enc(name)}/delay?url=${enc(url)}&timeout=$timeout").build())).jsonObject
        return o["delay"].toString().toIntOrNull() ?: 0
    }
    suspend fun groupDelay(group: String, url: String = TEST_URL, timeout: Int = 5000): Map<String, Int> {
        val o = json.parseToJsonElement(call(req("/group/${enc(group)}/delay?url=${enc(url)}&timeout=$timeout").build())).jsonObject
        return o.mapValues { it.value.toString().toIntOrNull() ?: 0 }
    }
    suspend fun patchMode(mode: String) {
        call(req("/configs").patch(buildJsonObject { put("mode", mode) }.toString().toRequestBody(JSON)).build())
    }
    suspend fun reload(path: String) {
        call(req("/configs?force=true").put(buildJsonObject { put("path", path) }.toString().toRequestBody(JSON)).build())
    }
    suspend fun closeAll() {
        call(req("/connections").delete().build())
    }
    suspend fun closeConn(id: String) {
        call(req("/connections/${enc(id)}").delete().build())
    }
    suspend fun rules(): JsonObject = json.parseToJsonElement(call(req("/rules").build())).jsonObject
    suspend fun connections(): JsonObject = json.parseToJsonElement(call(req("/connections").build())).jsonObject

    /** 每秒一次的实时流量 (上传, 下载) 字节/秒 */
    fun traffic(): Flow<Pair<Long, Long>> = callbackFlow {
        val ws = http.newWebSocket(Request.Builder().url("ws://127.0.0.1:$port/traffic?token=${enc(secret)}").build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val o = json.parseToJsonElement(text).jsonObject
                    trySend((o["up"].toString().toLongOrNull() ?: 0L) to (o["down"].toString().toLongOrNull() ?: 0L))
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close(t) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { close() }
        })
        awaitClose { ws.cancel() }
    }

    companion object {
        val JSON = "application/json".toMediaType()
        const val TEST_URL = "https://www.gstatic.com/generate_204"
    }
}
