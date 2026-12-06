package com.acnekot.nelah

import com.acnekot.nelah.core.Profiles
import com.acnekot.nelah.core.RuntimeConfig
import com.acnekot.nelah.core.Settings
import com.acnekot.nelah.ui.flagOf
import com.acnekot.nelah.ui.maskIp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

class LogicTest {
    private val src = """
        port: 7890
        socks-port: 7891
        external-controller: 0.0.0.0:9090
        proxies:
          - {name: "🇭🇰 香港 01", type: ss, server: a, port: 1, cipher: aes-128-gcm, password: x}
        proxy-groups:
          - {name: 节点选择, type: select, proxies: ["🇭🇰 香港 01"]}
        tun: {enable: false, device: utun9}
        rules:
          - MATCH,节点选择
    """.trimIndent()

    @Suppress("UNCHECKED_CAST")
    private fun load(y: String) = Load(LoadSettings.builder().build()).loadFromString(y) as Map<String, Any?>

    @Test
    fun vpnModeUsesFd() {
        val m = load(RuntimeConfig.build(src, Settings(), 9999, "sec", "vpn"))
        assertFalse(m.containsKey("port"))
        assertFalse(m.containsKey("socks-port"))
        assertEquals("127.0.0.1:9999", m["external-controller"])
        assertEquals("sec", m["secret"])
        val tun = m["tun"] as Map<*, *>
        assertEquals(true, tun["enable"])
        assertEquals(3, tun["file-descriptor"])
        assertFalse(tun.containsKey("device"))
        assertFalse(tun.containsKey("auto-route"))
        assertEquals(listOf("172.19.0.1/30"), tun["inet4-address"])
        assertEquals(listOf("any:53", "tcp://any:53"), tun["dns-hijack"])
        assertEquals("off", m["find-process-mode"])
        assertEquals(true, (m["dns"] as Map<*, *>)["enable"])
    }

    @Test
    fun rootModeOptions() {
        val s = Settings(routeMode = "root", tunName = "nelah0", strictRoute = true, autoRedirect = true, ipv6 = true, bypassApps = setOf("com.b", "com.a"), dnsHijack = false)
        val tun = load(RuntimeConfig.build(src, s, 1, "s", "root"))["tun"] as Map<*, *>
        assertEquals("nelah0", tun["device"])
        assertEquals(true, tun["auto-route"])
        assertEquals(true, tun["strict-route"])
        assertEquals(true, tun["auto-redirect"])
        assertFalse(tun.containsKey("file-descriptor"))
        assertTrue((tun["route-exclude-address"] as List<*>).contains("fc00::/7"))
        assertEquals(listOf("com.a", "com.b"), tun["exclude-package"])
        assertEquals(emptyList<String>(), tun["dns-hijack"])
        // 自动路由关掉时，严格路由和重定向也不开
        val off = load(RuntimeConfig.build(src, s.copy(autoRoute = false), 1, "s", "root"))["tun"] as Map<*, *>
        assertEquals(false, off["strict-route"])
        assertEquals(false, off["auto-redirect"])
    }

    @Test
    fun emptyProfile() {
        val m = load(RuntimeConfig.build(null, Settings(), 1, "s", "vpn"))
        assertEquals(listOf("MATCH,DIRECT"), m["rules"])
    }

    @Test
    fun subscriptionHeaders() {
        val u = Profiles.parseUserinfo("upload=1073741824; download=2147483648; total=107374182400; expire=1798761600")!!
        assertEquals(3221225472L, u.upload + u.download)
        assertEquals(1798761600L, u.expire)
        assertEquals("测试机场", Profiles.parseFilename("attachment; filename*=UTF-8''%E6%B5%8B%E8%AF%95%E6%9C%BA%E5%9C%BA.yaml"))
        assertEquals("abc", Profiles.parseFilename("attachment; filename=\"abc.yaml\""))
    }

    @Test
    fun validateRejectsBase64() {
        val e = runCatching { Profiles.validate("c3M6Ly9ZV1Z6TFRFeU9DMW5ZMjA2ZUFAMS4xLjEuMToxI2EKdm1lc3M6Ly9hYmM=") }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("Base64"))
        Profiles.validate(src)
    }

    @Test
    fun flagsAndMask() {
        assertEquals("🇭🇰", flagOf("🇭🇰 香港 01"))
        assertEquals("🇹🇼", flagOf("台湾 HiNet | 专线"))
        assertEquals("🇯🇵", flagOf("JP-02 东京"))
        assertEquals("", flagOf("Direct"))
        assertEquals("61.228.***.18", maskIp("61.228.12.18"))
    }
}
