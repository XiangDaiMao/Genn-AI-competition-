package com.luma.local.data.repo

import com.luma.local.data.db.MomentCommentEntity
import com.luma.local.data.db.MomentEntity
import com.luma.local.data.db.MomentLikeEntity
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import org.json.JSONObject

/** 解包后的朋友圈归档；[imageFiles] 的 key 是 ZIP 内的 `images/...` 条目名。 */
internal data class MomentArchive(
    val moments: List<MomentEntity>,
    val comments: List<MomentCommentEntity>,
    val likes: List<MomentLikeEntity>,
    /** ZIP 条目名 → 落盘文件，用于失败清理与引用校验。 */
    val imageFiles: Map<String, File>,
    /** 原图片 Uri → 落盘文件，导入时按原映射还原。 */
    val imagesByUri: Map<String, File>,
)

/**
 * 只负责把不受信任的 ZIP 解析成内存对象 + 私有目录图片，不碰数据库。
 *
 * 安全约定：
 * - 条目名严格允许 `data.json`、`image_map.json`、`images/<安全文件名>`，其余一律拒绝；
 * - 同一路径不得重复出现（避免后写覆盖前写、映射与文件错位）；
 * - JSON/单图/解压总量/条目数全部限额（见 [MomentArchiveLimits]）；
 * - 任何失败都会删除本次已写出的图片，绝不把半成品交给调用方；
 * - `image_map.json` 指向的条目必须真实存在，否则整包拒绝。
 */
internal object MomentArchiveReader {
    const val ENTRY_DATA = "data.json"
    const val ENTRY_IMAGE_MAP = "image_map.json"

    private const val MAX_MOMENTS = 5_000
    private const val MAX_COMMENTS = 20_000
    private const val MAX_LIKES = 20_000
    private const val MAX_IMAGE_MAPPINGS = 10_000

