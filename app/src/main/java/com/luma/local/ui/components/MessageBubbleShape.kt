package com.luma.local.ui.components

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.luma.local.ui.theme.LumaRadius

/** A small curved tail, mirrored for incoming messages. The body stays opaque and readable. */
class MessageBubbleShape(private val outgoing: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val unit = with(density) { 1.dp.toPx() }
        val tail = 5f * unit
        val right = w - tail
        val r = minOf(with(density) { LumaRadius.md.toPx() }, h / 2f, (w - tail) / 2f)
        fun x(value: Float) = if (outgoing) value else w - value
        val path = Path().apply {
            moveTo(x(r), 0f)
            lineTo(x(right - r), 0f)
            quadraticBezierTo(x(right), 0f, x(right), r)
            lineTo(x(right), (h - 13f * unit).coerceAtLeast(r))
            cubicTo(x(right), h - 6f * unit, x(right + 2f * unit), h - 3f * unit, x(w), h - 2f * unit)
            cubicTo(x(w - 5f * unit), h, x(w - 11f * unit), h - unit, x(right - 13f * unit), h - 5f * unit)
            quadraticBezierTo(x(right - 17f * unit), h, x(right - r), h)
            lineTo(x(r), h)
            quadraticBezierTo(x(0f), h, x(0f), h - r)
            lineTo(x(0f), r)
            quadraticBezierTo(x(0f), 0f, x(r), 0f)
            close()
        }
        return Outline.Generic(path)
    }
}
