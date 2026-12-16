package com.luma.local.ui.components

import java.io.File

/**
 * 解码缓存键：在「Uri + 目标尺寸」之外带上文件修改标识（mtime + 长度）。
 *
 * 背景：缓存键若只含路径，同一路径的图片被覆盖（重选头像、备份还原覆盖附件、编辑器原地另存）
 * 后仍会命中旧位图，表现出来就是「换了图还显示旧图」。
 * 这里把文件的 lastModified/length 并入键：
 * - 文件被覆盖 → 标识变化 → 键变化 → 自动重新解码，旧位图交给 LRU 自然淘汰；
 * - 文件未变 → 键稳定 → 仍是纯内存命中，不额外读盘（stat 在 IO 线程上执行，微秒级）。
 *
 * 非文件来源（content:// 相册、http 等）无法在不解码的情况下廉价取到修改标识，
 * 且这些来源本身是不可变资源，因此只按 Uri+尺寸 组键，行为与改造前一致。
 */
internal object ImageCacheKey {
    private const val FILE_SCHEME = "file://"

    /** 生成缓存键；[stamp] 为空表示该来源不参与修改标识。 */
    fun of(uri: String, targetSize: Int): String {
        val normalized = normalize(uri)
        val stamp = fileStamp(normalized) ?: return "$normalized@$targetSize"
        return "$normalized@$targetSize@$stamp"
    }

    /** `file://` 前缀归一化：同一文件的两种写法必须落到同一个缓存键。 */
    private fun normalize(uri: String): String =
        if (uri.startsWith(FILE_SCHEME)) uri.removePrefix(FILE_SCHEME) else uri

    /**
     * 文件型 Uri 的修改标识："mtime-length"。路径不存在时返回 null（交给调用方判定失败）。
     * 纯字符串判断 + java.io.File，可在 JVM 单测中直接验证。
     */
    fun fileStamp(pathOrUri: String): String? {
        val path = when {
            pathOrUri.startsWith(FILE_SCHEME) -> pathOrUri.removePrefix(FILE_SCHEME)
            pathOrUri.contains("://") -> return null
            else -> pathOrUri
        }
        if (path.isEmpty()) return null
        val file = File(path)
        // lastModified() 对不存在的文件返回 0；此时返回 null，让调用方走「文件不存在」分支。
        val modified = file.lastModified()
        if (modified <= 0L) return null
        return "$modified-${file.length()}"
    }
}
