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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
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
    val u = listOf("B", "KB", "MB", "GB")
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
    val ip by vm.ip.collectAsState()
    val pstore by Profiles.state.collectAsState()
    val node = remember(groups) { vm.currentNode() }
    val main = groups.firstOrNull { it.type == "Selector" }
    val busy = core.phase == Phase.Starting || core.phase == Phase.Stopping
    val modeName = mapOf("rule" to "Rule", "global" to "Global", "direct" to "Direct")[s.mode] ?: "Rule"

    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(30.dp))) {
            val bmp = remember(s.wallpaper) { s.wallpaper?.let { p -> runCatching { BitmapFactory.decodeFile(File(p).path)?.asImageBitmap() }.getOrNull() } }
            if (bmp != null) {
                Image(bmp, contentDescription = "首页图片", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                val t = rememberInfiniteTransition(label = "art")
                val ph by t.animateFloat(0f, 6.283f, infiniteRepeatable(tween(if (running) 24000 else 60000, easing = LinearEasing), RepeatMode.Restart), label = "ph")
                DefaultArt(Modifier.fillMaxSize(), ph)
            }
            Box(Modifier.fillMaxWidth().fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to C.bg.copy(alpha = 0.96f))))
            Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.weight(1f)) { Speed("UP", tr.first) }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.BottomEnd) { Speed("DOWN", tr.second) }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val f = flagOf(node)
                    if (f.isNotEmpty()) Text(f, fontSize = 22.sp, modifier = Modifier.padding(end = 10.dp))
                    Text(if (running) (node ?: "已连接") else if (pstore.items.isEmpty()) "还没有订阅" else "未连接", color = C.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val i = ip
                    if (running && i != null) {
                        if (i.cc.isNotEmpty()) Text(cc2flag(i.cc), fontSize = 15.sp, modifier = Modifier.padding(end = 8.dp))
                        Text("${i.cc}  ${maskIp(i.ip)}", color = C.ink2, fontSize = 16.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp)
                    } else {
                        Text(if (running) "正在查询出口 IP…" else (Profiles.current()?.name ?: "在「订阅」里添加机场的 Clash 订阅链接"), color = C.ink3, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.clip(RoundedCornerShape(20.dp)).background(C.panel).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(main?.name ?: "Nelah", color = C.pp, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text("  •  ", color = C.pp)
            Text(modeName, color = C.pp, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(18.dp))
        Text(QUOTES[s.quote.mod(QUOTES.size)], color = C.ink, fontSize = 27.sp, fontWeight = FontWeight.Bold, lineHeight = 38.sp, modifier = Modifier.clickable { SettingsStore.update { it.copy(quote = it.quote + 1) } })
        Text("— Nelah", color = C.ink3, fontSize = 18.sp, modifier = Modifier.align(Alignment.End).padding(top = 10.dp))
        core.message?.takeIf { core.phase == Phase.Error }?.let { Text(it, color = C.bad, fontSize = 13.sp, maxLines = 3, modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(C.panel).clickable(enabled = running, role = Role.Button) { vm.refreshIp(); main?.let { vm.testGroup(it) } }
                    .semantics { contentDescription = "重新测速并刷新出口 IP" },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Refresh, null, tint = if (running) C.ink2 else C.mute) }
            Spacer(Modifier.width(16.dp).weight(1f))
            Row(
                Modifier.height(64.dp).width(190.dp).clip(RoundedCornerShape(32.dp)).background(if (running) C.stop else C.brand).clickable(enabled = !busy, role = Role.Button) { onToggle() },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(if (running) Icons.Filled.Stop else Icons.Filled.PlayArrow, null, tint = if (running) C.stopInk else Color.White)
                Spacer(Modifier.width(12.dp))
                Text(if (busy) (if (core.phase == Phase.Starting) "连接中" else "断开中") else if (running) "停止" else "启动", color = if (running) C.stopInk else Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun Speed(label: String, b: Long) {
    val (v, u) = splitSpeed(b)
    Row(verticalAlignment = Alignment.Bottom) {
        Text(label, color = C.ink3, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 6.dp, end = 6.dp))
        Text(v, color = C.ink, fontSize = 32.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
        Text(u, color = C.ink3, fontSize = 13.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 6.dp, start = 4.dp))
    }
}
