package com.acnekot.nelah.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.togetherWith
import com.acnekot.nelah.svc.ProxyService

@Composable
fun ConnectionsScreen(vm: MainViewModel) {
    val running by ProxyService.running.collectAsState()
    val conns by vm.conns.collectAsState()
    var sub by rememberSaveable { mutableStateOf("topo") }
    LaunchedEffect(running) { if (running) vm.loadConns() }
    val down = conns.sumOf { it.downSpeed }
    val up = conns.sumOf { it.upSpeed }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Column(Modifier.padding(top = 20.dp, bottom = 12.dp)) {
            Text(if (sub == "topo") "连接拓扑" else "连接", color = C.ink, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp)
            Text(
                if (!running) "连接后在这里看每条连接走了哪条规则、哪个节点"
                else "${conns.size} 个活动连接 · ↓ ${splitSpeed(down).let { it.first + " " + it.second }} · ↑ ${splitSpeed(up).let { it.first + " " + it.second }}",
                color = C.ink3, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp),
            )
        }
        // 子页签：下划线样式（桌面版的 活动 / 拓扑）
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            listOf("topo" to "拓扑", "list" to "活动").forEach { (k, l) ->
                val on = sub == k
                Column(Modifier.clickable(role = Role.Tab) { sub = k }.padding(end = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(l, color = if (on) C.ink else C.ink3, fontSize = 16.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.Medium, modifier = Modifier.padding(vertical = 8.dp))
                    val w by androidx.compose.animation.core.animateDpAsState(if (on) 28.dp else 0.dp, androidx.compose.animation.core.tween(260), label = "u")
                    Box(Modifier.width(w).height(3.dp).background(C.brand))
                }
            }
            Spacer(Modifier.weight(1f))
            if (running && conns.isNotEmpty()) Btn("断开全部", kind = Kind.Danger, height = 36.dp) { vm.closeConn(null) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.rule))
        Spacer(Modifier.height(12.dp))
        androidx.compose.animation.AnimatedContent(sub, transitionSpec = {
            val dir = if (targetState == "list") 1 else -1
            (androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.EaseOutCubic)) { it / 10 * dir } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200, 60)))
                .togetherWith(androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)))
        }, label = "sub") { t -> if (t == "topo") Topology(conns) else ConnList(conns) { vm.closeConn(it) } }
    }
}

@Composable
private fun ConnList(conns: List<Conn>, onClose: (String) -> Unit) {
    if (conns.isEmpty()) { Empty("没有活动连接"); return }
    val now = System.currentTimeMillis()
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        items(conns, key = { it.id }) { c ->
            Row(Modifier.fillMaxWidth().background(C.panel).padding(start = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Tag(c.network, color = C.pp, fill = C.pl)
                        Text(" ${c.host}", color = C.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Text(":${c.port}", color = C.ink3, fontSize = 13.sp)
                    }
                    Text(listOf(c.app, dur(now - c.start)).filter { it.isNotBlank() }.joinToString(" · "), color = C.ink3, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                    Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(3.dp).height(16.dp).background(C.violet))
                        Text(" ${c.ruleLabel}", color = C.ink2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Text("  ${if (c.chains.size > 1) c.group + " → " else ""}${c.outbound}", color = C.pp, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
                    Text("↓ " + splitSpeed(c.downSpeed).let { it.first + " " + it.second }, color = if (c.downSpeed > 0) C.blue else C.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("↑ " + splitSpeed(c.upSpeed).let { it.first + " " + it.second }, color = C.ink3, fontSize = 12.sp)
                    Text(fmtBytes(c.down + c.up), color = C.mute, fontSize = 11.sp)
                }
                Box(Modifier.size(44.dp).clickable(role = Role.Button) { onClose(c.id) }.semantics { contentDescription = "断开 ${c.host}" }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(26.dp).border(1.dp, C.bad.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Close, null, tint = C.bad, modifier = Modifier.size(14.dp)) }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(C.bg))
        }
    }
}

private fun dur(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when { s < 60 -> "$s 秒"; s < 3600 -> "${s / 60} 分"; else -> "${s / 3600} 时 ${s % 3600 / 60} 分" }
}

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxWidth().height(160.dp).background(C.panel).border(1.dp, C.rule2), contentAlignment = Alignment.Center) { Text(text, color = C.ink3, fontSize = 14.sp) }
}

/* ---------------- 拓扑（桑基图）：应用 → 规则 → 代理组 → 出站 ---------------- */

