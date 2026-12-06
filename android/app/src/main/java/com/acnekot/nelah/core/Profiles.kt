package com.acnekot.nelah.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
data class Usage(val upload: Long = 0, val download: Long = 0, val total: Long = 0, val expire: Long = 0)

@Serializable
data class Profile(
    val id: String,
    val name: String,
    val url: String? = null,
    val updated: Long = 0,
    val intervalHours: Int = 12,
    val usage: Usage? = null,
    val lastError: String? = null,
)

@Serializable
data class ProfileStore(val items: List<Profile> = emptyList(), val current: String? = null)

object Profiles {
    const val UA = "clash.meta/v1.19.34 mihomo Nelah-Android"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private lateinit var dir: File
    private lateinit var storeFile: File
    private val flow = MutableStateFlow(ProfileStore())
    val state: StateFlow<ProfileStore> get() = flow

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "profiles").apply { mkdirs() }
        storeFile = File(ctx.filesDir, "profiles.json")
        flow.value = runCatching { json.decodeFromString<ProfileStore>(storeFile.readText()) }.getOrDefault(ProfileStore())
    }

    private fun save(s: ProfileStore) {
        flow.value = s
        val tmp = File(storeFile.parentFile, "profiles.json.tmp")
        tmp.writeText(json.encodeToString(ProfileStore.serializer(), s))
        tmp.renameTo(storeFile)
    }

    fun file(id: String) = File(dir, "$id.yaml")
    fun current(): Profile? = flow.value.let { s -> s.items.find { it.id == s.current } }
    fun currentText(): String? = current()?.let { runCatching { file(it.id).readText() }.getOrNull() }

    fun select(id: String) = save(flow.value.copy(current = id))
    fun delete(id: String) {
        file(id).delete()
        val s = flow.value
        val items = s.items.filter { it.id != id }
        save(ProfileStore(items, if (s.current == id) items.firstOrNull()?.id else s.current))
    }
    fun rename(id: String, name: String) = save(flow.value.copy(items = flow.value.items.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }) else it }))

    /** 检查是不是 Clash/mihomo 配置；Base64 节点列表给出明确提示 */
    fun validate(text: String) {
        val t = text.trim().removePrefix("﻿")
        if (t.isEmpty()) throw IllegalArgumentException("内容是空的")
        if (!t.contains('\n') && Regex("^[A-Za-z0-9+/=_-]{40,}$").matches(t)) throw IllegalArgumentException("这是 Base64 节点列表，不是 Clash 配置。请在机场后台复制「Clash / Mihomo」订阅链接")
        val v = runCatching { Load(LoadSettings.builder().build()).loadFromString(t) }.getOrElse { throw IllegalArgumentException("不是合法的 YAML：${it.message?.lineSequence()?.firstOrNull()}") }
        val m = v as? Map<*, *> ?: throw IllegalArgumentException("配置内容不是键值格式")
        if (m["proxies"] == null && m["proxy-providers"] == null && m["proxy-groups"] == null) throw IllegalArgumentException("配置里没有节点（proxies / proxy-providers）")
    }

    fun parseUserinfo(h: String?): Usage? {
        if (h.isNullOrBlank()) return null
        val m = h.split(';').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().lowercase() to (it[1].trim().toDoubleOrNull()?.toLong() ?: 0L) } }.toMap()
        if (m.isEmpty()) return null
        return Usage(m["upload"] ?: 0, m["download"] ?: 0, m["total"] ?: 0, m["expire"] ?: 0)
    }

    fun parseFilename(cd: String?): String? {
        if (cd.isNullOrBlank()) return null
        Regex("filename\\*=(?:UTF-8|utf-8)''([^;]+)").find(cd)?.let { return URLDecoder.decode(it.groupValues[1], "UTF-8").substringBeforeLast('.') }
        Regex("filename=\"?([^\";]+)\"?").find(cd)?.let { return it.groupValues[1].substringBeforeLast('.') }
        return null
    }

    /** 下载订阅：先直连，失败了经本机代理再试（核心在跑的时候） */
    private fun fetch(url: String, proxyPort: Int?): Triple<String, Usage?, Pair<String?, Int?>> {
        fun client(p: Int?) = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .apply { if (p != null) proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", p))) }.build()
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        val attempts = listOfNotNull(null to true, proxyPort?.let { it to true })
        var last: Exception? = null
        for ((p, _) in attempts) {
            try {
                client(p).newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IllegalStateException("订阅服务器返回 ${r.code}")
                    val body = r.body?.string() ?: ""
                    val interval = r.header("profile-update-interval")?.trim()?.toDoubleOrNull()?.toInt()
                    return Triple(body, parseUserinfo(r.header("subscription-userinfo")), parseFilename(r.header("content-disposition")) to interval)
                }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("下载失败")
    }

    suspend fun addRemote(url: String, name: String?, proxyPort: Int?): Profile = withContext(Dispatchers.IO) {
        val u = url.trim()
        if (!u.startsWith("http://") && !u.startsWith("https://")) throw IllegalArgumentException("订阅链接要以 http:// 或 https:// 开头")
        val (text, usage, meta) = fetch(u, proxyPort)
        validate(text)
        val id = UUID.randomUUID().toString().take(8)
        file(id).writeText(text)
        val p = Profile(id, name?.takeIf { it.isNotBlank() } ?: meta.first ?: android.net.Uri.parse(u).host ?: "订阅", u, System.currentTimeMillis() / 1000, meta.second ?: 12, usage)
        val s = flow.value
        save(ProfileStore(s.items + p, s.current ?: id))
        p
    }

    fun addLocal(name: String, text: String): Profile {
        validate(text)
        val id = UUID.randomUUID().toString().take(8)
        file(id).writeText(text)
        val p = Profile(id, name.ifBlank { "本地配置" }, null, System.currentTimeMillis() / 1000, 0, null)
        val s = flow.value
        save(ProfileStore(s.items + p, s.current ?: id))
        return p
    }

    suspend fun update(id: String, proxyPort: Int?): Profile = withContext(Dispatchers.IO) {
        val p = flow.value.items.find { it.id == id } ?: throw IllegalArgumentException("找不到这个订阅")
        val url = p.url ?: throw IllegalArgumentException("本地配置不能更新")
        val next = try {
            val (text, usage, meta) = fetch(url, proxyPort)
            validate(text)
            file(id).writeText(text)
            p.copy(updated = System.currentTimeMillis() / 1000, usage = usage ?: p.usage, intervalHours = meta.second ?: p.intervalHours, lastError = null)
        } catch (e: Exception) {
            val failed = p.copy(lastError = e.message)
            save(flow.value.copy(items = flow.value.items.map { if (it.id == id) failed else it }))
            throw e
        }
        save(flow.value.copy(items = flow.value.items.map { if (it.id == id) next else it }))
        next
    }

    /** 到了更新时间的订阅 */
    fun due(): List<Profile> {
        val now = System.currentTimeMillis() / 1000
        return flow.value.items.filter { it.url != null && it.intervalHours > 0 && now - it.updated >= it.intervalHours * 3600L }
    }
}
