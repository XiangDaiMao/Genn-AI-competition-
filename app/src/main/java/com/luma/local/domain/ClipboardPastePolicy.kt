package com.luma.local.domain

/**
 * 剪贴板粘贴的纯逻辑：只决定文本如何并入输入框、图片 URI 如何过滤。
 * 不监听系统剪贴板，只在用户主动点击「粘贴」时调用。
 */
data class ClipboardPaste(
    val text: String = "",
    val imageUris: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = text.isBlank() && imageUris.isEmpty()
}

object ClipboardPastePolicy {
    fun normalize(text: String?, uris: List<String>, maxImages: Int = 4): ClipboardPaste {
        val cleanText = text.orEmpty().trimEnd()
        val cleanUris = uris.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(maxImages)
        return ClipboardPaste(cleanText, cleanUris)
    }

    /** 文本粘贴保持用户已有草稿，不覆盖；多段文本按换行拼接。 */
    fun mergeDraft(current: String, pasted: String): String {
        if (pasted.isBlank()) return current
        return when {
            current.isEmpty() -> pasted
            current.endsWith("\n") -> current + pasted
            else -> current + "\n" + pasted
        }
    }
}