internal class TNode(val col: Int, val key: String, var w: Double = 0.0, var n: Int = 0, var y: Float = 0f, var h: Float = 0f, var outY: Float = 0f, var inY: Float = 0f, var alpha: Float = 1f)

/** 把连接汇总成列和连线；每列最多 [maxPer] 个，多的合并成「其他 N 项」 */
internal fun buildTopo(conns: List<Conn>, metric: String, maxPer: Int = 7): Pair<List<List<String>>, Map<Pair<String, String>, Double>> {
    val withApp = conns.any { it.app.isNotBlank() }
    fun weight(c: Conn) = when (metric) { "bytes" -> (c.up + c.down).toDouble(); "count" -> 1.0; else -> (c.upSpeed + c.downSpeed).toDouble() + 1.0 }
    val paths = conns.map { c -> (if (withApp) listOf(c.app.ifBlank { "未知应用" }) else emptyList()) + listOf(c.ruleLabel, c.group, c.outbound) to weight(c) }
    val cols = paths.firstOrNull()?.first?.size ?: return emptyList<List<String>>() to emptyMap()
    // 每列按权重排序，取前几项
    val keep = (0 until cols).map { i ->
        val sums = paths.groupBy { it.first[i] }.mapValues { e -> e.value.sumOf { it.second } }.entries.sortedByDescending { it.value }
        if (sums.size <= maxPer) sums.map { it.key } else sums.take(maxPer - 1).map { it.key } + "其他 ${sums.size - maxPer + 1} 项"
    }
    fun norm(i: Int, k: String) = if (k in keep[i]) "$i\u0000$k" else "$i\u0000" + keep[i].last()
    val links = HashMap<Pair<String, String>, Double>()
    for ((p, w) in paths) for (i in 0 until cols - 1) {
        val key = norm(i, p[i]) to norm(i + 1, p[i + 1])
        links[key] = (links[key] ?: 0.0) + w
    }
    return keep.mapIndexed { i, ks -> ks.map { "$i\u0000$it" } } to links
}

@Composable
private fun Topology(conns: List<Conn>) = Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
    var metric by rememberSaveable { mutableStateOf("speed") }
    var showApp by rememberSaveable { mutableStateOf(false) }
    Seg(listOf("speed" to "实时速度", "bytes" to "已传输", "count" to "连接数"), metric, height = 40.dp) { metric = it }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { showApp = !showApp }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("显示应用", color = C.ink2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        SqSwitch(showApp)
    }
    if (conns.isEmpty()) { Empty("没有活动连接"); return@Column }
    val (cols, links) = remember(conns, metric, showApp) { buildTopo(if (showApp) conns else conns.map { it.copy(app = "") }, metric) }
    val heads = if (cols.size == 4) listOf("应用", "规则", "代理组", "出站") else listOf("规则", "代理组", "出站")
    val colors = if (cols.size == 4) listOf(C.amber, C.violet, C.blue, C.green) else listOf(C.violet, C.blue, C.green)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().background(C.panel).border(1.dp, C.rule2)) {
        val widthPx = with(density) { maxWidth.toPx() }
        val target = remember(cols, links, widthPx) { with(density) { layoutTopo(cols, links, widthPx, 10.dp.toPx(), 6.dp.toPx(), 30.dp.toPx(), 10.dp.toPx(), 320.dp.toPx(), 3.dp.toPx()) } }
        // 数据刷新或切换度量时，从当前显示的样子补间到新布局
        val shown = remember { arrayOfNulls<TLayout>(1) }
        var from by remember { mutableStateOf<TLayout?>(null) }
        val prog = remember { androidx.compose.animation.core.Animatable(1f) }
        LaunchedEffect(target) {
            from = shown[0]
            prog.snapTo(0f)
            prog.animateTo(1f, androidx.compose.animation.core.tween(480, easing = androidx.compose.animation.core.EaseOutCubic))
        }
        val L = interpTopo(from, target, prog.value).also { shown[0] = it }
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                heads.forEachIndexed { i, h ->
                    Text(h, color = C.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                        textAlign = if (i == heads.lastIndex) androidx.compose.ui.text.style.TextAlign.End else androidx.compose.ui.text.style.TextAlign.Start)
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(C.rule2))
            val ink = C.ink
            val ink3 = C.ink3
            val dark = C.dark
            Canvas(Modifier.fillMaxWidth().height(with(density) { L.height.toDp() }).semantics { contentDescription = "连接拓扑：${conns.size} 个连接" }) {
                val barW = 6.dp.toPx()
                for (lk in L.links) {
                    val a = lk.a; val b = lk.b
                    val x0 = L.xs[a.col] + barW
                    val x1 = L.xs[b.col]
                    val mx = (x0 + x1) / 2
                    val p = Path().apply {
                        moveTo(x0, lk.ya); cubicTo(mx, lk.ya, mx, lk.yb, x1, lk.yb)
                        lineTo(x1, lk.yb + lk.hb); cubicTo(mx, lk.yb + lk.hb, mx, lk.ya + lk.ha, x0, lk.ya + lk.ha); close()
                    }
                    val col = colors[a.col]
                    drawPath(p, col.copy(alpha = (if (dark) 0.20f else 0.22f) * lk.alpha))
                }
                // 文字可用宽度：前面几列用到下一列方块前；最后两列中间的空隙一人一半
                val dx = if (L.xs.size > 1) L.xs[1] - L.xs[0] else size.width
                fun labelW(col: Int) = (if (col >= cols.size - 2) dx / 2 - barW - 6.dp.toPx() else dx - barW - 10.dp.toPx()).toInt().coerceAtLeast(20)
                for (n in L.nodes) {
                    val name = n.key.substringAfter('\u0000')
                    val last = n.col == cols.lastIndex
                    val c = when { last && name == "DIRECT" -> C.green; last && name == "REJECT" -> C.bad; last -> C.blue; else -> colors[n.col] }
                    drawRect(if (name.startsWith("其他 ")) ink3 else c, topLeft = Offset(L.xs[n.col], n.y), size = Size(barW, n.h), alpha = n.alpha)
                    if (n.alpha < 0.5f) continue
                    val sub = when (metric) { "bytes" -> fmtBytes(n.w.toLong()); "count" -> "${n.w.toLong()} 个"; else -> splitSpeed(n.w.toLong()).let { it.first + " " + it.second } }
                    label(measurer, name, sub, L.xs[n.col], n.y + n.h / 2, barW, labelW(n.col), right = last, ink = ink, ink3 = ink3)
                }
            }
        }
    }
    Text("线越粗流量越大；点「活动」看每条连接，可以单独断开", color = C.ink3, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
}

