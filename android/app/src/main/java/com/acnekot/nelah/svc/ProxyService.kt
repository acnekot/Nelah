package com.acnekot.nelah.svc

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.acnekot.nelah.core.CoreManager
import com.acnekot.nelah.core.Phase
import com.acnekot.nelah.core.Profiles
import com.acnekot.nelah.core.RuntimeConfig
import com.acnekot.nelah.core.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetAddress

/** 前台服务：VPN 模式建虚拟网卡交给内核；Root 模式只托管内核进程 */
class ProxyService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tun: ParcelFileDescriptor? = null
    private var ticker: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifier.channels(this)
        when (intent?.action) {
            ACTION_STOP -> { scope.launch { shutdown() }; return START_NOT_STICKY }
            else -> {
                foreground("正在启动…", "")
                scope.launch { boot() }
            }
        }
        return START_STICKY
    }

    private fun foreground(title: String, text: String) {
        val n = Notifier.service(this, title, text)
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notifier.ID_SERVICE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(Notifier.ID_SERVICE, n)
    }

    private suspend fun boot() {
        val s = SettingsStore.value
        tun?.close()
        tun = null
        val r = if (s.routeMode == "root") {
            CoreManager.start("root")
        } else {
            val fd = runCatching { establish() }.getOrElse { e -> return fail("建立 VPN 失败：${e.message}") }
            tun = fd
            CoreManager.start("vpn", fd.fd)
        }
        r.onSuccess { running.value = true; startTicker() }.onFailure { fail(it.message ?: "启动失败") }
    }

    private fun fail(msg: String) {
        running.value = false
        lastError.value = msg
        tun?.close()
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        Notifier.cancelIsland(this)
        stopSelf()
    }

    /** 建立系统 VPN：自身应用和用户指定的应用不走 VPN（内核自己的连接也就不会绕回来） */
    private fun establish(): ParcelFileDescriptor {
        val s = SettingsStore.value
        val b = Builder().setSession("Nelah").setMtu(s.mtu).setBlocking(false)
        b.addAddress(RuntimeConfig.VPN_ADDR4.substringBefore('/'), 30)
        if (s.dnsHijack) b.addDnsServer(RuntimeConfig.VPN_DNS4)
        if (s.bypassPrivate) {
            if (Build.VERSION.SDK_INT >= 33) {
                b.addRoute("0.0.0.0", 0)
                RuntimeConfig.PRIVATE4.forEach { p -> b.excludeRoute(IpPrefix(InetAddress.getByName(p.substringBefore('/')), p.substringAfter('/').toInt())) }
            } else {
                PUBLIC4.forEach { p -> b.addRoute(p.substringBefore('/'), p.substringAfter('/').toInt()) }
            }
            b.addRoute(RuntimeConfig.VPN_DNS4, 32)
        } else {
            b.addRoute("0.0.0.0", 0)
        }
        if (s.ipv6) {
            b.addAddress(RuntimeConfig.VPN_ADDR6.substringBefore('/'), 126)
            b.addRoute("2000::", 3)
        }
        runCatching { b.addDisallowedApplication(packageName) }
        s.bypassApps.forEach { runCatching { b.addDisallowedApplication(it) } }
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        return b.establish() ?: throw IllegalStateException("没有 VPN 权限")
    }

    /** 每秒更新通知和超级岛 */
    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            val c = CoreManager.controller ?: return@launch
            var node = "已连接"
            launch {
                while (isActive) {
                    runCatching {
                        val px = c.proxies()
                        node = currentNode(px) ?: node
                    }
                    delay(5000)
                }
            }
            c.traffic().catch { }.collect { (up, down) ->
                traffic.value = up to down
                val mode = mapOf("rule" to "规则", "global" to "全局", "direct" to "直连")[SettingsStore.value.mode] ?: "规则"
                val route = if (CoreManager.state.value.route == "root") "Root TUN" else "VPN"
                foreground("$node · $mode", "↑ ${Notifier.speed(up)}   ↓ ${Notifier.speed(down)} · $route · ${Profiles.current()?.name ?: "无订阅"}")
                if (SettingsStore.value.island) Notifier.island(this@ProxyService, node, "$mode · $route", up, down) else Notifier.cancelIsland(this@ProxyService)
            }
        }
    }

    private suspend fun shutdown() {
        ticker?.cancel()
        CoreManager.stop()
        tun?.close()
        tun = null
        running.value = false
        traffic.value = 0L to 0L
        Notifier.cancelIsland(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        // 别的 VPN 抢走了，或者用户在系统设置里断开
        scope.launch { shutdown() }
    }

    override fun onDestroy() {
        ticker?.cancel()
        if (CoreManager.state.value.phase == Phase.Running) scope.launch { CoreManager.stop() }
        tun?.close()
        running.value = false
        Notifier.cancelIsland(this)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.acnekot.nelah.START"
        const val ACTION_STOP = "com.acnekot.nelah.STOP"
        val running = MutableStateFlow(false)
        val traffic = MutableStateFlow(0L to 0L)
        val lastError = MutableStateFlow<String?>(null)
        val trafficState: StateFlow<Pair<Long, Long>> get() = traffic

        /** 去掉私有地址后的公网路由（Android 13 以下没有 excludeRoute） */
        val PUBLIC4 = "1.0.0.0/8,2.0.0.0/7,4.0.0.0/6,8.0.0.0/7,11.0.0.0/8,12.0.0.0/6,16.0.0.0/4,32.0.0.0/3,64.0.0.0/3,96.0.0.0/6,100.0.0.0/10,100.128.0.0/9,101.0.0.0/8,102.0.0.0/7,104.0.0.0/5,112.0.0.0/5,120.0.0.0/6,124.0.0.0/7,126.0.0.0/8,128.0.0.0/3,160.0.0.0/5,168.0.0.0/8,169.0.0.0/9,169.128.0.0/10,169.192.0.0/11,169.224.0.0/12,169.240.0.0/13,169.248.0.0/14,169.252.0.0/15,169.255.0.0/16,170.0.0.0/7,172.0.0.0/12,172.32.0.0/11,172.64.0.0/10,172.128.0.0/9,173.0.0.0/8,174.0.0.0/7,176.0.0.0/4,192.0.0.0/9,192.128.0.0/11,192.160.0.0/13,192.169.0.0/16,192.170.0.0/15,192.172.0.0/14,192.176.0.0/12,192.192.0.0/10,193.0.0.0/8,194.0.0.0/7,196.0.0.0/6,200.0.0.0/5,208.0.0.0/4".split(',')

        /** 主代理组最终选中的节点 */
        fun currentNode(px: kotlinx.serialization.json.JsonObject): String? {
            fun str(o: kotlinx.serialization.json.JsonElement?, k: String) = (o as? kotlinx.serialization.json.JsonObject)?.get(k)?.toString()?.trim('"')
            val groups = (px["GLOBAL"] as? kotlinx.serialization.json.JsonObject)?.get("all")?.let { it as? kotlinx.serialization.json.JsonArray }?.map { it.toString().trim('"') } ?: px.keys.toList()
            val main = groups.firstOrNull { str(px[it], "type") == "Selector" && it != "GLOBAL" } ?: return null
            var cur = main
            val seen = HashSet<String>()
            while (seen.add(cur)) {
                val now = str(px[cur], "now") ?: break
                cur = now
            }
            return cur
        }

        fun start(ctx: Context) {
            lastError.value = null
            ctx.startForegroundService(Intent(ctx, ProxyService::class.java).setAction(ACTION_START))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, ProxyService::class.java).setAction(ACTION_STOP))
        }
    }
}
