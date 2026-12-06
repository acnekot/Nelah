package com.acnekot.nelah.core

import org.snakeyaml.engine.v2.api.Dump
import org.snakeyaml.engine.v2.api.DumpSettings
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.common.FlowStyle

/**
 * 订阅 + 客户端设置 → 交给内核的配置（和桌面版 runtime.rs 同一套规则）。
 * VPN 模式：tun 用 VpnService 给的 fd（子进程里固定是 3 号），路由由系统 VPN 负责。
 * Root 模式：内核自己建 TUN，按设置开 auto-route / strict-route / auto-redirect。
 */
object RuntimeConfig {
    const val TUN_FD = 3
    const val VPN_ADDR4 = "172.19.0.1/30"
    const val VPN_DNS4 = "172.19.0.2"
    const val VPN_ADDR6 = "fdfe:dcba:9876::1/126"
    val PRIVATE4 = listOf("10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.168.0.0/16", "224.0.0.0/4", "240.0.0.0/4")
    val PRIVATE6 = listOf("fc00::/7", "fe80::/10", "ff00::/8")

    private const val EMPTY = "proxies: []\nproxy-groups: []\n"

    @Suppress("UNCHECKED_CAST")
    fun build(profileYaml: String?, s: Settings, ctrlPort: Int, secret: String, routeMode: String): String {
        val loaded = Load(LoadSettings.builder().setAllowDuplicateKeys(true).setCodePointLimit(64 * 1024 * 1024).build()).loadFromString((profileYaml ?: EMPTY).removePrefix("﻿"))
        val root = (loaded as? Map<String, Any?>)?.let { LinkedHashMap(it) } ?: throw IllegalArgumentException("配置内容不是键值格式")

        listOf("port", "socks-port", "redir-port", "tproxy-port", "external-ui", "external-ui-url", "external-ui-name", "external-controller-tls", "external-controller-unix", "external-controller-pipe").forEach { root.remove(it) }
        root["mixed-port"] = s.mixedPort
        root["allow-lan"] = s.allowLan
        if (s.allowLan) root.putIfAbsent("bind-address", "*")
        root["ipv6"] = s.ipv6
        root["log-level"] = s.logLevel
        root["mode"] = s.mode
        root["external-controller"] = "127.0.0.1:$ctrlPort"
        root["secret"] = secret
        root.putIfAbsent("unified-delay", true)
        root.putIfAbsent("tcp-concurrent", true)
        // 手机上查进程意义不大还耗电
        root["find-process-mode"] = "off"
        val profile = LinkedHashMap((root["profile"] as? Map<String, Any?>) ?: emptyMap())
        profile["store-selected"] = true
        profile.putIfAbsent("store-fake-ip", true)
        root["profile"] = profile
        if (root["geox-url"] == null) {
            val base = "https://testingcf.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@release"
            root["geox-url"] = linkedMapOf("geoip" to "$base/geoip.dat", "geosite" to "$base/geosite.dat", "mmdb" to "$base/country.mmdb", "asn" to "$base/GeoLite2-ASN.mmdb")
        }

        val tun = LinkedHashMap((root["tun"] as? Map<String, Any?>) ?: emptyMap())
        tun["enable"] = true
        tun["stack"] = s.stack
        tun["mtu"] = s.mtu
        tun["dns-hijack"] = if (s.dnsHijack) listOf("any:53", "tcp://any:53") else emptyList<String>()
        if (routeMode == "vpn") {
            listOf("device", "auto-route", "auto-redirect", "strict-route", "auto-detect-interface", "route-exclude-address", "route-address").forEach { tun.remove(it) }
            tun["file-descriptor"] = TUN_FD
            tun["inet4-address"] = listOf(VPN_ADDR4)
            if (s.ipv6) tun["inet6-address"] = listOf(VPN_ADDR6) else tun.remove("inet6-address")
        } else {
            tun.remove("file-descriptor")
            tun["device"] = s.tunName
            tun["auto-route"] = s.autoRoute
            tun["strict-route"] = s.autoRoute && s.strictRoute
            tun["auto-redirect"] = s.autoRoute && s.autoRedirect
            tun["auto-detect-interface"] = true
            if (s.bypassPrivate) tun["route-exclude-address"] = PRIVATE4 + (if (s.ipv6) PRIVATE6 else emptyList()) else tun.remove("route-exclude-address")
            // root 模式下按应用分流：这些应用的流量不进 TUN
            if (s.bypassApps.isNotEmpty()) tun["exclude-package"] = s.bypassApps.sorted() else tun.remove("exclude-package")
        }
        root["tun"] = tun

        // 没有 DNS 配置时补一份 fake-ip，TUN 才能按域名分流
        val dns = LinkedHashMap((root["dns"] as? Map<String, Any?>) ?: emptyMap())
        if (dns["enable"] != true) {
            dns["enable"] = true
            dns.putIfAbsent("enhanced-mode", "fake-ip")
            dns.putIfAbsent("fake-ip-range", "198.18.0.1/16")
            dns.putIfAbsent("fake-ip-filter", listOf("*.lan", "*.local", "+.msftconnecttest.com", "time.*.com", "+.pool.ntp.org"))
            dns.putIfAbsent("default-nameserver", listOf("223.5.5.5", "119.29.29.29"))
            dns.putIfAbsent("nameserver", listOf("https://doh.pub/dns-query", "https://dns.alidns.com/dns-query"))
        }
        dns["ipv6"] = s.ipv6
        dns.putIfAbsent("listen", "127.0.0.1:1053")
        root["dns"] = dns

        val rules = root["rules"] as? List<*>
        if (rules.isNullOrEmpty()) root["rules"] = listOf("MATCH,DIRECT")

        val ds = DumpSettings.builder().setDefaultFlowStyle(FlowStyle.BLOCK).setWidth(4096).build()
        return Dump(ds).dumpToString(root)
    }
}
