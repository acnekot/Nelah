package com.acnekot.nelah.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acnekot.nelah.core.CoreManager
import com.acnekot.nelah.core.Root
import com.acnekot.nelah.core.Settings
import com.acnekot.nelah.core.SettingsStore
import com.acnekot.nelah.svc.Notifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Section(no: Int, title: String, content: @Composable () -> Unit) {
    SectionHead(no, title)
    Column(Modifier.fillMaxWidth().background(C.panel).border(1.dp, C.rule2)) { content() }
}

@Composable
private fun Line() = Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(C.rule2))

@Composable
private fun RowText(title: String, sub: String?, enabled: Boolean, modifier: Modifier) {
    Column(modifier) {
        Text(title, color = if (enabled) C.ink else C.mute, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (sub != null) Text(sub, color = C.ink3, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun SwitchRow(title: String, sub: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Switch) { onChange(!on) }.padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title, sub, enabled, Modifier.weight(1f))
        Text(if (on) "已开启" else "已关闭", color = if (on && enabled) C.pp else C.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp))
        SqSwitch(on, enabled)
    }
    Line()
}

@Composable
private fun PickRow(title: String, sub: String?, value: String, options: List<Pair<String, String>>, enabled: Boolean = true, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        RowText(title, sub, enabled, Modifier.weight(1f))
        Box {
            Row(
                Modifier.background(C.tile).border(1.dp, C.rule).clickable(enabled = enabled, role = Role.DropdownList) { open = true }.padding(start = 12.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(options.firstOrNull { it.first == value }?.second ?: value, color = C.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Icon(Icons.Outlined.ExpandMore, null, tint = C.ink3, modifier = Modifier.padding(start = 6.dp).size(18.dp))
            }
            DropdownMenu(open, { open = false }, containerColor = C.panel) { options.forEach { (k, l) -> DropdownMenuItem(text = { Text(l, fontWeight = if (k == value) FontWeight.Bold else FontWeight.Normal, color = if (k == value) C.pp else C.ink) }, onClick = { open = false; onPick(k) }) } }
        }
    }
    Line()
}

@Composable
private fun NavRow(title: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        RowText(title, null, enabled, Modifier.weight(1f))
        Text(value, color = C.ink3, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp).weight(1f, fill = false))
        Icon(Icons.Outlined.ChevronRight, null, tint = C.ink3, modifier = Modifier.size(18.dp))
    }
    Line()
}

