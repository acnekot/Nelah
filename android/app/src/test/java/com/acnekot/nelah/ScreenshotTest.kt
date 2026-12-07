package com.acnekot.nelah

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.acnekot.nelah.core.CoreManager
import com.acnekot.nelah.core.CoreState
import com.acnekot.nelah.core.Phase
import com.acnekot.nelah.svc.ProxyService
import com.acnekot.nelah.ui.App
import com.acnekot.nelah.ui.Group
import com.acnekot.nelah.ui.IpInfo
import com.acnekot.nelah.ui.MainViewModel
import com.acnekot.nelah.ui.NelahTheme
import com.acnekot.nelah.ui.Node
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()

    private fun vm(running: Boolean): MainViewModel {
        val vm = MainViewModel(ApplicationProvider.getApplicationContext())
        if (running) {
            @Suppress("UNCHECKED_CAST")
            (CoreManager.state as kotlinx.coroutines.flow.MutableStateFlow<CoreState>).value = CoreState(Phase.Running, "vpn")
            ProxyService.running.value = true
            ProxyService.traffic.value = 12_288L to 1_258_291L
            vm.groups.value = listOf(
                Group("神の节点", "Selector", "台湾 HiNet | 专线", listOf("台湾 HiNet | 专线", "🇭🇰 香港 01", "🇯🇵 日本 东京 02", "🇸🇬 新加坡 03", "美国 洛杉矶 04")),
                Group("自动选择", "URLTest", "🇭🇰 香港 01", listOf("🇭🇰 香港 01", "🇯🇵 日本 东京 02", "🇸🇬 新加坡 03")),
            )
            vm.nodes.value = mapOf(
                "台湾 HiNet | 专线" to Node("台湾 HiNet | 专线", "Vless", 86, true),
                "🇭🇰 香港 01" to Node("🇭🇰 香港 01", "Shadowsocks", 142, true),
                "🇯🇵 日本 东京 02" to Node("🇯🇵 日本 东京 02", "Trojan", 388, false),
                "🇸🇬 新加坡 03" to Node("🇸🇬 新加坡 03", "Hysteria2", 0, true),
                "美国 洛杉矶 04" to Node("美国 洛杉矶 04", "Vmess", null, false),
            )
            vm.ip.value = IpInfo("61.228.12.18", "TW", "Taiwan · Taipei", "HiNet")
            fun cn(id: String, host: String, app: String, rule: String, payload: String, chains: List<String>, d: Long) =
                com.acnekot.nelah.ui.Conn(id, "TCP", host, "443", app, rule, payload, chains, d / 9, d * 30, d / 20, d, System.currentTimeMillis() - id.toLong() * 37000)
            vm.conns.value = listOf(
                cn("1", "rr1---sn.googlevideo.com", "YouTube", "GeoSite", "youtube", listOf("台湾 HiNet | 专线", "神の节点"), 2_400_000),
                cn("2", "cdn.steamstatic.com", "Steam", "Match", "", listOf("🇭🇰 香港 01", "自动选择", "神の节点"), 1_100_000),
                cn("3", "api.telegram.org", "Telegram", "GeoSite", "telegram", listOf("台湾 HiNet | 专线", "神の节点"), 180_000),
                cn("4", "github.com", "Chrome", "DomainSuffix", "github.com", listOf("🇯🇵 日本 东京 02", "神の节点"), 90_000),
                cn("5", "mi.com", "小米商城", "GeoSite", "cn", listOf("DIRECT"), 60_000),
                cn("6", "www.bilibili.com", "哔哩哔哩", "GeoSite", "cn", listOf("DIRECT"), 820_000),
                cn("7", "ads.example.com", "Chrome", "GeoSite", "category-ads", listOf("REJECT"), 0),
            )
        }
        return vm
    }

    private fun shot(tab: Int, running: Boolean, name: String, light: Boolean = false) {
        val vm = vm(running)
        vm.tab.value = tab
        rule.setContent { NelahTheme(!light) { App(vm, {}, {}, {}) } }
        rule.mainClock.advanceTimeBy(1500)
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test fun homeRunning() = shot(0, true, "home_running")
    @Test fun proxies() = shot(1, true, "proxies")
    @Test fun topology() = shot(2, true, "topology")
    @Test fun profilesEmpty() = shot(3, false, "profiles_empty")
    @Test fun settings() = shot(4, false, "settings")
    @Test fun homeLight() = shot(0, true, "home_light", light = true)
}
