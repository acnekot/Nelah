package com.acnekot.nelah.svc

import android.net.VpnService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.acnekot.nelah.core.SettingsStore

/** 下拉快捷开关 */
class QuickTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()
        if (ProxyService.running.value) {
            ProxyService.stop(this)
        } else if (SettingsStore.value.routeMode == "vpn" && VpnService.prepare(this) != null) {
            // 还没授权 VPN：打开主界面去授权
            val i = android.content.Intent(this, com.acnekot.nelah.ui.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            if (android.os.Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 0, i, android.app.PendingIntent.FLAG_IMMUTABLE)) else @Suppress("DEPRECATION") startActivityAndCollapse(i)
            return
        } else {
            ProxyService.start(this)
        }
        refresh(!ProxyService.running.value)
    }

    private fun refresh(on: Boolean = ProxyService.running.value) {
        qsTile?.apply {
            state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "Nelah"
            updateTile()
        }
    }
}
