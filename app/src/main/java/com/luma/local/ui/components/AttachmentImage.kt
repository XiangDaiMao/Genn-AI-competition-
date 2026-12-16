package com.luma.local.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.data.db.MAX_MESSAGE_ATTACHMENTS
import com.luma.local.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 聊天附件图片：从应用私有目录解码（按目标尺寸降采样，避免大图占满内存）。
 */
@Composable
fun rememberAttachmentBitmap(path: String, targetSize: Int = 1080): androidx.compose.runtime.State<Bitmap?> =
    produceState<Bitmap?>(initialValue = null, key1 = path, key2 = targetSize) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(path)
                if (!file.exists()) return@runCatching null
                // 键带文件 mtime+长度：同一路径被覆盖（还原/替换附件）后自动重新解码。
                val key = ImageCacheKey.of(path, targetSize)
                DecodedImageCache.contentOrDecode(key) { decodeFile(path, targetSize) }
                    ?: return@runCatching null
            }.getOrNull()
        }
    }

/** 附件图解码（仅在同键去重锁内执行一次）。 */
private fun decodeFile(path: String, targetSize: Int): Bitmap? = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= targetSize ||
                    bounds.outHeight / (sample * 2) >= targetSize
                ) {
                    sample *= 2
                }
                BitmapFactory.decodeFile(
                    path,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
}.getOrNull()

/** 气泡内的附件图片（按比例裁圆角，可点击查看大图）。 */
@Composable
fun AttachmentBubbleImage(
    path: String,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bitmap by rememberAttachmentBitmap(path)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(210.dp)
            .clip(LumaRadius.row)
            .clickable(enabled = bitmap != null, onClick = onTap),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        val current = bitmap
        if (current != null) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = tr("聊天图片", "Chat image"),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 大图预览弹层里使用的图片。 */
@Composable
fun AttachmentFullImage(path: String, modifier: Modifier = Modifier) {
    val bitmap by rememberAttachmentBitmap(path)
    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = tr("图片预览", "Image preview"),
            contentScale = ContentScale.FillWidth,
            modifier = modifier.fillMaxWidth(),
        )
    }
}


/** 网格里的单张缩略图；与气泡大图共用同一个带文件标识的解码缓存键。 */
@Composable
fun AttachmentSquareImage(
    path: String,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bitmap by rememberAttachmentBitmap(path, targetSize = 720)
    Box(
        modifier = modifier
            .clip(LumaRadius.row)
            .clickable(enabled = bitmap != null, onClick = onTap),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = tr("聊天图片", "Chat image"),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * 多图气泡：1 张沿用单图组件；2–4 张按 2 列网格展示，4 张时在最后一格叠加剩余数量。
 * 不对同一路径重复解码，网格只复用 [rememberAttachmentBitmap] 的缓存结果。
 */
@Composable
fun AttachmentBubbleGroup(
    paths: List<String>,
    onTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shown = paths.filter { it.isNotBlank() }.distinct().take(MAX_MESSAGE_ATTACHMENTS)
    when (shown.size) {
        0 -> Unit
        1 -> AttachmentBubbleImage(shown[0], onTap = { onTap(0) }, modifier = modifier)
        2 -> Row(
            modifier.fillMaxWidth().height(150.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            shown.forEachIndexed { index, path ->
                AttachmentSquareImage(path, onTap = { onTap(index) }, modifier = Modifier.weight(1f).fillMaxSize())
            }
        }
        else -> Column(
            modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                shown.take(2).forEachIndexed { index, path ->
                    AttachmentSquareImage(path, onTap = { onTap(index) }, modifier = Modifier.weight(1f).fillMaxSize())
                }
            }
            Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                shown.drop(2).forEachIndexed { index, path ->
                    Box(Modifier.weight(1f).fillMaxSize()) {
                        AttachmentSquareImage(path, onTap = { onTap(index + 2) }, modifier = Modifier.fillMaxSize())
                        if (shown.size > 3 && index == 1) {
                            Box(
                                Modifier.fillMaxSize().clip(LumaRadius.row)
                                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)),
                                contentAlignment = androidx.compose.ui.Alignment.Center,
                            ) {
                                androidx.compose.material3.Text(
                                    text = "+${shown.size - 3}",
                                    color = androidx.compose.ui.graphics.Color.White,
                                    style = Luma.type.cardTitle,
                                )
                            }
                        }
                    }
                }
                if (shown.size == 3) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            }
        }
    }
}
