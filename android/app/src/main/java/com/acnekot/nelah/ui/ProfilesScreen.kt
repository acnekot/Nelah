package com.acnekot.nelah.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acnekot.nelah.core.Profiles
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun fmtBytes(b: Long): String {
    val u = listOf("B", "KB", "MB", "GB", "TB")
    var v = b.toDouble()
    var i = 0
    while (v >= 1024 && i < 4) { v /= 1024; i++ }
    return if (i == 0) "$b B" else "%.${if (v >= 100) 0 else 1}f %s".format(v, u[i])
}

fun ago(sec: Long): String {
    if (sec <= 0) return "从未"
    val d = System.currentTimeMillis() / 1000 - sec
    return when { d < 60 -> "刚刚"; d < 3600 -> "${d / 60} 分钟前"; d < 86400 -> "${d / 3600} 小时前"; else -> "${d / 86400} 天前" }
}

/** 外部打开 clash://install-config 时预先填好的链接 */
val pendingImport = mutableStateOf<String?>(null)

@Composable
fun ProfilesScreen(vm: MainViewModel, onImportFile: () -> Unit) {
    val st by Profiles.state.collectAsState()
    val busy by vm.busy.collectAsState()
    var adding by remember { mutableStateOf(pendingImport.value != null) }
    var del by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Title("订阅", if (st.items.isEmpty()) "添加机场给的 Clash / Mihomo 订阅链接" else "${st.items.size} 个订阅 · 点「使用」切换")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(if (busy) "下载中…" else "添加订阅链接", Modifier.weight(1f), Kind.Primary, Icons.Outlined.Add, enabled = !busy) { adding = true }
                Btn("导入文件", icon = Icons.Outlined.FileOpen) { onImportFile() }
            }
        }
        if (st.items.isEmpty()) item {
            Panel("怎么添加", Icons.Outlined.Cloud) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("在机场后台复制「Clash / Mihomo / Clash Meta」订阅链接", "点上面的「添加订阅链接」粘贴，名称可以不填", "回到首页点「连接」，第一次会请求建立 VPN").forEachIndexed { i, t ->
                        Row {
                            Text("%02d".format(i + 1), color = C.pp, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(end = 10.dp))
                            Text(t, color = C.ink2, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
        items(st.items, key = { it.id }) { p ->
            val cur = st.current == p.id
            Panel(p.name, Icons.Outlined.Cloud, action = { if (cur) Tag("使用中", color = Color.White, fill = C.brand) }) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    KV("来自", if (p.url != null) (android.net.Uri.parse(p.url).host ?: "") else "本地文件")
                    KV("更新时间", if (p.updated > 0) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(p.updated * 1000)) + "（${ago(p.updated)}）" else "从未")
                    p.usage?.takeIf { it.total > 0 }?.let { u ->
                        val used = u.upload + u.download
                        val pct = (used.toFloat() / u.total).coerceIn(0f, 1f)
                        val col = if (pct > 0.9f) C.bad else if (pct > 0.75f) C.warn else C.brand
                        KV("已用 / 总量", "${fmtBytes(used)} / ${fmtBytes(u.total)}（${"%.0f".format(pct * 100)}%）", if (pct > 0.9f) C.bad else C.ink)
                        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(6.dp).background(C.tile)) { Box(Modifier.fillMaxWidth(pct).height(6.dp).background(col)) }
                        if (u.expire > 0) {
                            val days = (u.expire - System.currentTimeMillis() / 1000) / 86400
                            KV("到期时间", SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(u.expire * 1000)) + if (days < 0) "（已到期）" else "（$days 天后）", if (days < 7) C.warn else C.ink)
                        }
                    }
                    p.lastError?.let { Text("上次更新失败：$it", color = C.bad, fontSize = 12.sp, maxLines = 3, modifier = Modifier.padding(top = 4.dp)) }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(C.rule2))
                Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!cur) Btn("使用", kind = Kind.Primary, height = 38.dp) { vm.useProfile(p.id) }
                    if (p.url != null) Btn("更新", icon = Icons.Outlined.Refresh, enabled = !busy, height = 38.dp) { vm.updateProfile(p.id) }
                    Spacer(Modifier.weight(1f))
                    Btn("删除", kind = Kind.Ghost, height = 38.dp) { del = p.id }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    if (adding) {
        var url by remember { mutableStateOf(pendingImport.value ?: "") }
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false; pendingImport.value = null },
            title = { Text("添加订阅", fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(url, { url = it }, label = { Text("订阅链接") }, singleLine = true, placeholder = { Text("https://…") })
                    OutlinedTextField(name, { name = it }, label = { Text("名称（可不填）") }, singleLine = true)
                }
            },
            confirmButton = { Btn("下载并添加", kind = Kind.Primary, enabled = url.trim().startsWith("http")) { vm.addProfile(url, name); adding = false; pendingImport.value = null } },
            dismissButton = { Btn("取消") { adding = false; pendingImport.value = null } },
        )
    }
    del?.let { id ->
        val p = st.items.find { it.id == id }
        AlertDialog(
            onDismissRequest = { del = null },
            title = { Text("删除「${p?.name}」？", fontWeight = FontWeight.ExtraBold) },
            text = { Text("订阅文件会一起删掉。") },
            confirmButton = { Btn("删除", kind = Kind.Danger) { vm.deleteProfile(id); del = null } },
            dismissButton = { Btn("取消") { del = null } },
        )
    }
}
