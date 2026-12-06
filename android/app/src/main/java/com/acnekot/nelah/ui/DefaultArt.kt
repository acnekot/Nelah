package com.acnekot.nelah.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 首页卡片默认图：原创图案。深蓝渐变底 + 放大的 Nelah 猫头 + 同心圆和点阵，
 * 像一张路由图。用户可以在设置里换成自己的图片。
 */
@Composable
fun DefaultArt(modifier: Modifier = Modifier, phase: Float = 0f) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.linearGradient(listOf(Color(0xFF0E1E5C), Color(0xFF1A4BE0), Color(0xFF4F7BFF)), start = Offset(0f, h), end = Offset(w, 0f)))
        // 点阵
        val step = w / 14f
        var y = step / 2
        while (y < h) {
            var x = step / 2
            while (x < w) {
                drawCircle(Color.White.copy(alpha = 0.08f), radius = step * 0.06f, center = Offset(x, y))
                x += step
            }
            y += step
        }
        // 同心圆（信号）
        val c = Offset(w * 0.78f, h * 0.22f)
        for (i in 1..6) drawCircle(Color.White.copy(alpha = 0.10f - i * 0.012f), radius = w * 0.11f * i, center = c, style = Stroke(width = w * 0.006f))
        // 绕圈的节点
        for (i in 0 until 7) {
            val a = (i / 7f * 2 * PI + phase).toFloat()
            val r = w * 0.33f
            drawCircle(Color.White.copy(alpha = 0.55f), radius = w * 0.012f, center = Offset(c.x + cos(a) * r, c.y + sin(a) * r))
        }
        // 大猫头（logo 放大、略微倾斜）
        val s = w * 0.92f / 1024f
        rotate(-8f, pivot = Offset(w * 0.42f, h * 0.62f)) {
            val ox = w * 0.42f - 512f * s
            val oy = h * 0.66f - 512f * s
            fun p(x: Float, y: Float) = Offset(ox + x * s, oy + y * s)
            val head = Path().apply {
                moveTo(p(184f, 336f).x, p(184f, 336f).y)
                lineTo(p(184f, 136f).x, p(184f, 136f).y); lineTo(p(380f, 336f).x, p(380f, 336f).y)
                lineTo(p(644f, 336f).x, p(644f, 336f).y); lineTo(p(840f, 136f).x, p(840f, 136f).y)
                lineTo(p(840f, 840f).x, p(840f, 840f).y); lineTo(p(184f, 840f).x, p(184f, 840f).y); close()
            }
            drawPath(head, Color.White.copy(alpha = 0.16f))
            drawPath(head, Color.White.copy(alpha = 0.35f), style = Stroke(width = w * 0.008f))
            drawRect(Color.White.copy(alpha = 0.55f), topLeft = p(304f, 508f), size = Size(320f * s, 72f * s))
            val arrow = Path().apply { moveTo(p(612f, 432f).x, p(612f, 432f).y); lineTo(p(760f, 544f).x, p(760f, 544f).y); lineTo(p(612f, 656f).x, p(612f, 656f).y); close() }
            drawPath(arrow, Color.White.copy(alpha = 0.55f))
            drawRect(Color.White.copy(alpha = 0.35f), topLeft = p(304f, 660f), size = Size(196f * s, 72f * s))
        }
    }
}