    fun read(input: InputStream, imageDir: File, importToken: String): MomentArchive {
        val createdFiles = mutableListOf<File>()
        try {
            val seen = mutableSetOf<String>()
            var dataJson: JSONObject? = null
            var imageMapJson: JSONObject? = null
            val imageFiles = mutableMapOf<String, File>()
            var entryCount = 0
            var decompressed = 0L

            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    entryCount++
                    if (entryCount > MomentArchiveLimits.MAX_ENTRIES) {
                        throw IOException("ZIP 条目过多，已拒绝导入")
                    }
                    val name = entry.name
                    if (!seen.add(name)) throw IOException("ZIP 含重复条目：$name")
                    when {
                        name == ENTRY_DATA -> {
                            val bytes = MomentArchiveLimits.readJson(zip, MomentArchiveLimits.MAX_ARCHIVE_BYTES - decompressed)
                            decompressed = MomentArchiveLimits.totalSoFar(decompressed, bytes.size.toLong())
                            dataJson = JSONObject(bytes.toString(Charsets.UTF_8))
                        }
                        name == ENTRY_IMAGE_MAP -> {
                            val bytes = MomentArchiveLimits.readJson(zip, MomentArchiveLimits.MAX_ARCHIVE_BYTES - decompressed)
                            decompressed = MomentArchiveLimits.totalSoFar(decompressed, bytes.size.toLong())
                            imageMapJson = JSONObject(bytes.toString(Charsets.UTF_8))
                        }
                        name.startsWith("images/") -> {
                            MomentArchiveLimits.requireImageEntry(name)
                            val target = File(imageDir, "imported_${importToken}_${name.substringAfterLast('/')}")
                            val copied = target.outputStream().use { out ->
                                MomentArchiveLimits.copyImage(zip, out, MomentArchiveLimits.MAX_ARCHIVE_BYTES - decompressed)
                            }
                            createdFiles += target
                            decompressed = MomentArchiveLimits.totalSoFar(decompressed, copied)
                            imageFiles[name] = target
                        }
                        else -> throw IOException("ZIP 含未知条目：$name")
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            val root = dataJson ?: throw IOException("ZIP 缺少 data.json")
            val mappings = imageMapJson ?: throw IOException("ZIP 缺少 image_map.json")
            if (mappings.length() > MAX_IMAGE_MAPPINGS) throw IOException("图片映射过多，已拒绝导入")

            val moments = parseMoments(root)
            val comments = parseComments(root)
            val likes = parseLikes(root)
            if (moments.size > MAX_MOMENTS || comments.size > MAX_COMMENTS || likes.size > MAX_LIKES) {
                throw IOException("朋友圈数据条目过多，已拒绝导入")
            }
            validateRelations(moments, comments, likes)

            val referenced = mutableSetOf<String>()
            val imagesByUri = mutableMapOf<String, File>()
            mappings.keys().forEach { uri ->
                val entryName = mappings.optString(uri)
                MomentArchiveLimits.requireImageEntry(entryName)
                val file = imageFiles[entryName]
                    ?: throw IOException("图片映射指向不存在的条目：$entryName")
                if (uri.isBlank()) throw IOException("图片映射含空 Uri")
                imagesByUri[uri] = file
                referenced += entryName
            }
            if (imageFiles.keys.any { it !in referenced }) {
                throw IOException("ZIP 含未引用的图片条目")
            }

            return MomentArchive(moments, comments, likes, imageFiles.toMap(), imagesByUri.toMap())
        } catch (error: Throwable) {
            createdFiles.forEach { runCatching { it.delete() } }
            throw error
        }
    }

    /** 拒绝重复/非法动态 id 以及引用不存在动态的评论、点赞，避免静默丢数据。 */
    private fun validateRelations(
        moments: List<MomentEntity>,
        comments: List<MomentCommentEntity>,
        likes: List<MomentLikeEntity>,
    ) {
        val ids = moments.map { it.id }
        if (ids.any { it <= 0L } || ids.size != ids.toSet().size) {
            throw IOException("朋友圈动态 id 重复或无效，已拒绝导入")
        }
        val known = ids.toSet()
        if (comments.any { it.momentId !in known }) throw IOException("评论引用了不存在的动态，已拒绝导入")
        if (likes.any { it.momentId !in known }) throw IOException("点赞引用了不存在的动态，已拒绝导入")
    }

    private fun parseMoments(root: JSONObject): List<MomentEntity> {
        val arr = root.optJSONArray("moments") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { index ->
            val o = arr.optJSONObject(index) ?: return@mapNotNull null
            MomentEntity(
                id = o.optLong("id"),
                identityId = 0L,
                targetRoleId = o.optLong("targetRoleId", 0L),
                authorType = o.optString("authorType", MomentEntity.AUTHOR_USER),
                roleId = o.optLong("roleId", 0L),
                content = o.optString("content", ""),
                imageUris = o.optJSONArray("images")?.let { imgs ->
                    (0 until imgs.length()).mapNotNull { k -> imgs.optString(k).ifBlank { null } }
                        .joinToString("\n")
                }.orEmpty(),
                createdAt = o.optLong("createdAt", 0L),
            )
        }
    }

    private fun parseComments(root: JSONObject): List<MomentCommentEntity> {
        val arr = root.optJSONArray("comments") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { index ->
            val o = arr.optJSONObject(index) ?: return@mapNotNull null
            MomentCommentEntity(
                id = o.optLong("id"),
                momentId = o.optLong("momentId"),
                authorType = o.optString("authorType", MomentEntity.AUTHOR_USER),
                roleId = o.optLong("roleId", 0L),
                content = o.optString("content", ""),
                createdAt = o.optLong("createdAt", 0L),
            )
        }
    }

    private fun parseLikes(root: JSONObject): List<MomentLikeEntity> {
        val arr = root.optJSONArray("likes") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { index ->
            val o = arr.optJSONObject(index) ?: return@mapNotNull null
            MomentLikeEntity(
                id = o.optLong("id"),
                momentId = o.optLong("momentId"),
                actorType = o.optString("actorType", MomentEntity.AUTHOR_USER),
                roleId = o.optLong("roleId", 0L),
                createdAt = o.optLong("createdAt", 0L),
            )
        }
    }
}
