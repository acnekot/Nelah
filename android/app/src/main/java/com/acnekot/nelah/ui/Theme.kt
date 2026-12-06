package com.acnekot.nelah.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 和桌面版同一套灰色暗色 + 主色蓝 */
object C {
    val bg = Color(0xFF1B1C20)
    val rail = Color(0xFF141518)
    val panel = Color(0xFF26282E)
    val tile = Color(0xFF30333A)
    val tileHi = Color(0xFF3A3D45)
    val ink = Color(0xFFF1F3F6)
    val ink2 = Color(0xFFD3D7DF)
    val ink3 = Color(0xFFA2A8B4)
    val mute = Color(0xFF7E8490)
    val brand = Color(0xFF1A4BE0)
    val pp = Color(0xFF7C9BFF)
    val pl = Color(0xFF2A3A6E)
    val ok = Color(0xFF3FCB7E)
    val warn = Color(0xFFF2B33D)
    val bad = Color(0xFFFF6B6B)
    val stop = Color(0xFF5A3B44)
    val stopInk = Color(0xFFFFB4C0)
}

fun latColor(ms: Int?): Color = when {
    ms == null -> C.ink3
    ms <= 0 -> C.bad
    ms < 300 -> C.ok
    ms < 600 -> C.warn
    else -> C.bad
}

@Composable
fun NelahTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.pp, onPrimary = Color(0xFF0B1A4A), primaryContainer = C.pl, onPrimaryContainer = C.ink,
            background = C.bg, onBackground = C.ink, surface = C.panel, onSurface = C.ink,
            surfaceVariant = C.tile, onSurfaceVariant = C.ink3, surfaceContainerHigh = C.panel, surfaceContainer = C.panel,
            outline = C.mute, error = C.bad,
        ),
        content = content,
    )
}
