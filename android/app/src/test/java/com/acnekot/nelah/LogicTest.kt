package com.acnekot.nelah

import com.acnekot.nelah.core.Profiles
import com.acnekot.nelah.core.RuntimeConfig
import com.acnekot.nelah.core.Settings
import com.acnekot.nelah.ui.flagOf
import com.acnekot.nelah.ui.maskIp
import com.acnekot.nelah.ui.buildTopo
import com.acnekot.nelah.ui.interpTopo
import com.acnekot.nelah.ui.layoutTopo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
    private fun load(y: String) = com.acnekot.nelah.core.Yaml.load(y) as Map<String, Any?>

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

    /** 回归：长订阅里 emoji 落在 1024 字符缓冲边界时，旧写法会越界（手机上显示「不是合法的 YAML：null」） */
    @Test
    fun bigEmojiSubscription() {
        val flags = listOf("🇭🇰", "🇯🇵", "", "😀", "𝕏", "🇸🇬")
        val rnd = java.util.Random(1)
        repeat(30) { round ->
            val n = 10 + rnd.nextInt(3000)
            val sb = StringBuilder("proxies:\n")
            for (i in 0 until n) sb.append("  - {name: '${flags[rnd.nextInt(flags.size)]}节点$i', type: ss, server: a.com, port: 1, cipher: aes-128-gcm, password: x}\n")
            sb.append("proxy-groups:\n  - {name: 选择, type: select, proxies: ['${flags[0]}节点0']}\nrules:\n  - MATCH,选择\n")
            val text = sb.toString()
            Profiles.validate(text)
            val m = load(RuntimeConfig.build(text, Settings(), 9999, "s", "vpn"))
            assertEquals("round $round", n, (m["proxies"] as List<*>).size)
        }
    }

    @Test
    fun topologyGroupsAndLinks() {
        fun c(id: String, app: String, rule: String, chains: List<String>, sp: Long) = com.acnekot.nelah.ui.Conn(id, "TCP", "h$id", "443", app, rule, "", chains, 0, 0, 0, sp, 0)
        val conns = listOf(c("1", "Chrome", "Match", listOf("HK 01", "节点选择"), 100), c("2", "Chrome", "Match", listOf("HK 01", "节点选择"), 50), c("3", "", "GeoIP", listOf("DIRECT"), 10))
        val (cols, links) = com.acnekot.nelah.ui.buildTopo(conns, "speed")
        assertEquals(4, cols.size)
        assertEquals(listOf("0\u0000Chrome", "0\u0000未知应用"), cols[0])
        assertEquals(152.0, links["0\u0000Chrome" to "1\u0000Match"]!!, 0.01)
        assertTrue(cols[3].contains("3\u0000DIRECT"))
        // 列太多时合并成「其他」
        val many = (1..20).map { c("$it", "", "R$it", listOf("DIRECT"), it.toLong()) }
        val (c2, _) = com.acnekot.nelah.ui.buildTopo(many, "count")
        assertEquals(3, c2.size)
        assertEquals(7, c2[0].size)
        assertTrue(c2[0].last().endsWith("其他 14 项"))
    }

    @Test
    fun topologyTween() {
        fun c(id: String, rule: String, out: String, sp: Long) = com.acnekot.nelah.ui.Conn(id, "TCP", "h", "443", "", rule, "", listOf(out, "G"), 0, 0, 0, sp, 0)
        fun lay(cs: List<com.acnekot.nelah.ui.Conn>) = buildTopo(cs, "speed").let { (cols, links) -> layoutTopo(cols, links, 300f, 10f, 6f, 30f, 10f, 320f, 3f) }
        val a = lay(listOf(c("1", "Match", "HK", 100), c("2", "GeoIP", "DIRECT", 10)))
        val b = lay(listOf(c("1", "Match", "HK", 10), c("3", "DomainSuffix", "JP", 100)))
        val start = interpTopo(a, b, 0f)
        val end = interpTopo(a, b, 1f)
        val mk = "0\u0000Match"
        assertEquals(a.nodes.first { it.key == mk }.y, start.nodes.first { it.key == mk }.y, 0.01f)
        assertEquals(b.nodes.first { it.key == mk }.y, end.nodes.first { it.key == mk }.y, 0.01f)
        // 新出现的从 0 高度长出来，消失的在补间里还在、正在淡出
        assertEquals(0f, start.nodes.first { it.key == "0\u0000DomainSuffix" }.h, 0.01f)
        val mid = interpTopo(a, b, 0.5f)
        assertTrue(mid.nodes.any { it.key == "0\u0000GeoIP" && it.alpha in 0.4f..0.6f })
        assertFalse(end.nodes.any { it.key == "0\u0000GeoIP" })
    }
}
