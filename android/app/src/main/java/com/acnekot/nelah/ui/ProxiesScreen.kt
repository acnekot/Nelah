package com.acnekot.nelah.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acnekot.nelah.core.SettingsStore
import com.acnekot.nelah.svc.ProxyService

@Composable
fun Title(text: String, sub: String? = null) {
    Column(Modifier.padding(start = 6.dp, top = 18.dp, bottom = 14.dp)) {
        Text(text, color = C.ink, fontSize = 32.sp, fontWeight = FontWeight.Black)
        if (sub != null) Text(sub, color = C.ink3, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
fun ProxiesScreen(vm: MainViewModel) {
    val running by ProxyService.running.collectAsState()
    val groups by vm.groups.collectAsState()
    val nodes by vm.nodes.collectAsState()
    val testing by vm.testing.collectAsState()
    val folded by vm.folded.collectAsState()
    val s by SettingsStore.state.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Title("代理", if (running) "${groups.size} 个代理组" else "启动后在这里选节点")
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.panel).padding(4.dp)) {
                listOf("rule" to "规则", "global" to "全局", "direct" to "直连").forEach { (m, l) ->
                    val on = s.mode == m
                    Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(16.dp)).background(if (on) C.pl else Color.Transparent).clickable(role = Role.RadioButton) { vm.setMode(m) }, contentAlignment = Alignment.Center) {
                        Text(l, color = if (on) C.ink else C.ink3, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, fontSize = 16.sp)
                    }
                }
            }
        }
        items(groups, key = { it.name }) { g ->
            val open = g.name !in folded
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C.panel).padding(14.dp)) {
                Row(Modifier.fillMaxWidth().clickable { vm.folded.value = if (open) folded + g.name else folded - g.name }, verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = if (open) "折叠" else "展开", tint = C.ink3)
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(g.name, color = C.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${typeName(g.type)} · ${g.now ?: "—"}", color = C.ink3, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (g.name in testing) CircularProgressIndicator(Modifier.size(22.dp).padding(2.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = { vm.testGroup(g) }) { Icon(Icons.Outlined.Bolt, contentDescription = "测速 ${g.name}", tint = C.pp) }
                }
                if (open) {
                    Spacer(Modifier.height(10.dp))
                    g.all.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { n ->
                                val node = nodes[n]
                                val on = g.now == n
                                Column(
                                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(if (on) C.pl else C.tile)
                                        .clickable(enabled = g.type == "Selector", role = Role.Button) { vm.select(g.name, n) }.padding(12.dp)
                                ) {
                                    Text(n, color = C.ink, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(listOfNotNull(node?.type?.let(::typeName), if (node?.udp == true) "UDP" else null).joinToString(" · "), color = C.ink3, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                        val d = node?.delay
                                        Text(if (n in testing) "…" else if (d == null) "" else if (d <= 0) "超时" else "$d ms", color = latColor(d), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

fun typeName(t: String) = mapOf("Selector" to "手动选择", "URLTest" to "自动选最快", "Fallback" to "故障转移", "LoadBalance" to "负载均衡", "Direct" to "直连", "Reject" to "拒绝", "Shadowsocks" to "SS", "Hysteria2" to "Hy2")[t] ?: t
