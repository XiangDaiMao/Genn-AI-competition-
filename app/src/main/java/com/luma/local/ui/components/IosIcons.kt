package com.luma.local.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Original vector drawings with consistent, light strokes for the floating controls.
 *
 * 风格锁定：24 viewport、`strokeLineWidth = 1.8f`、圆头圆角、仅描边不填充。
 * 新增图标只能按此风格手绘，禁止混入 Material Icons（语音会话模块为唯一例外）。
 */
object IosIcons {
    private fun symbol(name: String, block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = block)
        }.build()

    /** Google Material 3 标准返回左箭头（保持全站 1.8dp 轻描边圆角风格）。 */
    val Back = symbol("Back") {
        moveTo(19f, 12f); lineTo(5f, 12f)
        moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f)
    }
    val Chevron = symbol("Chevron") { moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f) }

    /** iOS `pin.fill` 的轻描边版本：会话置顶标记，不额外占一整行文字。 */
    val Pin = symbol("Pin") {
        moveTo(9.4f, 3.2f); lineTo(14.6f, 3.2f)
        moveTo(10.2f, 3.5f); lineTo(9.3f, 9.8f); lineTo(6.4f, 12.7f)
        lineTo(17.6f, 12.7f); lineTo(14.7f, 9.8f); lineTo(13.8f, 3.5f)
        moveTo(12f, 12.7f); lineTo(12f, 20.4f)
    }
    val Plus = symbol("Plus") { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) }
    val Search = symbol("Search") {
        moveTo(18f, 10.5f); curveTo(18f, 14.65f, 14.65f, 18f, 10.5f, 18f)
        curveTo(6.35f, 18f, 3f, 14.65f, 3f, 10.5f); curveTo(3f, 6.35f, 6.35f, 3f, 10.5f, 3f)
        curveTo(14.65f, 3f, 18f, 6.35f, 18f, 10.5f); moveTo(16f, 16f); lineTo(21f, 21f)
    }
    val Compose = symbol("Compose") {
        moveTo(12f, 4f); lineTo(6f, 4f); curveTo(4.3f, 4f, 3f, 5.3f, 3f, 7f)
        lineTo(3f, 18f); curveTo(3f, 19.7f, 4.3f, 21f, 6f, 21f); lineTo(17f, 21f)
        curveTo(18.7f, 21f, 20f, 19.7f, 20f, 18f); lineTo(20f, 12f)
        moveTo(10f, 14f); lineTo(11f, 10f); lineTo(18.8f, 2.2f); lineTo(21.8f, 5.2f)
        lineTo(14f, 13f); close(); moveTo(17f, 4f); lineTo(20f, 7f)
    }
    val Chat = symbol("Chat") {
        moveTo(21f, 11f); curveTo(21f, 6.6f, 17f, 3f, 12f, 3f)
        curveTo(7f, 3f, 3f, 6.6f, 3f, 11f); curveTo(3f, 13.5f, 4.3f, 15.7f, 6.4f, 17.2f)
        lineTo(5f, 21f); lineTo(10f, 18.8f); curveTo(16f, 20f, 21f, 16f, 21f, 11f); close()
    }
    val Photo = symbol("Photo") {
        moveTo(6f, 3f); lineTo(18f, 3f); curveTo(20f, 3f, 21f, 4f, 21f, 6f)
        lineTo(21f, 18f); curveTo(21f, 20f, 20f, 21f, 18f, 21f); lineTo(6f, 21f)
        curveTo(4f, 21f, 3f, 20f, 3f, 18f); lineTo(3f, 6f); curveTo(3f, 4f, 4f, 3f, 6f, 3f); close()
        moveTo(3f, 17f); lineTo(9f, 11f); lineTo(14f, 16f); lineTo(17f, 13f); lineTo(21f, 17f)
        moveTo(16.6f, 7f); lineTo(16.6f, 7.1f)
    }
    val Phone = symbol("Phone") {
        moveTo(7.3f, 3f); lineTo(10f, 7.9f); lineTo(7.7f, 10.2f)
        curveTo(9.1f, 13f, 11f, 14.9f, 13.8f, 16.3f); lineTo(16.1f, 14f)
        lineTo(21f, 16.7f); lineTo(20.4f, 20f); curveTo(20.2f, 21.2f, 18.8f, 21.5f, 17.3f, 21f)
        curveTo(10.4f, 19.1f, 4.9f, 13.6f, 3f, 6.7f); curveTo(2.5f, 5.2f, 2.8f, 3.8f, 4f, 3.6f); close()
    }
    val More = symbol("More") {
        moveTo(5f, 11.6f); lineTo(5f, 12.4f); moveTo(12f, 11.6f); lineTo(12f, 12.4f)
        moveTo(19f, 11.6f); lineTo(19f, 12.4f)
    }
    val ArrowUp = symbol("ArrowUp") {
        moveTo(12f, 19f); lineTo(12f, 5f); moveTo(6f, 11f); lineTo(12f, 5f); lineTo(18f, 11f)
    }
    val Models = symbol("Models") {
        moveTo(12f, 3f); lineTo(21f, 8f); lineTo(12f, 13f); lineTo(3f, 8f); close()
        moveTo(3f, 12f); lineTo(12f, 17f); lineTo(21f, 12f)
        moveTo(3f, 16f); lineTo(12f, 21f); lineTo(21f, 16f)
    }
    val Person = symbol("Person") {
        moveTo(16f, 7f); curveTo(16f, 12.3f, 8f, 12.3f, 8f, 7f)
        curveTo(8f, 1.7f, 16f, 1.7f, 16f, 7f); close()
        moveTo(3f, 21f); curveTo(3f, 11.5f, 21f, 11.5f, 21f, 21f)
    }

    val PersonCircle = symbol("PersonCircle") {
        moveTo(12f, 2f); curveTo(6.5f, 2f, 2f, 6.5f, 2f, 12f)
        curveTo(2f, 17.5f, 6.5f, 22f, 12f, 22f)
        curveTo(17.5f, 22f, 22f, 17.5f, 22f, 12f)
        curveTo(22f, 6.5f, 17.5f, 2f, 12f, 2f); close()
        moveTo(15f, 9f); curveTo(15f, 13f, 9f, 13f, 9f, 9f)
        curveTo(9f, 5f, 15f, 5f, 15f, 9f); close()
        moveTo(5.5f, 19f); curveTo(6.8f, 12.8f, 17.2f, 12.8f, 18.5f, 19f)
    }

    val People = symbol("People") {
        moveTo(15f, 8f); curveTo(15f, 12f, 9f, 12f, 9f, 8f)
        curveTo(9f, 4f, 15f, 4f, 15f, 8f); close()
        moveTo(6f, 20f); curveTo(6f, 12f, 18f, 12f, 18f, 20f)
        moveTo(5f, 6f); curveTo(1f, 6f, 1f, 12f, 5f, 12f)
        moveTo(19f, 6f); curveTo(23f, 6f, 23f, 12f, 19f, 12f)
        moveTo(1f, 19f); curveTo(1f, 16f, 2.5f, 14.5f, 5f, 14.5f)
        moveTo(23f, 19f); curveTo(23f, 16f, 21.5f, 14.5f, 19f, 14.5f)
    }

    val Globe = symbol("Globe") {
        moveTo(12f, 2f); curveTo(6.5f, 2f, 2f, 6.5f, 2f, 12f)
        curveTo(2f, 17.5f, 6.5f, 22f, 12f, 22f)
        curveTo(17.5f, 22f, 22f, 17.5f, 22f, 12f)
        curveTo(22f, 6.5f, 17.5f, 2f, 12f, 2f); close()
        moveTo(12f, 2f); curveTo(7f, 7f, 7f, 17f, 12f, 22f)
        curveTo(17f, 17f, 17f, 7f, 12f, 2f)
        moveTo(3f, 8f); lineTo(21f, 8f); moveTo(3f, 16f); lineTo(21f, 16f)
    }

    val QrCode = symbol("QrCode") {
        moveTo(3f, 3f); lineTo(9f, 3f); lineTo(9f, 9f); lineTo(3f, 9f); close()
        moveTo(15f, 3f); lineTo(21f, 3f); lineTo(21f, 9f); lineTo(15f, 9f); close()
        moveTo(3f, 15f); lineTo(9f, 15f); lineTo(9f, 21f); lineTo(3f, 21f); close()
        moveTo(15f, 15f); lineTo(17f, 15f); lineTo(17f, 18f); lineTo(21f, 18f)
        moveTo(15f, 21f); lineTo(17f, 21f); moveTo(21f, 14f); lineTo(21f, 15f)
    }

    // —— v0.9.4 新增（§6.1，共 18 个）——

    val Sliders = symbol("Sliders") {
        moveTo(3f, 8f); lineTo(21f, 8f); moveTo(3f, 16f); lineTo(21f, 16f)
        moveTo(15f, 5f); lineTo(15f, 11f); moveTo(9f, 13f); lineTo(9f, 19f)
    }

    val Cloud = symbol("Cloud") {
        moveTo(7f, 18f); curveTo(4.2f, 18f, 2.5f, 16f, 2.5f, 13.6f)
        curveTo(2.5f, 11.2f, 4.4f, 9.3f, 6.8f, 9.3f)
        curveTo(7.6f, 6.4f, 10.2f, 4.5f, 13.3f, 4.5f)
        curveTo(17.1f, 4.5f, 20.1f, 7.4f, 20.2f, 11f)
        curveTo(21.5f, 11.9f, 22.3f, 13.4f, 22.3f, 15f)
        curveTo(22.3f, 16.8f, 20.9f, 18f, 19f, 18f)
    }

    val Trash = symbol("Trash") {
        moveTo(5f, 7f); lineTo(19f, 7f)
        moveTo(9.5f, 7f); lineTo(9.5f, 4.5f); lineTo(14.5f, 4.5f); lineTo(14.5f, 7f)
        moveTo(7f, 7f); lineTo(8f, 20f); lineTo(16f, 20f); lineTo(17f, 7f)
        moveTo(10.5f, 10.5f); lineTo(10.5f, 16.5f); moveTo(13.5f, 10.5f); lineTo(13.5f, 16.5f)
    }

    val Info = symbol("Info") {
        moveTo(12f, 3f); curveTo(7f, 3f, 3f, 7f, 3f, 12f)
        curveTo(3f, 17f, 7f, 21f, 12f, 21f); curveTo(17f, 21f, 21f, 17f, 21f, 12f)
        curveTo(21f, 7f, 17f, 3f, 12f, 3f); close()
        moveTo(12f, 10.5f); lineTo(12f, 16.5f)
        moveTo(12f, 7.4f); lineTo(12f, 7.5f)
    }

    val Doc = symbol("Doc") {
        moveTo(7f, 3f); lineTo(14f, 3f); lineTo(19f, 8f); lineTo(19f, 21f); lineTo(7f, 21f); close()
        moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
        moveTo(9.5f, 13f); lineTo(16.5f, 13f); moveTo(9.5f, 17f); lineTo(14f, 17f)
    }

    val Clock = symbol("Clock") {
        moveTo(21f, 12f); curveTo(21f, 7.03f, 16.97f, 3f, 12f, 3f)
        curveTo(7.03f, 3f, 3f, 7.03f, 3f, 12f); curveTo(3f, 16.97f, 7.03f, 21f, 12f, 21f)
        curveTo(16.97f, 21f, 21f, 16.97f, 21f, 12f); close()
        moveTo(12f, 7.5f); lineTo(12f, 12f); lineTo(15.5f, 14f)
    }

    val Refresh = symbol("Refresh") {
        moveTo(20f, 12f); curveTo(20f, 7.6f, 16.4f, 4f, 12f, 4f)
        curveTo(9f, 4f, 6.4f, 5.7f, 5f, 8.2f)
        moveTo(4f, 12f); curveTo(4f, 16.4f, 7.6f, 20f, 12f, 20f)
        curveTo(15f, 20f, 17.6f, 18.3f, 19f, 15.8f)
        moveTo(5f, 4f); lineTo(5f, 8.4f); lineTo(9.4f, 8.4f)
        moveTo(19f, 20f); lineTo(19f, 15.6f); lineTo(14.6f, 15.6f)
    }

    val Close = symbol("Close") {
        moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f)
    }

    val Check = symbol("Check") {
        moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 6.5f)
    }

    val Sparkle = symbol("Sparkle") {
        moveTo(12f, 3f); lineTo(13.9f, 9.4f); lineTo(20.5f, 11.3f); lineTo(13.9f, 13.2f)
        lineTo(12f, 19.6f); lineTo(10.1f, 13.2f); lineTo(3.5f, 11.3f); lineTo(10.1f, 9.4f); close()
    }

    val Folder = symbol("Folder") {
        moveTo(3f, 7f); lineTo(10f, 7f); lineTo(11.8f, 9f); lineTo(21f, 9f)
        lineTo(21f, 19f); lineTo(3f, 19f); close()
    }

    val Transfer = symbol("Transfer") {
        moveTo(8f, 20f); lineTo(8f, 4f)
        moveTo(4f, 8f); lineTo(8f, 4f); lineTo(12f, 8f)
        moveTo(16f, 4f); lineTo(16f, 20f)
        moveTo(12f, 16f); lineTo(16f, 20f); lineTo(20f, 16f)
    }
    val Download = symbol("Download") {
        moveTo(12f, 4f); lineTo(12f, 15f)
        moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f)
        moveTo(4.5f, 19.5f); lineTo(19.5f, 19.5f)
    }

    val Upload = symbol("Upload") {
        moveTo(12f, 20f); lineTo(12f, 5f)
        moveTo(7.5f, 9.5f); lineTo(12f, 5f); lineTo(16.5f, 9.5f)
        moveTo(4.5f, 3.5f); lineTo(19.5f, 3.5f)
    }

    val Copy = symbol("Copy") {
        moveTo(9f, 9f); lineTo(19f, 9f); lineTo(19f, 20f); lineTo(9f, 20f); close()
        moveTo(15f, 9f); lineTo(15f, 4.5f); lineTo(5f, 4.5f); lineTo(5f, 15.5f); lineTo(9f, 15.5f)
    }

    val Warning = symbol("Warning") {
        moveTo(12f, 4f); lineTo(21f, 20f); lineTo(3f, 20f); close()
        moveTo(12f, 10f); lineTo(12f, 14.5f); moveTo(12f, 17f); lineTo(12f, 17.1f)
    }

    val Heart = symbol("Heart") {
        moveTo(12f, 20f); curveTo(6.5f, 16.2f, 3.5f, 13.2f, 3.5f, 9.8f)
        curveTo(3.5f, 7.1f, 5.6f, 5f, 8.3f, 5f); curveTo(10f, 5f, 11.4f, 5.9f, 12f, 7.2f)
        curveTo(12.6f, 5.9f, 14f, 5f, 15.7f, 5f); curveTo(18.4f, 5f, 20.5f, 7.1f, 20.5f, 9.8f)
        curveTo(20.5f, 13.2f, 17.5f, 16.2f, 12f, 20f); close()
    }

    val ChevronDown = symbol("ChevronDown") {
        moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f)
    }

    val ArrowDown = symbol("ArrowDown") {
        moveTo(12f, 5f); lineTo(12f, 19f); moveTo(6f, 13f); lineTo(12f, 19f); lineTo(18f, 13f)
    }

    val Shield = symbol("Shield") {
        moveTo(12f, 3f); lineTo(20f, 6f); lineTo(20f, 12f)
        curveTo(20f, 17f, 16.5f, 20f, 12f, 21.5f)
        curveTo(7.5f, 20f, 4f, 17f, 4f, 12f); lineTo(4f, 6f); close()
    }

    /** 停止：圆角方块（替代 `Icons.Rounded.Stop`）。 */
    val Stop = symbol("Stop") {
        moveTo(8f, 4f); lineTo(16f, 4f)
        curveTo(18.2f, 4f, 20f, 5.8f, 20f, 8f); lineTo(20f, 16f)
        curveTo(20f, 18.2f, 18.2f, 20f, 16f, 20f); lineTo(8f, 20f)
        curveTo(5.8f, 20f, 4f, 18.2f, 4f, 16f); lineTo(4f, 8f)
        curveTo(4f, 5.8f, 5.8f, 4f, 8f, 4f); close()
    }

    /** 速度：仪表盘半圆 + 指针（替代 `Icons.Rounded.Speed`）。 */
    val Speed = symbol("Speed") {
        moveTo(3.5f, 16f)
        curveTo(3.5f, 11.3f, 7.3f, 7.5f, 12f, 7.5f)
        curveTo(16.7f, 7.5f, 20.5f, 11.3f, 20.5f, 16f)
        moveTo(12f, 16f); lineTo(15.6f, 11.4f)
        moveTo(6f, 19.5f); lineTo(18f, 19.5f)
    }

    /** 发送：纸飞机（替代 `Icons.Rounded.Send`）。 */
    val Send = symbol("Send") {
        moveTo(21f, 3f); lineTo(3f, 10.4f); lineTo(10.2f, 13.2f)
        lineTo(21f, 3f); moveTo(10.2f, 13.2f); lineTo(13.6f, 21f); lineTo(21f, 3f)
    }
}
