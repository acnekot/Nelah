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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Title("订阅", if (st.items.isEmpty()) "添加机场给的 Clash / Mihomo 订阅链接" else "${st.items.size} 个订阅")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { adding = true }, enabled = !busy) { Text("添加订阅链接") }
                OutlinedButton(onClick = onImportFile) { Text("导入文件") }
                if (busy) CircularProgressIndicator(Modifier.padding(8.dp).height(24.dp))
            }
        }
        items(st.items, key = { it.id }) { p ->
            val cur = st.current == p.id
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(if (cur) C.pl else C.panel).padding(16.dp)) {
                Row {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = C.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text((if (p.url != null) (android.net.Uri.parse(p.url).host ?: "") else "本地文件") + " · 更新于 " + ago(p.updated), color = C.ink3, fontSize = 13.sp)
                        p.lastError?.let { Text("上次更新失败：$it", color = C.bad, fontSize = 12.sp, maxLines = 2) }
                    }
                    if (cur) Text("使用中", color = C.pp, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                p.usage?.takeIf { it.total > 0 }?.let { u ->
                    val used = u.upload + u.download
                    val pct = (used.toFloat() / u.total).coerceIn(0f, 1f)
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = if (pct > 0.9f) C.bad else if (pct > 0.75f) C.warn else C.pp, trackColor = C.tile, drawStopIndicator = {})
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text("${fmtBytes(used)} / ${fmtBytes(u.total)}", color = C.ink2, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        if (u.expire > 0) {
                            val days = (u.expire - System.currentTimeMillis() / 1000) / 86400
                            Text(if (days < 0) "已到期" else "${SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(u.expire * 1000))} 到期", color = if (days < 7) C.warn else C.ink3, fontSize = 13.sp)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!cur) FilledTonalButton(onClick = { vm.useProfile(p.id) }) { Text("使用") }
                    if (p.url != null) OutlinedButton(onClick = { vm.updateProfile(p.id) }, enabled = !busy) { Text("更新") }
                    Box(Modifier.weight(1f))
                    TextButton(onClick = { del = p.id }) { Text("删除", color = C.bad) }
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
            title = { Text("添加订阅") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(url, { url = it }, label = { Text("订阅链接") }, singleLine = true, placeholder = { Text("https://…") })
                    OutlinedTextField(name, { name = it }, label = { Text("名称（可不填）") }, singleLine = true)
                }
            },
            confirmButton = { Button(onClick = { vm.addProfile(url, name); adding = false; pendingImport.value = null }, enabled = url.startsWith("http")) { Text("下载并添加") } },
            dismissButton = { TextButton(onClick = { adding = false; pendingImport.value = null }) { Text("取消") } },
        )
    }
    del?.let { id ->
        val p = st.items.find { it.id == id }
        AlertDialog(
            onDismissRequest = { del = null },
            title = { Text("删除「${p?.name}」？") },
            text = { Text("订阅文件会一起删掉。") },
            confirmButton = { Button(onClick = { vm.deleteProfile(id); del = null }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { del = null }) { Text("取消") } },
        )
    }
}
