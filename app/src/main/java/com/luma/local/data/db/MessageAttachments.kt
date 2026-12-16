package com.luma.local.data.db

/** 单条用户消息允许携带的图片上限，对齐 iOS 发送限制。 */
const val MAX_MESSAGE_ATTACHMENTS = 4

/** 私有目录路径不含换行，这里用换行作为多图存储分隔符，兼容旧单图列。 */
fun encodeAttachmentPaths(paths: List<String>): String =
    paths.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_MESSAGE_ATTACHMENTS).joinToString("\n")

/**
 * 读取消息附件：新列优先；旧消息没有新列时回退到单图 `attachmentUri`。
 * 任何空项/重复项都会被过滤，避免 UI 出现空缩略图或重复解码。
 */
fun MessageEntity.attachmentPaths(): List<String> {
    val merged = if (attachmentUris.isNotBlank()) {
        attachmentUris.split('\n') + attachmentUri
    } else {
        listOf(attachmentUri)
    }
    return merged.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_MESSAGE_ATTACHMENTS)
}
