package com.acnekot.nelah.ui

import android.Manifest
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.acnekot.nelah.core.SettingsStore
import com.acnekot.nelah.svc.ProxyService
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val vpnPerm = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) ProxyService.start(this) else vm.toast.value = "没有允许建立 VPN 连接"
    }
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) runCatching {
            // 每次换一个文件名，界面才会重新读图；旧图删掉
            val f = File(filesDir, "wallpaper-${System.currentTimeMillis()}.jpg")
            contentResolver.openInputStream(uri)!!.use { inp -> f.outputStream().use { inp.copyTo(it) } }
            val old = SettingsStore.value.wallpaper
            SettingsStore.update { it.copy(wallpaper = f.path) }
            old?.let { File(it).delete() }
            vm.toast.value = "首页图片已更换"
        }.onFailure { vm.toast.value = "读取图片失败：${it.message}" }
    }
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            val text = contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "本地配置"
            vm.importProfile(name, text)
        }.onFailure { vm.toast.value = "读取文件失败：${it.message}" }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        handle(intent)
        setContent {
            NelahTheme(androidx.compose.foundation.isSystemInDarkTheme()) {
                App(
                    vm,
                    onToggle = { toggle() },
                    onPickImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onImportFile = { importFile.launch(arrayOf("*/*")) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /**
     * 代理通知带 route=home → 回首页；超级岛的通知不带 route → 保持退出前的页面。
     * clash://install-config?url=... → 打开订阅页并填好链接。
     */
    private fun handle(i: Intent?) {
        if (i?.getStringExtra(EXTRA_ROUTE) == "home") vm.tab.value = 0
        val data = i?.data
        if (data != null && (data.scheme == "clash" || data.scheme == "mihomo")) {
            data.getQueryParameter("url")?.let { pendingImport.value = it; vm.tab.value = TAB_PROFILES }
        }
    }

    private fun toggle() {
        if (ProxyService.running.value) return ProxyService.stop(this)
        if (SettingsStore.value.routeMode == "vpn") {
            val need = VpnService.prepare(this)
            if (need != null) return vpnPerm.launch(need)
        }
        ProxyService.start(this)
    }

    companion object {
        const val EXTRA_ROUTE = "route"
    }
}
