package com.acnekot.nelah.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acnekot.nelah.core.CoreManager
import com.acnekot.nelah.core.Phase
import com.acnekot.nelah.core.Profiles
import com.acnekot.nelah.core.SettingsStore
import com.acnekot.nelah.svc.ProxyService
import java.io.File

val QUOTES = listOf(
    "数据像猫一样，总能找到回家的路",
    "把世界的距离，折叠成一毫秒",
    "每一个数据包，都被温柔地送达",
    "线路很长，猫会陪你走完",
    "延迟很低，心事也很轻",
    "风从远处来，消息也是",
    "今天也在安静地连接着",
)

/** 从节点名里找国旗：先找名字里自带的国旗 emoji，再按常见地区关键词 */
fun flagOf(name: String?): String {
    if (name == null) return ""
    Regex("[\\x{1F1E6}-\\x{1F1FF}]{2}").find(name)?.let { return it.value }
    val m = listOf("香港|HK|Hong" to "HK", "台湾|台灣|TW|Taiwan" to "TW", "日本|JP|Japan|东京|大阪" to "JP", "新加坡|SG|Singapore|狮城" to "SG", "美国|US|United States|洛杉矶|硅谷" to "US", "韩国|KR|Korea|首尔" to "KR", "英国|UK|GB|London" to "GB", "德国|DE|Germany" to "DE", "法国|FR|France" to "FR", "加拿大|CA|Canada" to "CA", "澳大利亚|AU|Australia" to "AU", "俄罗斯|RU|Russia" to "RU")
    val cc = m.firstOrNull { (k, _) -> Regex("(^|[^A-Za-z])($k)([^A-Za-z]|$)").containsMatchIn(name) }?.second ?: return ""
    return cc2flag(cc)
}

fun cc2flag(cc: String) = if (cc.length == 2) cc.uppercase().map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("") else ""

fun maskIp(ip: String) = ip.replace(Regex("^(\\d+\\.\\d+)\\.\\d+\\.(\\d+)$"), "$1.***.$2").replace(Regex("^([0-9a-fA-F]+:[0-9a-fA-F]+):.*:([0-9a-fA-F]+)$"), "$1:…:$2")

fun splitSpeed(b: Long): Pair<String, String> {
    val u = listOf("B/s", "KB/s", "MB/s", "GB/s")
    var v = b.toDouble()
    var i = 0
    while (v >= 1024 && i < 3) { v /= 1024; i++ }
    return (if (i == 0) "$b" else if (v >= 100) "%.0f".format(v) else "%.1f".format(v)) to u[i]
}

