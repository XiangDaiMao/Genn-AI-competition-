package com.luma.local.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luma.local.ui.theme.Luma
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 角色头像：优先显示用户选择的本地图片，没有时回退到渐变字母头像。
 * 图片直接从本机 ContentResolver 解码，不经过网络。
 */
@Composable
fun RoleAvatar(
    avatarUri: String,
    name: String,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp? = null,
    /** iOS 信息列表同款：浅色为柔和浅蓝底，深色为深蓝底 + 亮蓝首字母（无玻璃描边）。 */
    iosStyle: Boolean = false,
) {
    val context = LocalContext.current
    val isDark = Luma.colors.isDark
    val target = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
    val bitmap = produceState<ImageBitmap?>(initialValue = null, avatarUri, target) {
        value = if (avatarUri.isBlank()) null else withContext(Dispatchers.IO) { decode(context, avatarUri, target) }
    }.value
    val palette = remember(name) { avatarPalette(name) }
    val shape = if (cornerRadius != null) RoundedCornerShape(cornerRadius) else CircleShape

    Box(
        modifier = modifier
            .size(size)
            .then(if (cornerRadius == null && !iosStyle) Modifier.avatarGlass() else Modifier)
            .clip(shape)
            .background(
                if (iosStyle) {
                    if (isDark) IosAvatarFillDark else IosAvatarFillLight
                } else {
                    Brush.linearGradient(palette)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size).clip(shape),
            )
        } else {
            Text(
                text = name.trim().firstOrNull()?.toString()?.uppercase() ?: com.luma.local.util.tr("角", "R"),
                color = if (iosStyle) {
                    if (isDark) IosAvatarLetterDark else IosAvatarLetterLight
                } else {
                    Color.White
                },
                fontSize = (size.value * 0.4f).sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** iOS 信息列表头像：浅色为 #D7E7FF + #0A74E8，深色为深海蓝底 + 亮天蓝字母。 */
private val IosAvatarFillLight = Brush.linearGradient(listOf(Color(0xFFDCEAFF), Color(0xFFD2E4FF)))
private val IosAvatarLetterLight = Color(0xFF0A74E8)
private val IosAvatarFillDark = Brush.linearGradient(listOf(Color(0xFF1F3860), Color(0xFF152847)))
private val IosAvatarLetterDark = Color(0xFF72B8FF)

private suspend fun decode(context: Context, uri: String, target: Int): ImageBitmap? = runCatching {
    // 键内含文件修改标识：同路径图片被覆盖后会重新解码，不再残留旧图。
    val key = ImageCacheKey.of(uri, target)
    DecodedImageCache.avatarOrDecode(key) { decodeAvatar(context, uri, target) }?.let { return@runCatching it.asImageBitmap() }
}.getOrNull()

/** 真正的解码流程（仅在同键去重锁内执行一次）。 */
private fun decodeAvatar(context: Context, uri: String, target: Int): Bitmap? = runCatching {
    val parsed = Uri.parse(uri)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it,null,bounds) }
    var sample = 1
    while (minOf(bounds.outWidth,bounds.outHeight) / (sample*2) >= target) sample *= 2
    while (maxOf(bounds.outWidth,bounds.outHeight) / sample > 2048) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
    val bitmap = context.contentResolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it,null,options) }
        ?: return@runCatching null
    val side = minOf(bitmap.width,bitmap.height)
    val square = Bitmap.createBitmap(bitmap,(bitmap.width-side)/2,(bitmap.height-side)/2,side,side)
    val resized = if (side>target) Bitmap.createScaledBitmap(square,target,target,true) else square
    if (bitmap!==square) bitmap.recycle()
    if (square!==resized) square.recycle()
    resized
}.getOrNull()

private fun avatarPalette(name: String): List<Color> {
    val palettes = listOf(
        listOf(Color(0xFF7C8CFF), Color(0xFF4D7CFE)),
        listOf(Color(0xFF63D6A8), Color(0xFF17A673)),
        listOf(Color(0xFFFFB36B), Color(0xFFFF7E5F)),
        listOf(Color(0xFFB18CFF), Color(0xFF7C5CF5)),
        listOf(Color(0xFF5BC8E8), Color(0xFF2E90C9)),
    )
    val index = (name.hashCode().let { if (it == Int.MIN_VALUE) 0 else it } % palettes.size + palettes.size) % palettes.size
    return palettes[index]
}

