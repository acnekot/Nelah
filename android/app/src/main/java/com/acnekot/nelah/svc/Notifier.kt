package com.acnekot.nelah.svc

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.acnekot.nelah.R
import com.acnekot.nelah.ui.MainActivity
import io.github.d4viddf.hyperisland_kit.HyperIslandNotification
import io.github.d4viddf.hyperisland_kit.HyperPicture
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoLeft
import io.github.d4viddf.hyperisland_kit.models.PicInfo
import io.github.d4viddf.hyperisland_kit.models.TextInfo

/**
 * 两条通知：
 * - 前台服务通知：点击直达首页（route=home）。
 * - HyperOS 超级岛（焦点通知）：显示代理状态和实时流量，点击回到退出前的页面（不带 route）。
 *   不是小米 HyperOS 3 或没有焦点通知权限时不发，只留前台通知。
 */
object Notifier {
    const val CH_SERVICE = "nelah_service"
    const val CH_ISLAND = "nelah_island"
    const val ID_SERVICE = 1
    const val ID_ISLAND = 2

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_SERVICE, "代理运行状态", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(CH_ISLAND, "超级岛", NotificationManager.IMPORTANCE_DEFAULT).apply { setShowBadge(false); setSound(null, null); enableVibration(false) })
    }

    private fun open(ctx: Context, home: Boolean, req: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (home) i.putExtra(MainActivity.EXTRA_ROUTE, "home")
        return PendingIntent.getActivity(ctx, req, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun stopIntent(ctx: Context) = PendingIntent.getService(ctx, 9, Intent(ctx, ProxyService::class.java).setAction(ProxyService.ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)

    fun speed(b: Long): String {
        val u = listOf("B", "K", "M", "G")
        var v = b.toDouble()
        var i = 0
        while (v >= 1024 && i < 3) { v /= 1024; i++ }
        return if (i == 0) "${b}B/s" else String.format("%.${if (v >= 100) 0 else 1}f%s/s", v, u[i])
    }

    fun service(ctx: Context, title: String, text: String): Notification =
        Notification.Builder(ctx, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open(ctx, home = true, req = 1))
            .addAction(Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_stat), "停止", stopIntent(ctx)).build())
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()

    fun islandSupported(ctx: Context) = runCatching { HyperIslandNotification.isSupported(ctx) }.getOrDefault(false)

    /** 发 / 更新超级岛 */
    fun island(ctx: Context, node: String, mode: String, up: Long, down: Long) {
        if (!islandSupported(ctx)) return
        val logo = Icon.createWithResource(ctx, R.drawable.ic_stat)
        val b = HyperIslandNotification.Builder(ctx, "nelah_proxy", "Nelah · $node")
            .addPicture(HyperPicture("logo", logo))
            .setEnableFloat(false)
            .setIslandFirstFloat(false)
            .setIslandConfig(priority = 2, highlightColor = "#5B83FF")
            .setBaseInfo(title = node, content = "↑ ${speed(up)}   ↓ ${speed(down)}", subTitle = mode, pictureKey = "logo")
            .setBigIslandInfo(
                left = ImageTextInfoLeft(type = 1, picInfo = PicInfo(type = 1, pic = "logo"), textInfo = TextInfo(title = node.take(10), content = mode)),
                centerText = TextInfo(title = "↓ ${speed(down)}", content = "↑ ${speed(up)}", showHighlightColor = true, narrowFont = true),
            )
            .setSmallIsland("logo")
        val n = Notification.Builder(ctx, CH_ISLAND)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Nelah · $node")
            .setContentText("↑ ${speed(up)}  ↓ ${speed(down)}")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open(ctx, home = false, req = 2))
            .build()
        n.extras.putAll(b.buildResourceBundle())
        n.extras.putString("miui.focus.param", b.buildJsonParam())
        ctx.getSystemService(NotificationManager::class.java).notify(ID_ISLAND, n)
    }

    fun cancelIsland(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).cancel(ID_ISLAND)
}
