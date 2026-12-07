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

/** 一条活动连接；速度由两次轮询的字节数差算出来 */
data class Conn(
    val id: String, val network: String, val host: String, val port: String, val app: String,
    val rule: String, val payload: String, val chains: List<String>,
    val up: Long, val down: Long, val upSpeed: Long, val downSpeed: Long, val start: Long,
) {
    /** 规则那一列显示的名字 */
    val ruleLabel get() = if (payload.isBlank()) rule else "$rule: $payload"
    /** 最终出站（chains 第一个是实际节点，最后一个是最先进入的代理组） */
    val outbound get() = chains.firstOrNull() ?: "DIRECT"
    val group get() = if (chains.size > 1) chains.last() else outbound
}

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
    val conns = MutableStateFlow<List<Conn>>(emptyList())
    /** MATCH 规则指向的代理组（和桌面版一样，用它当「主代理组」） */
    val matchTarget = MutableStateFlow<String?>(null)
    private var lastBytes = mapOf<String, Pair<Long, Long>>()
    private var lastAt = 0L
    private val appNames = HashMap<Int, String>()
    private var poll: Job? = null

    init {
        viewModelScope.launch {
            CoreManager.state.collect { st ->
                if (st.phase == Phase.Running) startPoll() else { poll?.cancel(); groups.value = emptyList(); ip.value = null; conns.value = emptyList() }
            }
        }
        viewModelScope.launch { ProxyService.lastError.collect { if (it != null) toast.value = it } }
    }

    private fun startPoll() {
        poll?.cancel()
        poll = viewModelScope.launch {
            delay(600)
            refreshIp()
            refreshMatch()
            var tick = 0
            while (isActive) {
                // 代理每 3 秒刷新一次；在「连接」页时连接每秒刷新
                if (tick % 3 == 0) refreshProxies()
                if (tab.value == 2) refreshConns()
                tick++
                delay(1000)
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

    private suspend fun refreshMatch() {
        val c = CoreManager.controller ?: return
        matchTarget.value = runCatching {
            val arr = c.rules()["rules"] as? JsonArray
            arr?.map { it.jsonObject }?.lastOrNull { it["type"]?.toString()?.trim('"').equals("Match", true) }?.get("proxy")?.toString()?.trim('"')
        }.getOrNull()
    }

    /** 主代理组：MATCH 规则指向的手动选择组，没有就用第一个手动选择组 */
    fun mainGroup(gs: List<Group> = groups.value): Group? =
        gs.firstOrNull { it.name == matchTarget.value && it.type == "Selector" } ?: gs.firstOrNull { it.type == "Selector" }

    private fun appName(uid: Int): String = appNames.getOrPut(uid) {
        val pm = getApplication<Application>().packageManager
        val pkg = pm.getPackagesForUid(uid)?.firstOrNull() ?: return@getOrPut if (uid > 0) "uid $uid" else ""
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    }

    suspend fun refreshConns() {
        val c = CoreManager.controller ?: return
        val o = runCatching { c.connections() }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        val dt = if (lastAt == 0L) 1.0 else ((now - lastAt) / 1000.0).coerceAtLeast(0.2)
        fun s(e: JsonObject?, k: String) = e?.get(k)?.toString()?.trim('"') ?: ""
        val list = (o["connections"] as? JsonArray)?.mapNotNull { el ->
            val x = el as? JsonObject ?: return@mapNotNull null
            val m = x["metadata"] as? JsonObject
            val id = s(x, "id")
            val up = s(x, "upload").toLongOrNull() ?: 0
            val down = s(x, "download").toLongOrNull() ?: 0
            val prev = lastBytes[id]
            val uid = s(m, "uid").toIntOrNull() ?: -1
            val proc = s(m, "process").ifBlank { if (uid >= 0) withContext(Dispatchers.Default) { appName(uid) } else "" }
            Conn(
                id, s(m, "network").uppercase(), s(m, "host").ifBlank { s(m, "destinationIP") }, s(m, "destinationPort"), proc,
                s(x, "rule"), s(x, "rulePayload"), (x["chains"] as? JsonArray)?.map { it.toString().trim('"') } ?: emptyList(),
                up, down, prev?.let { ((up - it.first) / dt).toLong().coerceAtLeast(0) } ?: 0, prev?.let { ((down - it.second) / dt).toLong().coerceAtLeast(0) } ?: 0,
                runCatching { java.time.OffsetDateTime.parse(s(x, "start")).toInstant().toEpochMilli() }.getOrDefault(now),
            )
        } ?: emptyList()
        lastBytes = list.associate { it.id to (it.up to it.down) }
        lastAt = now
        conns.value = list.sortedByDescending { it.downSpeed + it.upSpeed }
    }

    fun loadConns() = viewModelScope.launch { refreshConns() }

    fun closeConn(id: String?) = viewModelScope.launch {
        val c = CoreManager.controller ?: return@launch
        runCatching { if (id == null) c.closeAll() else c.closeConn(id) }.onSuccess { if (id == null) toast.value = "已断开全部连接" }
        refreshConns()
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
        val g = mainGroup() ?: return null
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
            .onFailure { toast.value = com.acnekot.nelah.core.Yaml.describe(it) }
        busy.value = false
    }

    fun importProfile(name: String, text: String) {
        runCatching { Profiles.addLocal(name, text) }.onSuccess { toast.value = "已导入「${it.name}」"; reloadCore() }.onFailure { toast.value = com.acnekot.nelah.core.Yaml.describe(it) }
    }

    fun updateProfile(id: String) = viewModelScope.launch {
        busy.value = true
        runCatching { Profiles.update(id, proxyPort()) }.onSuccess { toast.value = "已更新「${it.name}」"; if (Profiles.state.value.current == id) reloadCore() }.onFailure { toast.value = "更新失败：${com.acnekot.nelah.core.Yaml.describe(it)}" }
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