internal class TLink(val a: TNode, val b: TNode, val ya: Float, val ha: Float, val yb: Float, val hb: Float, val alpha: Float = 1f) {
    val key get() = a.key + "\u0002" + b.key
}

private fun lerp(a: Float, b: Float, e: Float) = a + (b - a) * e

/** 在旧布局和新布局之间插值：同 key 的方块和连线移过去，新出现的长出来，消失的缩没并淡出 */
internal fun interpTopo(from: TLayout?, to: TLayout, e: Float): TLayout {
    if (from == null || e >= 1f) return to
    val fn = from.nodes.associateBy { it.key }
    val tk = to.nodes.map { it.key }.toHashSet()
    val map = HashMap<String, TNode>()
    val nodes = to.nodes.map { n ->
        val f = fn[n.key]
        val m = if (f != null) TNode(n.col, n.key, n.w, n.n, lerp(f.y, n.y, e), lerp(f.h, n.h, e))
        else { val h = n.h * e; TNode(n.col, n.key, n.w, n.n, n.y + (n.h - h) / 2, h, alpha = e) }
        map[n.key] = m; m
    }
    val gone = from.nodes.filter { it.key !in tk && it.alpha > 0.01f }.map { f -> val h = f.h * (1 - e); TNode(f.col, f.key, f.w, f.n, f.y + (f.h - h) / 2, h, alpha = (1 - e) * f.alpha).also { map["~" + f.key] = it } }
    val fl = from.links.associateBy { it.key }
    val lk = to.links.map { it.key }.toHashSet()
    val links = to.links.map { l ->
        val a = map[l.a.key]!!; val b = map[l.b.key]!!
        val f = fl[l.key]
        if (f != null) TLink(a, b, lerp(f.ya, l.ya, e), lerp(f.ha, l.ha, e), lerp(f.yb, l.yb, e), lerp(f.hb, l.hb, e))
        else TLink(a, b, l.ya + l.ha * (1 - e) / 2, l.ha * e, l.yb + l.hb * (1 - e) / 2, l.hb * e, e)
    } + from.links.filter { it.key !in lk && it.alpha > 0.01f }.map { f ->
        val a = map[f.a.key] ?: map["~" + f.a.key] ?: f.a; val b = map[f.b.key] ?: map["~" + f.b.key] ?: f.b
        TLink(a, b, f.ya + f.ha * e / 2, f.ha * (1 - e), f.yb + f.hb * e / 2, f.hb * (1 - e), (1 - e) * f.alpha)
    }
    return TLayout(nodes + gone, links, to.xs, lerp(from.height, to.height, e))
}
internal class TLayout(val nodes: List<TNode>, val links: List<TLink>, val xs: List<Float>, val height: Float)

