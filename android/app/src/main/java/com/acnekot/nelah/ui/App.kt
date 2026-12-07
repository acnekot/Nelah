package com.acnekot.nelah.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acnekot.nelah.core.CoreManager
import com.acnekot.nelah.core.Phase
import kotlinx.coroutines.delay
import java.util.Calendar

/** 0 首页 1 代理 2 连接 3 订阅 4 设置 */
private val TABS: List<Pair<ImageVector, String>> = listOf(
    Icons.Outlined.Speed to "首页", Icons.Outlined.Language to "代理", Icons.Outlined.Hub to "连接",
    Icons.Outlined.Description to "订阅", Icons.Outlined.Settings to "设置",
)
const val TAB_PROFILES = 3

@Composable
fun App(vm: MainViewModel, onToggle: () -> Unit, onPickImage: () -> Unit, onImportFile: () -> Unit) {
    val tab by vm.tab.collectAsState()
    val snack = remember { SnackbarHostState() }
    val msg by vm.toast.collectAsState()
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.toast.value = null } }
    Box(Modifier.fillMaxSize().background(C.rail)) {
        Row(Modifier.fillMaxSize()) {
            Rail(tab) { vm.tab.value = it }
            Box(Modifier.width(1.dp).fillMaxHeight().background(C.rule))
            Box(Modifier.weight(1f).fillMaxHeight().background(C.bg).systemBarsPadding()) {
                AnimatedContent(tab, transitionSpec = {
                    // 往下的页从下方滑入，往上的页从上方滑入；淡入淡出很短，避免两页叠在一起发虚
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInVertically(tween(320, easing = EaseOutCubic)) { it / 14 * dir } + fadeIn(tween(220, 60)))
                        .togetherWith(slideOutVertically(tween(200)) { -it / 24 * dir } + fadeOut(tween(120)))
                }, label = "tab") { t ->
                    when (t) {
                        0 -> HomeScreen(vm, onToggle)
                        1 -> ProxiesScreen(vm)
                        2 -> ConnectionsScreen(vm)
                        TAB_PROFILES -> ProfilesScreen(vm, onImportFile)
                        else -> SettingsScreen(vm, onPickImage)
                    }
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).systemBarsPadding().padding(start = 84.dp, end = 12.dp, bottom = 20.dp)) { d -> Toast(d.visuals.message) }
    }
}

/** 桌面版的提示条：深色方块，左边一个状态圆点 */
@Composable
private fun Toast(text: String) {
    val bad = listOf("失败", "错误", "没有", "不是", "不能", "超时", "找不到", "拒绝").any { it in text }
    Row(Modifier.widthIn(max = 480.dp).fillMaxWidth().background(if (C.dark) Color(0xFF15161A) else Color(0xFF0E1117)).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(18.dp).clip(CircleShape).background(if (bad) C.bad else C.green), contentAlignment = Alignment.Center) {
            Text(if (bad) "!" else "✓", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Rail(tab: Int, onTab: (Int) -> Unit) {
    val st by CoreManager.state.collectAsState()
    var now by remember { mutableStateOf(Calendar.getInstance()) }
    LaunchedEffect(Unit) { while (true) { now = Calendar.getInstance(); delay(1000L * (60 - now.get(Calendar.SECOND)).coerceAtLeast(1)) } }
    Column(Modifier.width(84.dp).fillMaxHeight().systemBarsPadding().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(48.dp))
        val big = androidx.compose.ui.text.TextStyle(fontFamily = Inter, fontFeatureSettings = TNUM, fontSize = 44.sp, fontWeight = FontWeight.ExtraBold, color = C.ink, letterSpacing = (-1.5).sp, textAlign = TextAlign.Center)
        Text("%02d".format(now.get(Calendar.HOUR_OF_DAY)), style = big, modifier = Modifier.semantics { contentDescription = "现在 ${now.get(Calendar.HOUR_OF_DAY)} 点 ${now.get(Calendar.MINUTE)} 分" })
        Box(Modifier.padding(vertical = 8.dp).width(26.dp).height(3.dp).background(C.brand))
        Text("%02d".format(now.get(Calendar.MINUTE)), style = big)
        Spacer(Modifier.height(22.dp))
        val (label, color) = when (st.phase) {
            Phase.Running -> (if (st.route == "root") "ROOT" else "VPN") to C.ok
            Phase.Starting -> "···" to C.warn
            Phase.Error -> "ERR" to C.bad
            else -> "OFF" to C.mute
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
        }
        Spacer(Modifier.weight(1f))
        val ind by animateDpAsState(60.dp * tab, spring(dampingRatio = 0.8f, stiffness = 450f), label = "rail")
        Box(Modifier.fillMaxWidth().height(60.dp * TABS.size)) {
            // 选中块：滑到新选中的那一项
            Row(Modifier.offset(y = ind).fillMaxWidth().height(60.dp).background(C.pl)) { Box(Modifier.width(3.dp).fillMaxHeight().background(C.brand)) }
            Column {
                TABS.forEachIndexed { i, (icon, name) ->
                    val on = i == tab
                    Column(
                        Modifier.fillMaxWidth().height(60.dp).clickable(role = Role.Tab) { onTab(i) }.semantics { selected = on; contentDescription = name },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                    ) {
                        val c by androidx.compose.animation.animateColorAsState(if (on) C.pp else C.ink3, tween(250), label = "c")
                        Icon(icon, null, tint = c, modifier = Modifier.size(24.dp))
                        Text(name, color = c, fontSize = 10.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
    }
}
