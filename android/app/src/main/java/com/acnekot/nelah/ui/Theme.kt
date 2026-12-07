package com.acnekot.nelah.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acnekot.nelah.R

/**
 * 和桌面版同一套设计：灰色暗色 / 浅色两套皮肤、主色 #1A4BE0、直角、Inter 字体（中文用系统字体）。
 * 颜色在 Activity 创建时按系统深浅色定下来（切换深浅色时 Activity 会重建）。
 */
object C {
    var dark = true
    private fun c(d: Long, l: Long) = Color(if (dark) d else l)
    val bg get() = c(0xFF2A2C31, 0xFFECEEF2)
    val rail get() = c(0xFF222428, 0xFFE2E5EA)
    val panel get() = c(0xFF33363C, 0xFFFFFFFF)
    val tile get() = c(0xFF3C3F46, 0xFFF3F4F7)
    val tileHi get() = c(0xFF464951, 0xFFE9EBF0)
    val rule get() = if (dark) Color(0x21FFFFFF) else Color(0xFFDCDFE5)
    val rule2 get() = if (dark) Color(0x14FFFFFF) else Color(0xFFE7E9EE)
    val ink get() = c(0xFFF1F3F6, 0xFF0E1117)
    val ink2 get() = c(0xFFD8DBE1, 0xFF2E333D)
    val ink3 get() = c(0xFFACB1BC, 0xFF4A505D)
    val mute get() = c(0xFF8A8F9A, 0xFF767C88)
    val brand = Color(0xFF1A4BE0)
    /** 文字 / 图标用的主色：暗色下调亮一些 */
    val pp get() = c(0xFF7591EC, 0xFF1A4BE0)
    /** 主色浅底（选中项背景） */
    val pl get() = c(0xFF2C3C6D, 0xFFDCE4FB)
    val ok get() = c(0xFF3FB872, 0xFF157A3E)
    val warn get() = c(0xFFE3A02B, 0xFFC77700)
    val bad get() = c(0xFFEF5350, 0xFFC42B2B)
    val onBrand = Color.White
    /** 拓扑各列的颜色，和桌面版一致 */
    val teal = Color(0xFF14B8A6)
    val amber = Color(0xFFF59E0B)
    val violet = Color(0xFFA855F7)
    val blue = Color(0xFF5B8DEF)
    val green = Color(0xFF3FB872)
}

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
    Font(R.font.inter_extrabold, FontWeight.ExtraBold),
    Font(R.font.inter_extrabold, FontWeight.Black),
)

/** 数字等宽，速度、延迟跳动时不晃 */
const val TNUM = "tnum"

fun latColor(ms: Int?): Color = when {
    ms == null -> C.mute
    ms <= 0 -> C.bad
    ms < 300 -> C.ok
    ms < 600 -> C.warn
    else -> C.bad
}

@Composable
fun NelahTheme(dark: Boolean = C.dark, content: @Composable () -> Unit) {
    C.dark = dark
    val base = TextStyle(fontFamily = Inter, fontFeatureSettings = TNUM)
    val t = Typography()
    val typo = Typography(
        displayLarge = t.displayLarge.merge(base), displayMedium = t.displayMedium.merge(base), displaySmall = t.displaySmall.merge(base),
        headlineLarge = t.headlineLarge.merge(base), headlineMedium = t.headlineMedium.merge(base), headlineSmall = t.headlineSmall.merge(base),
        titleLarge = t.titleLarge.merge(base), titleMedium = t.titleMedium.merge(base), titleSmall = t.titleSmall.merge(base),
        bodyLarge = t.bodyLarge.merge(base), bodyMedium = t.bodyMedium.merge(base), bodySmall = t.bodySmall.merge(base),
        labelLarge = t.labelLarge.merge(base), labelMedium = t.labelMedium.merge(base), labelSmall = t.labelSmall.merge(base),
    )
    val scheme = if (dark) darkColorScheme(
        primary = C.brand, onPrimary = Color.White, primaryContainer = C.pl, onPrimaryContainer = C.ink,
        background = C.bg, onBackground = C.ink, surface = C.panel, onSurface = C.ink, surfaceVariant = C.tile, onSurfaceVariant = C.ink3,
        surfaceContainerHigh = C.panel, surfaceContainer = C.panel, surfaceContainerHighest = C.tile, outline = C.mute, outlineVariant = C.rule, error = C.bad,
    ) else lightColorScheme(
        primary = C.brand, onPrimary = Color.White, primaryContainer = C.pl, onPrimaryContainer = C.ink,
        background = C.bg, onBackground = C.ink, surface = C.panel, onSurface = C.ink, surfaceVariant = C.tile, onSurfaceVariant = C.ink3,
        surfaceContainerHigh = C.panel, surfaceContainer = C.panel, surfaceContainerHighest = C.tile, outline = C.mute, outlineVariant = C.rule, error = C.bad,
    )
    val r0 = androidx.compose.foundation.shape.RoundedCornerShape(0.dp)
    val sq = Shapes(extraSmall = r0, small = r0, medium = r0, large = r0, extraLarge = r0)
    MaterialTheme(colorScheme = scheme, typography = typo, shapes = sq) {
        CompositionLocalProvider(LocalTextStyle provides base.copy(color = C.ink)) { content() }
    }
}