/**
 * 算桑基图的位置。方块高度按权重分，但每个方块至少留 [slot] 的位置放文字，避免小方块的字叠在一起；
 * 放不下时画布自动变高。
 */
internal fun layoutTopo(cols: List<List<String>>, links: Map<Pair<String, String>, Double>, width: Float, pad: Float, barW: Float, slot: Float, gap: Float, minAvail: Float, minBar: Float): TLayout {
    val nodes = cols.mapIndexed { ci, ks -> ks.map { TNode(ci, it) } }
    val byKey = nodes.flatten().associateBy { it.key }
    for (n in byKey.values) n.w = maxOf(links.filterKeys { it.second == n.key }.values.sum(), links.filterKeys { it.first == n.key }.values.sum())
    // 先按最小高度估一个能放下的总高度
    val need = nodes.maxOf { col -> col.size * (slot + gap) }
    val avail = maxOf(minAvail, need)
    val top = pad
    for (col in nodes) {
        val total = col.sumOf { it.w }.coerceAtLeast(1e-9)
        val room = avail - gap * (col.size - 1) - col.size * 0f
        // 比例高度，再给太小的补到 slot（补的部分从大方块里扣，整体不超出）
        val prop = col.map { (room * it.w / total).toFloat() }
        val small = prop.count { it < slot }
        val extra = prop.filter { it < slot }.sumOf { (slot - it).toDouble() }.toFloat()
        val bigSum = prop.filter { it >= slot }.sum().coerceAtLeast(1f)
        var y = top
        col.forEachIndexed { i, n ->
            val slotH = if (prop[i] < slot) slot else (prop[i] - extra * prop[i] / bigSum).coerceAtLeast(slot)
            n.h = if (prop[i] < slot) maxOf(minBar, prop[i]) else slotH
            n.y = y + (slotH - n.h) / 2
            n.outY = n.y; n.inY = n.y
            y += slotH + gap
        }
        if (small == col.size) { /* 全是小方块：按顺序排即可 */ }
    }
    val xs = cols.indices.map { i -> pad + (width - pad * 2 - barW) * i / (cols.size - 1).coerceAtLeast(1) }
    val out = ArrayList<TLink>()
    links.entries.sortedWith(compareBy({ byKey[it.key.first]?.y }, { byKey[it.key.second]?.y })).forEach { (k, w) ->
        val a = byKey[k.first] ?: return@forEach
        val b = byKey[k.second] ?: return@forEach
        val ha = (a.h * w / a.w.coerceAtLeast(1e-9)).toFloat().coerceAtLeast(1f)
        val hb = (b.h * w / b.w.coerceAtLeast(1e-9)).toFloat().coerceAtLeast(1f)
        out += TLink(a, b, a.outY, ha, b.inY, hb)
        a.outY += ha; b.inY += hb
    }
    return TLayout(nodes.flatten(), out, xs, avail + top * 2)
}

private fun DrawScope.label(m: androidx.compose.ui.text.TextMeasurer, name: String, sub: String, x: Float, cy: Float, barW: Float, w: Int, right: Boolean, ink: Color, ink3: Color) {
    val a = m.measure(name, TextStyle(fontFamily = Inter, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ink), maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = w))
    val b = m.measure(sub, TextStyle(fontFamily = Inter, fontSize = 9.sp, color = ink3, fontFeatureSettings = TNUM), maxLines = 1, constraints = Constraints(maxWidth = w))
    val h = a.size.height + b.size.height
    val gap = 6.dp.toPx()
    val tx = if (right) x - gap - maxOf(a.size.width, b.size.width) else x + barW + gap
    val ty = cy - h / 2f
    drawText(a, topLeft = Offset(if (right) x - gap - a.size.width else tx, ty))
    drawText(b, topLeft = Offset(if (right) x - gap - b.size.width else tx, ty + a.size.height))
}