@Composable
fun SettingsScreen(vm: MainViewModel, onPickImage: () -> Unit) {
    val s by SettingsStore.state.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf<String?>(null) }
    var apps by remember { mutableStateOf(false) }
    val root = s.routeMode == "root"
    val net: ((Settings) -> Settings) -> Unit = { vm.applyNetwork(it) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
        Title("设置", "改网络相关的设置会自动重新连接")
        Section(1, "代理模式") {
            PickRow("路由系统流量", "选择用什么方式接管系统流量", s.routeMode, listOf("vpn" to "VPN", "root" to "Root TUN")) { m ->
                if (m == "root") scope.launch {
                    val ok = withContext(Dispatchers.IO) { Root.available() }
                    if (ok) net { it.copy(routeMode = "root") } else vm.toast.value = "没有拿到 root 权限：请在 Magisk / KernelSU / APatch 里允许 Nelah"
                } else net { it.copy(routeMode = "vpn") }
            }
        }
        Section(2, "服务设置") {
            SwitchRow("绕过私有网络", "局域网和本机地址不走代理", s.bypassPrivate) { v -> net { it.copy(bypassPrivate = v) } }
            SwitchRow("DNS 劫持", "所有 DNS 请求交给 Nelah 处理", s.dnsHijack) { v -> net { it.copy(dnsHijack = v) } }
            SwitchRow("启用 IPv6", "IPv6 流量也走代理", s.ipv6) { v -> net { it.copy(ipv6 = v) } }
            PickRow("TUN 协议栈", null, s.stack, listOf("mixed" to "Mixed", "gvisor" to "gVisor", "system" to "System")) { v -> net { it.copy(stack = v) } }
            NavRow("接口名称", s.tunName, enabled = root) { edit = "tun" }
            NavRow("MTU", s.mtu.toString()) { edit = "mtu" }
            SwitchRow("自动路由", if (root) "自动添加转发需要的路由" else "VPN 模式下由系统负责路由", s.autoRoute, enabled = root) { v -> net { it.copy(autoRoute = v) } }
            SwitchRow("严格路由", "只允许命中的流量经过 Root TUN", s.strictRoute, enabled = root && s.autoRoute) { v -> net { it.copy(strictRoute = v) } }
            SwitchRow("自动重定向", "用 iptables / nftables 重定向 TCP，性能更好", s.autoRedirect, enabled = root && s.autoRoute) { v -> net { it.copy(autoRedirect = v) } }
            NavRow("不走代理的应用", if (s.bypassApps.isEmpty()) "没有" else "${s.bypassApps.size} 个应用") { apps = true }
        }
        Section(3, "出站") {
            PickRow("出站模式", null, s.mode, listOf("rule" to "规则", "global" to "全局", "direct" to "直连")) { vm.setMode(it) }
            SwitchRow("局域网连接", "允许同一局域网的设备用手机当代理（端口 ${s.mixedPort}）", s.allowLan) { v -> net { it.copy(allowLan = v) } }
        }
        Section(4, "外观与通知") {
            NavRow("首页图片", if (s.wallpaper == null) "默认图案" else "自定义图片", onClick = onPickImage)
            if (s.wallpaper != null) NavRow("恢复默认图案", "") { SettingsStore.update { it.copy(wallpaper = null) } }
            val island = remember { Notifier.islandSupported(ctx) }
            SwitchRow("超级岛", if (island) "在 HyperOS 超级岛上显示代理状态和实时流量" else "这台设备不支持超级岛，或没有给 Nelah 焦点通知权限", s.island, enabled = island) { v -> SettingsStore.update { it.copy(island = v) } }
        }
        Section(5, "关于") {
            val st by CoreManager.state.collectAsState()
            NavRow("Nelah ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName}", "mihomo v1.19.34 · ${if (st.route == "root") "Root TUN" else "VPN"}") {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/acnekot/Nelah")))
            }
        }
        Spacer(Modifier.height(32.dp))
    }

    edit?.let { k ->
        var v by remember(k) { mutableStateOf(if (k == "mtu") s.mtu.toString() else s.tunName) }
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text(if (k == "mtu") "MTU" else "接口名称") },
            text = { OutlinedTextField(v, { v = it }, singleLine = true, supportingText = { Text(if (k == "mtu") "1280 – 9000，一般 1500；遇到大文件卡住可以调小" else "字母、数字、- 和 _，最多 15 个字符") }) },
            confirmButton = { Btn("保存", kind = Kind.Primary) { edit = null; if (k == "mtu") v.toIntOrNull()?.let { m -> net { it.copy(mtu = m) } } else net { it.copy(tunName = v) } } },
            dismissButton = { Btn("取消") { edit = null } },
        )
    }
    if (apps) AppsDialog(s.bypassApps, onDone = { sel -> apps = false; if (sel != null) net { it.copy(bypassApps = sel) } })
}

@Composable
private fun AppsDialog(selected: Set<String>, onDone: (Set<String>?) -> Unit) {
    val ctx = LocalContext.current
    var sel by remember { mutableStateOf(selected) }
    var q by remember { mutableStateOf("") }
    val list = remember {
        val pm = ctx.packageManager
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null && it.packageName != ctx.packageName }
            .map { it.packageName to pm.getApplicationLabel(it).toString() }
            .sortedBy { it.second }
    }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text("不走代理的应用") },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text("搜索") }, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 420.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                    items(list.filter { q.isBlank() || it.second.contains(q, true) || it.first.contains(q, true) }, key = { it.first }) { (pkg, label) ->
                        Row(Modifier.fillMaxWidth().clickable { sel = if (pkg in sel) sel - pkg else sel + pkg }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(pkg in sel, null, colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = C.brand))
                            Column(Modifier.padding(start = 6.dp)) {
                                Text(label, fontSize = 15.sp)
                                Text(pkg, fontSize = 11.sp, color = C.ink3)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { Btn("保存（${sel.size}）", kind = Kind.Primary) { onDone(sel) } },
        dismissButton = { Btn("取消") { onDone(null) } },
    )
}