/* ---------------- 通用组件（对应桌面版的 .btn / .tag / .seg / 开关 / 面板） ---------------- */

/** 页面大标题，下面一行小字说明 */
@Composable
fun Title(text: String, sub: String? = null) {
    Column(Modifier.padding(top = 20.dp, bottom = 16.dp)) {
        Text(text, color = C.ink, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp)
        if (sub != null) Text(sub, color = C.ink3, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

/** 面板：白 / 灰底、直角、细边，顶部可带图标方块和标题（桌面版首页卡片的样子） */
@Composable
fun Panel(title: String? = null, icon: ImageVector? = null, modifier: Modifier = Modifier, action: (@Composable RowScope.() -> Unit)? = null, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().background(C.panel).border(1.dp, C.rule2)) {
        if (title != null) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Box(Modifier.size(32.dp).border(1.dp, C.rule), contentAlignment = Alignment.Center) { Icon(icon, null, tint = C.pp, modifier = Modifier.size(17.dp)) }
                    Spacer(Modifier.width(12.dp))
                }
                Text(title, color = C.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                action?.invoke(this)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(C.rule2))
        }
        content()
    }
}

/** 带编号的小节标题：「一 代理模式」 */
@Composable
fun SectionHead(no: Int, title: String, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(cn(no), color = C.pp, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.width(10.dp))
        Text(title, color = C.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
        trailing?.invoke(this)
    }
}

fun cn(n: Int) = listOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十").getOrElse(n) { n.toString() }

/** 小方框标签：Trojan / UDP / Selector */
@Composable
fun Tag(text: String, color: Color = C.ink3, fill: Color = C.tile) {
    Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.background(fill).padding(horizontal = 6.dp, vertical = 2.dp))
}

enum class Kind { Primary, Plain, Danger, Ghost }

/** 直角按钮 */
@Composable
fun Btn(text: String, modifier: Modifier = Modifier, kind: Kind = Kind.Plain, icon: ImageVector? = null, enabled: Boolean = true, height: Dp = 44.dp, onClick: () -> Unit) {
    val (bg, fg, bd) = when (kind) {
        Kind.Primary -> Triple(C.brand, Color.White, Color.Transparent)
        Kind.Danger -> Triple(C.bad, Color.White, Color.Transparent)
        Kind.Plain -> Triple(C.tile, C.ink, C.rule)
        Kind.Ghost -> Triple(Color.Transparent, C.pp, Color.Transparent)
    }
    Row(
        modifier.height(height).background(if (enabled) bg else C.tile).border(BorderStroke(1.dp, if (enabled) bd else C.rule2))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        val c = if (enabled) fg else C.mute
        if (icon != null) { Icon(icon, null, tint = c, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, color = c, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** 分段选择：选中项蓝底白字带对勾，蓝块会滑到新选中的位置（桌面版 .seg） */
@Composable
fun Seg(options: List<Pair<String, String>>, value: String, modifier: Modifier = Modifier, height: Dp = 44.dp, onPick: (String) -> Unit) {
    val idx = options.indexOfFirst { it.first == value }.coerceAtLeast(0)
    val pos by androidx.compose.animation.core.animateFloatAsState(idx.toFloat(), androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 500f), label = "seg")
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth().background(C.tile).border(1.dp, C.rule).padding(3.dp)) {
        val w = maxWidth / options.size
        Box(Modifier.offset(x = w * pos).size(w, height - 6.dp).background(C.brand))
        Row(Modifier.fillMaxWidth()) {
            options.forEach { (k, l) ->
                val on = k == value
                Row(
                    Modifier.weight(1f).height(height - 6.dp).clickable(role = Role.RadioButton) { onPick(k) },
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (on) { Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(5.dp)) }
                    Text(l, color = if (on) Color.White else C.ink2, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

/** 方形开关：开为蓝底、白色方块在右（桌面版的开关） */
@Composable
fun SqSwitch(on: Boolean, enabled: Boolean = true) {
    val track = if (!enabled) C.tile else if (on) C.brand else C.tile
    Box(Modifier.size(width = 50.dp, height = 28.dp).background(track).border(1.dp, if (on && enabled) C.brand else C.rule).padding(4.dp)) {
        Box(Modifier.size(20.dp).offset(x = if (on) 22.dp else 0.dp).background(if (on) Color.White else if (enabled) C.ink3 else C.mute))
    }
}

/** 信号格：按延迟亮 1–3 格 */
@Composable
fun Bars(ms: Int?, modifier: Modifier = Modifier) {
    val n = when { ms == null || ms <= 0 -> 0; ms < 300 -> 3; ms < 600 -> 2; else -> 1 }
    val col = latColor(ms)
    Box(modifier.size(14.dp, 12.dp).drawBehind {
        val w = size.width / 4.2f
        for (i in 0 until 3) {
            val h = size.height * (0.4f + 0.3f * i)
            drawRect(if (i < n) col else C.mute.copy(alpha = 0.35f), topLeft = Offset(i * w * 1.5f, size.height - h), size = Size(w, h))
        }
    })
}

/** 两端对齐的一行「键 值」 */
@Composable
fun KV(k: String, v: String, vColor: Color = C.ink) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.Top) {
        Text(k, color = C.ink3, fontSize = 13.sp, modifier = Modifier.width(72.dp))
        Text(v, color = vColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
