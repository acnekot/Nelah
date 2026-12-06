package com.acnekot.nelah.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.acnekot.nelah.core.CoreManager
import com.acnekot.nelah.core.Phase
import com.acnekot.nelah.core.Profiles
import com.acnekot.nelah.core.SettingsStore
import com.acnekot.nelah.svc.ProxyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class Node(val name: String, val type: String, val delay: Int?, val udp: Boolean)
data class Group(val name: String, val type: String, val now: String?, val all: List<String>)
data class IpInfo(val ip: String, val cc: String, val place: String, val isp: String)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    /** 0 首页 1 代理 2 订阅 3 设置 —— 进程活着时一直保留，点超级岛回来还是原来的页 */
    val tab = MutableStateFlow(0)
    val groups = MutableStateFlow<List<Group>>(emptyList())
    val nodes = MutableStateFlow<Map<String, Node>>(emptyMap())
    val testing = MutableStateFlow<Set<String>>(emptySet())
    val ip = MutableStateFlow<IpInfo?>(null)
    val toast = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val folded = MutableStateFlow<Set<String>>(emptySet())
    private var poll: Job? = null

    init {
        viewModelScope.launch {
            CoreManager.state.collect { st ->
                if (st.phase == Phase.Running) startPoll() else { poll?.cancel(); groups.value = emptyList(); ip.value = null }
            }
        }
        viewModelScope.launch { ProxyService.lastError.collect { if (it != null) toast.value = it } }
    }

    private fun startPoll() {
        poll?.cancel()
        poll = viewModelScope.launch {
            delay(600)
            refreshIp()
            while (isActive) {
                refreshProxies()
                delay(3000)
            }
        }
    }

    suspend fun refreshProxies() {
        val c = CoreManager.controller ?: return
        val px = runCatching { c.proxies() }.getOrNull() ?: return
        fun s(o: JsonObject, k: String) = o[k]?.toString()?.trim('"')
        val order = (px["GLOBAL"] as? JsonObject)?.get("all")?.let { it as? JsonArray }?.map { it.toString().trim('"') } ?: emptyList()
        val gs = mutableListOf<Group>()
        val ns = mutableMapOf<String, Node>()
        for ((name, v) in px) {
            val o = v.jsonObject
            val type = s(o, "type") ?: ""
            val all = (o["all"] as? JsonArray)?.map { it.toString().trim('"') }
            if (all != null) {
                if (name != "GLOBAL") gs += Group(name, type, s(o, "now"), all)
            }
            val hist = (o["history"] as? JsonArray)?.lastOrNull()?.jsonObject
            ns[name] = Node(name, type, hist?.get("delay")?.toString()?.toIntOrNull(), o["udp"]?.toString() == "true")
        }
        gs.sortBy { order.indexOf(it.name).let { i -> if (i < 0) 999 else i } }
        groups.value = gs
        nodes.value = ns
    }

    fun select(group: String, name: String) = viewModelScope.launch {
        val c = CoreManager.controller ?: return@launch
        runCatching { c.select(group, name) }.onFailure { toast.value = "切换失败：${it.message}" }.onSuccess { toast.value = "已切到 $name" }
        refreshProxies()
        refreshIp()
    }

    fun testGroup(g: Group) = viewModelScope.launch {
        val c = CoreManager.controller ?: return@launch
        testing.value = testing.value + g.name
        runCatching { c.groupDelay(g.name) }
        testing.value = testing.value - g.name
        refreshProxies()
    }

    fun testNode(n: String) = viewModelScope.launch {
        val c = CoreManager.controller ?: return@launch
        testing.value = testing.value + n
        runCatching { c.delay(n) }
        testing.value = testing.value - n
        refreshProxies()
    }

    /** 主代理组最终选中的节点 */
    fun currentNode(): String? {
        val g = groups.value.firstOrNull { it.type == "Selector" } ?: return null
        var cur = g.now ?: return null
        val seen = HashSet<String>()
        while (seen.add(cur)) cur = groups.value.firstOrNull { it.name == cur }?.now ?: break
        return cur
    }

    fun refreshIp() = viewModelScope.launch {
        val port = SettingsStore.value.mixedPort
        ip.value = withContext(Dispatchers.IO) {
            runCatching {
                val cl = OkHttpClient.Builder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))).callTimeout(8, TimeUnit.SECONDS).build()
                cl.newCall(Request.Builder().url("https://ipwho.is/").header("User-Agent", "Nelah").build()).execute().use { r ->
                    val o = Json.parseToJsonElement(r.body!!.string()).jsonObject
                    fun s(k: String) = o[k]?.toString()?.trim('"') ?: ""
                    val conn = o["connection"] as? JsonObject
                    IpInfo(s("ip"), s("country_code"), listOf(s("country"), s("region"), s("city")).filter { it.isNotBlank() }.distinct().joinToString(" · "), conn?.get("isp")?.toString()?.trim('"') ?: "")
                }
            }.getOrNull()
        }
    }

    fun setMode(m: String) = viewModelScope.launch {
        SettingsStore.update { it.copy(mode = m) }
        CoreManager.controller?.let { c -> runCatching { c.patchMode(m) } }
        refreshProxies()
    }

    /** 改了需要重建 VPN / 重启内核的设置 */
    fun applyNetwork(f: (com.acnekot.nelah.core.Settings) -> com.acnekot.nelah.core.Settings) {
        val before = SettingsStore.value
        val after = SettingsStore.update(f)
        if (before != after && ProxyService.running.value) {
            toast.value = "正在重新连接…"
            ProxyService.start(getApplication())
        }
    }

    fun addProfile(url: String, name: String?) = viewModelScope.launch {
        busy.value = true
        runCatching { Profiles.addRemote(url, name, proxyPort()) }
            .onSuccess { toast.value = "已添加「${it.name}」"; reloadCore() }
            .onFailure { toast.value = it.message }
        busy.value = false
    }

    fun importProfile(name: String, text: String) {
        runCatching { Profiles.addLocal(name, text) }.onSuccess { toast.value = "已导入「${it.name}」"; reloadCore() }.onFailure { toast.value = it.message }
    }

    fun updateProfile(id: String) = viewModelScope.launch {
        busy.value = true
        runCatching { Profiles.update(id, proxyPort()) }.onSuccess { toast.value = "已更新「${it.name}」"; if (Profiles.state.value.current == id) reloadCore() }.onFailure { toast.value = "更新失败：${it.message}" }
        busy.value = false
    }

    fun useProfile(id: String) {
        Profiles.select(id)
        reloadCore()
    }

    fun deleteProfile(id: String) {
        val cur = Profiles.state.value.current == id
        Profiles.delete(id)
        if (cur) reloadCore()
    }

    private fun reloadCore() = viewModelScope.launch {
        CoreManager.reload().onFailure { toast.value = "内核没有接受新配置：${it.message}" }
        refreshProxies()
    }

    private fun proxyPort() = if (CoreManager.state.value.phase == Phase.Running) SettingsStore.value.mixedPort else null
}
