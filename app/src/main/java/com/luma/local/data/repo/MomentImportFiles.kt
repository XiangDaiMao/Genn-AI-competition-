package com.luma.local.data.repo

import java.io.File

/** 导入成功后/失败后的图片清理规则，抽成纯函数以便 JVM 验证。 */
internal object MomentImportFiles {
    /** 只删除位于 [imageDir] 直属目录、且不在保留集合中的文件。 */
    fun staleFiles(candidates: Collection<File>, keep: Collection<File>, imageDir: File): List<File> {
        val dir = runCatching { imageDir.canonicalFile }.getOrElse { return emptyList() }
        val keepPaths = keep.mapNotNull { runCatching { it.canonicalPath }.getOrNull() }.toSet()
        return candidates.mapNotNull { file ->
            val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@mapNotNull null
            canonical.takeIf { it.parentFile == dir && it.path !in keepPaths }
        }.distinct()
    }
}