@Composable
fun HomeScreen(vm: MainViewModel, onToggle: () -> Unit) {
    val core by CoreManager.state.collectAsState()
    val running by ProxyService.running.collectAsState()
    val tr by ProxyService.trafficState.collectAsState()
    val s by SettingsStore.state.collectAsState()
    val groups by vm.groups.collectAsState()
    val nodes by vm.nodes.collectAsState()
    val testing by vm.testing.collectAsState()
    val ip by vm.ip.collectAsState()
    val pstore by Profiles.state.collectAsState()
    val node = remember(groups) { vm.currentNode() }
    val main = vm.mainGroup(groups)
    val busy = core.phase == Phase.Starting || core.phase == Phase.Stopping

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        // 大图卡片：图片 + 实时速度 + 出口 IP
        Box(Modifier.fillMaxWidth().weight(1f).border(1.dp, C.rule2)) {
            val bmp = remember(s.wallpaper) { s.wallpaper?.let { p -> runCatching { BitmapFactory.decodeFile(File(p).path)?.asImageBitmap() }.getOrNull() } }
            if (bmp != null) {
                Image(bmp, contentDescription = "首页图片", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                val t = rememberInfiniteTransition(label = "art")
                val ph by t.animateFloat(0f, 6.283f, infiniteRepeatable(tween(if (running) 24000 else 60000, easing = LinearEasing), RepeatMode.Restart), label = "ph")
                DefaultArt(Modifier.fillMaxSize(), ph)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.42f to Color.Transparent, 1f to Color(0xF2141518))))
            // 左上角：订阅名 + 模式
            Row(Modifier.align(Alignment.TopStart).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text((Profiles.current()?.name ?: "Nelah"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.background(Color(0x66000000)).padding(horizontal = 8.dp, vertical = 4.dp))
                Spacer(Modifier.width(6.dp))
                Text(mapOf("rule" to "RULE", "global" to "GLOBAL", "direct" to "DIRECT")[s.mode] ?: "RULE", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp,
                    modifier = Modifier.background(C.brand).padding(horizontal = 8.dp, vertical = 4.dp))
            }
            Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Speed("↓ 下载", tr.second, C.blue, Modifier.weight(1f))
                    Box(Modifier.width(1.dp).height(48.dp).background(Color(0x33FFFFFF)))
                    Speed("↑ 上传", tr.first, C.green, Modifier.weight(1f).padding(start = 14.dp))
                }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x33FFFFFF)))
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val i = ip
                    if (running && i != null) {
                        if (i.cc.isNotEmpty()) Text(cc2flag(i.cc), fontSize = 15.sp, modifier = Modifier.padding(end = 8.dp))
                        Text(maskIp(i.ip), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("  ${i.isp.ifBlank { i.place }}", color = Color(0xB3FFFFFF), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        Text(if (running) "正在查询出口 IP…" else if (pstore.items.isEmpty()) "先到「订阅」添加机场的 Clash 订阅链接" else "未连接", color = Color(0xB3FFFFFF), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // 当前节点（桌面版首页「当前节点」那一条）
        val n = node?.let { nodes[it] }
        Row(
            Modifier.fillMaxWidth().height(64.dp).background(if (running) C.pl else C.panel).border(1.dp, C.rule2)
                .clickable(enabled = running && main != null, role = Role.Button) { vm.tab.value = 1 },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(if (running) C.brand else C.rule))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val f = flagOf(node)
                    if (f.isNotEmpty()) Text(f, fontSize = 15.sp, modifier = Modifier.padding(end = 6.dp))
                    Text(if (running) (node ?: "已连接") else "未连接", color = C.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(main?.name ?: "代理组", color = C.ink3, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 4.dp))
                    n?.type?.let { Tag(typeName(it)) }
                    if (n?.udp == true) Tag("UDP")
                }
            }
            if (running && main != null) {
                val d = n?.delay
                Bars(d)
                Text(if (main.name in testing) " …" else if (d == null) " —" else if (d <= 0) " 超时" else " $d ms", color = latColor(d), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Box(
                    Modifier.padding(horizontal = 8.dp).size(40.dp).border(1.dp, C.rule).clickable(role = Role.Button) { vm.refreshIp(); vm.testGroup(main) }
                        .semantics { contentDescription = "测速并刷新出口 IP" },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Outlined.Bolt, null, tint = C.pp, modifier = Modifier.size(18.dp)) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Seg(listOf("rule" to "规则", "global" to "全局", "direct" to "直连"), s.mode) { vm.setMode(it) }
        Spacer(Modifier.height(14.dp))
        Text(QUOTES[s.quote.mod(QUOTES.size)], color = C.ink, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 27.sp, modifier = Modifier.clickable { SettingsStore.update { it.copy(quote = it.quote + 1) } })
        Text("— Nelah", color = C.ink3, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.End).padding(top = 4.dp))
        core.message?.takeIf { core.phase == Phase.Error }?.let { Text(it, color = C.bad, fontSize = 13.sp, maxLines = 3, modifier = Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().height(56.dp).background(if (busy) C.tile else if (running) C.bad else C.brand).clickable(enabled = !busy, role = Role.Button) { onToggle() },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = C.ink, strokeWidth = 2.dp)
            else Icon(if (running) Icons.Filled.Stop else Icons.Filled.PlayArrow, null, tint = Color.White)
            Spacer(Modifier.width(10.dp))
            Text(if (busy) (if (core.phase == Phase.Starting) "连接中…" else "断开中…") else if (running) "断开" else "连接", color = if (busy) C.ink else Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
private fun Speed(label: String, b: Long, color: Color, modifier: Modifier) {
    val (v, u) = splitSpeed(b)
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(color))
            Spacer(Modifier.width(6.dp))
            Text(label, color = Color(0xCCFFFFFF), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(v, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false, letterSpacing = (-0.5).sp)
            Text(u, color = Color(0xB3FFFFFF), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 6.dp, start = 4.dp))
        }
    }
}
