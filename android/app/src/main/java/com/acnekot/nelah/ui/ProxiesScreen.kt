package com.acnekot.nelah.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acnekot.nelah.svc.ProxyService

@Composable
fun ProxiesScreen(vm: MainViewModel) {
    val running by ProxyService.running.collectAsState()
    val groups by vm.groups.collectAsState()
    val nodes by vm.nodes.collectAsState()
    val testing by vm.testing.collectAsState()
    val folded by vm.folded.collectAsState()
    var sort by remember { mutableStateOf("def") }
    val main = vm.mainGroup(groups)
    val cur = vm.currentNode()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        item {
            if (running && main != null) {
                val d = cur?.let { nodes[it]?.delay }
                Column(Modifier.padding(top = 20.dp, bottom = 14.dp)) {
                    Text("代理", color = C.ink3, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("${main.name} → ${cur ?: "—"}" + (if (d != null && d > 0) "，$d ms" else ""), color = C.ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 28.sp, modifier = Modifier.padding(top = 2.dp))
                    Text("点节点切换；⚡ 单独测速", color = C.ink3, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn("全部测速", Modifier.weight(1f), Kind.Primary, Icons.Outlined.Bolt, enabled = groups.none { it.name in testing }) { groups.filter { it.type != "Selector" || it == main }.forEach { vm.testGroup(it) } }
                    Btn(if (folded.size >= groups.size) "全部展开" else "全部折叠", icon = Icons.Outlined.UnfoldLess) {
                        vm.folded.value = if (folded.size >= groups.size) emptySet() else groups.map { it.name }.toSet()
                    }
                }
                Spacer(Modifier.height(10.dp))
                Seg(listOf("def" to "默认顺序", "delay" to "按延迟", "name" to "按名称"), sort, height = 40.dp) { sort = it }
                Spacer(Modifier.height(6.dp))
            } else Title("代理", "连接后在这里选节点")
        }
        groups.forEachIndexed { gi, g ->
            val open = g.name !in folded
            item(key = "g:" + g.name) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp).background(C.panel).border(1.dp, C.rule2).clickable { vm.folded.value = if (open) folded + g.name else folded - g.name }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(30.dp).border(1.dp, C.rule), contentAlignment = Alignment.Center) {
                        Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = if (open) "折叠 ${g.name}" else "展开 ${g.name}", tint = C.ink2, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text("${cn(gi + 1)}、${g.name}", color = C.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Tag(g.type)
                            val d = g.now?.let { nodes[it]?.delay }
                            Text("  ${g.now ?: "—"}", color = C.ink2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (d != null) Text(if (d <= 0) " 超时" else " $d ms", color = latColor(d), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text("${g.all.size} 个", color = C.ink3, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
                    Box(
                        Modifier.size(36.dp).border(1.dp, C.rule).clickable(enabled = g.name !in testing, role = Role.Button) { vm.testGroup(g) }.semantics { contentDescription = "测速 ${g.name}" },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (g.name in testing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = C.pp)
                        else Icon(Icons.Outlined.Bolt, null, tint = C.pp, modifier = Modifier.size(17.dp))
                    }
                }
            }
            if (open) {
                val list = when (sort) {
                    "delay" -> g.all.sortedBy { n -> nodes[n]?.delay?.let { if (it <= 0) 99999 else it } ?: 88888 }
                    "name" -> g.all.sorted()
                    else -> g.all
                }
                items(list, key = { "n:" + g.name + "/" + it }) { n ->
                    NodeRow(g.all.indexOf(n) + 1, n, nodes[n], groups.firstOrNull { it.name == n }, g.now == n, g.type == "Selector", n in testing,
                        onPick = { vm.select(g.name, n) }, onTest = { vm.testNode(n) })
                }
            }
        }
        item { Spacer(Modifier.height(28.dp)) }
    }
}

@Composable
private fun NodeRow(no: Int, name: String, node: Node?, asGroup: Group?, on: Boolean, pickable: Boolean, testing: Boolean, onPick: () -> Unit, onTest: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).background(if (on) C.pl else C.tile)
            .clickable(enabled = pickable, role = Role.Button, onClick = onPick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).height(60.dp).background(if (on) C.brand else Color.Transparent))
        Text("%02d".format(no), color = if (on) C.pp else C.mute, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(34.dp).padding(start = 8.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(name, color = if (on) C.pp else C.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (asGroup != null) Text("${asGroup.type} · ${asGroup.now ?: "—"}", color = C.ink3, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                else {
                    node?.type?.let { Tag(typeName(it), fill = if (on) C.panel else C.panel) }
                    if (node?.udp == true) Tag("UDP", fill = C.panel)
                }
            }
        }
        val d = node?.delay
        Row(
            Modifier.fillMaxHeight().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = onTest).padding(horizontal = 12.dp).semantics { contentDescription = "测速 $name" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (testing) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = C.pp)
            else {
                Bars(d)
                Text(if (d == null) " —" else if (d <= 0) " 超时" else " $d ms", color = latColor(d), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(C.bg))
}

fun typeName(t: String) = mapOf("Shadowsocks" to "Shadowsocks", "Hysteria2" to "Hysteria2")[t] ?: t
