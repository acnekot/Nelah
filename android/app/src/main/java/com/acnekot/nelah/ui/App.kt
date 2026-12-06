package com.acnekot.nelah.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acnekot.nelah.core.CoreManager
import com.acnekot.nelah.core.Phase
import kotlinx.coroutines.delay
import java.util.Calendar

private val TABS: List<Pair<ImageVector, String>> = listOf(Icons.Outlined.Speed to "首页", Icons.Outlined.SwapVert to "代理", Icons.Outlined.Description to "订阅", Icons.Outlined.Settings to "设置")

@Composable
fun App(vm: MainViewModel, onToggle: () -> Unit, onPickImage: () -> Unit, onImportFile: () -> Unit) {
    val tab by vm.tab.collectAsState()
    val snack = remember { SnackbarHostState() }
    val msg by vm.toast.collectAsState()
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.toast.value = null } }
    Box(Modifier.fillMaxSize().background(C.rail)) {
        Row(Modifier.fillMaxSize()) {
            Rail(tab) { vm.tab.value = it }
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp)).background(C.bg).systemBarsPadding()) {
                AnimatedContent(tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { t ->
                    when (t) {
                        0 -> HomeScreen(vm, onToggle)
                        1 -> ProxiesScreen(vm)
                        2 -> ProfilesScreen(vm, onImportFile)
                        else -> SettingsScreen(vm, onPickImage)
                    }
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(start = 88.dp, bottom = 96.dp))
    }
}

@Composable
private fun Rail(tab: Int, onTab: (Int) -> Unit) {
    val st by CoreManager.state.collectAsState()
    var now by remember { mutableStateOf(Calendar.getInstance()) }
    LaunchedEffect(Unit) { while (true) { now = Calendar.getInstance(); delay(1000L * (60 - now.get(Calendar.SECOND)).coerceAtLeast(1)) } }
    Column(Modifier.width(88.dp).fillMaxHeight().systemBarsPadding().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(56.dp))
        val big = androidx.compose.ui.text.TextStyle(fontSize = 46.sp, fontWeight = FontWeight.Black, color = C.ink2, letterSpacing = (-1).sp, textAlign = TextAlign.Center)
        Text("%02d".format(now.get(Calendar.HOUR_OF_DAY)), style = big, modifier = Modifier.semantics { contentDescription = "现在 ${now.get(Calendar.HOUR_OF_DAY)} 点 ${now.get(Calendar.MINUTE)} 分" })
        Box(Modifier.padding(vertical = 10.dp).width(28.dp).height(2.dp).background(C.mute))
        Text("%02d".format(now.get(Calendar.MINUTE)), style = big)
        Spacer(Modifier.height(26.dp))
        val (label, color) = when (st.phase) {
            Phase.Running -> (if (st.route == "root") "ROOT" else "VPN") to C.pp
            Phase.Starting -> "···" to C.warn
            Phase.Error -> "ERR" to C.bad
            else -> "OFF" to C.mute
        }
        Text(label, color = color, fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.weight(1f))
        TABS.forEachIndexed { i, (icon, name) ->
            val on = i == tab
            IconButton(
                onClick = { onTab(i) },
                modifier = Modifier.padding(vertical = 6.dp).size(56.dp),
                colors = IconButtonDefaults.iconButtonColors(containerColor = if (on) C.pl else androidx.compose.ui.graphics.Color.Transparent, contentColor = if (on) C.ink else C.ink3),
            ) { Icon(icon, contentDescription = name, modifier = Modifier.size(28.dp)) }
        }
    }
}
