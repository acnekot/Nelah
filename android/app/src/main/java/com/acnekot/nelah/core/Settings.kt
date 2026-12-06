package com.acnekot.nelah.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class Settings(
    /** "vpn"：系统 VPN 接口；"root"：root 权限下内核自建 TUN */
    val routeMode: String = "vpn",
    val mode: String = "rule",
    val bypassPrivate: Boolean = true,
    val dnsHijack: Boolean = true,
    val ipv6: Boolean = false,
    val stack: String = "mixed",
    val tunName: String = "nelah",
    val mtu: Int = 1500,
    val autoRoute: Boolean = true,
    val strictRoute: Boolean = false,
    val autoRedirect: Boolean = false,
    val allowLan: Boolean = false,
    val mixedPort: Int = 7890,
    /** 不走代理的应用（包名） */
    val bypassApps: Set<String> = emptySet(),
    val island: Boolean = true,
    val wallpaper: String? = null,
    val quote: Int = 0,
    val logLevel: String = "warning",
) {
    fun sanitized() = copy(
        routeMode = if (routeMode == "root") "root" else "vpn",
        mode = mode.takeIf { it in listOf("rule", "global", "direct") } ?: "rule",
        stack = stack.takeIf { it in listOf("mixed", "gvisor", "system") } ?: "mixed",
        tunName = tunName.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(15).ifEmpty { "nelah" },
        mtu = mtu.coerceIn(1280, 9000),
        mixedPort = mixedPort.coerceIn(1024, 65535),
    )
}

object SettingsStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private lateinit var file: File
    private val flow = MutableStateFlow(Settings())
    val state: StateFlow<Settings> get() = flow
    val value get() = flow.value

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "settings.json")
        flow.value = runCatching { json.decodeFromString<Settings>(file.readText()) }.getOrDefault(Settings()).sanitized()
    }

    fun update(f: (Settings) -> Settings): Settings {
        val next = f(flow.value).sanitized()
        flow.value = next
        val tmp = File(file.parentFile, "settings.json.tmp")
        tmp.writeText(json.encodeToString(Settings.serializer(), next))
        tmp.renameTo(file)
        return next
    }
}
