package com.luma.local.data.repo

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.luma.local.data.db.ModelDao
import com.luma.local.data.db.ModelEntity
import com.luma.local.inference.GgufInspector
import com.luma.local.inference.GgufShard
import com.luma.local.inference.ModelFormat
import com.luma.local.inference.ModelInspector
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

sealed interface ImportOutcome {
    data class Success(val model: ModelEntity) : ImportOutcome
    data class Failure(val message: String) : ImportOutcome
}

/**
 * 模型文件管理：导入（复制进应用私有目录）、校验、删除。
 * 文件永远不会被打包进 APK，必须由用户主动选择。
 *
 * 导入支持两种形态：
 * - 单个模型文件（.gguf / .litertlm）；
 * - 同一套 GGUF 分片（prefix-00001-of-0000N.gguf），整套一起选中，
 *   按原文件名保存到独立目录，llama.cpp 会自动发现同目录下的其它分片。
 */
class ModelRepository(
    private val context: Context,
    private val dao: ModelDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    private data class SelectedFile(
        val uri: Uri,
        val rawName: String,
        val declaredSize: Long,
    )

    val models: Flow<List<ModelEntity>> = dao.observeAll()

    suspend fun getById(id: Long): ModelEntity? = dao.getById(id)

    suspend fun mostRecent(): ModelEntity? = dao.getMostRecent()

    fun absolutePath(model: ModelEntity): File = File(context.filesDir, model.relativePath)

    fun isFileAvailable(model: ModelEntity): Boolean = absolutePath(model).isFile

    suspend fun touch(modelId: Long) =
        withContext(ioDispatcher) { dao.touch(modelId, System.currentTimeMillis()) }

    /**
     * 将用户选择的文件复制到私有目录，然后校验格式。
     * @param onProgress 0f..1f，仅在复制阶段更新。
     */
    suspend fun import(
        uris: List<Uri>,
        onProgress: (Float) -> Unit,
    ): ImportOutcome = withContext(ioDispatcher) {
        if (uris.isEmpty()) return@withContext ImportOutcome.Failure(
            com.luma.local.util.AppLanguage.tr("没有选择任何文件。", "No file selected."),
        )

        val selected = uris.map { uri ->
            val meta = queryMeta(uri)
            SelectedFile(
                uri = uri,
                rawName = meta.first?.takeIf { it.isNotBlank() }
                    ?: "model-${System.currentTimeMillis()}.gguf",
                declaredSize = meta.second,
            )
        }
        val shardSets = selected.map { it to GgufInspector.parseShard(it.rawName) }
        val modelsDir = File(context.filesDir, "models").apply { mkdirs() }

        when {
            shardSets.all { it.second != null } ->
                importShardSet(shardSets.map { it.first to it.second!! }, modelsDir, onProgress)

            shardSets.any { it.second != null } -> ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr(
                    "所选文件中既有普通模型也有 GGUF 分片，请只选择同一套分片（或单个模型文件）。",
                    "Selected files mix regular models and GGUF shards. Select only one shard set (or a single model file).",
                ),
            )

            selected.size > 1 -> ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr(
                    "一次只能导入一个模型文件。若为 GGUF 分片，请把整套分片（-00001-of-0000N）一起选中。",
                    "Only one model file can be imported at a time. For GGUF shards, select the full shard set (-00001-of-0000N) together.",
                ),
            )

            else -> importSingleFile(selected.first(), modelsDir, onProgress)
        }
    }

    private suspend fun importSingleFile(
        file: SelectedFile,
        modelsDir: File,
        onProgress: (Float) -> Unit,
    ): ImportOutcome {
        if (ModelFormat.of(file.rawName) == null) {
            val ext = file.rawName.substringAfterLast('.', com.luma.local.util.AppLanguage.tr("未知", "unknown"))
            return ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr(
                    "暂不支持该文件格式（$ext）。请导入 .litertlm 或 .gguf 模型文件。",
                    "Unsupported file format ($ext). Please import a .litertlm or .gguf model file.",
                ),
            )
        }
        val sizeForSpace = file.declaredSize.coerceAtLeast(1L)
        if (!hasSpaceFor(modelsDir, sizeForSpace)) {
            return ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr(
                    "存储空间不足：需要约 ${formatSize(sizeForSpace)} 空间，请清理后重试。",
                    "Not enough storage: about ${formatSize(sizeForSpace)} required. Free up space and try again.",
                ),
            )
        }

        val target = uniqueTarget(modelsDir, sanitizeFileName(file.rawName))
        val temp = File(modelsDir, "${target.name}.part")
        return try {
            val copied = copyUriToFile(file.uri, temp, file.declaredSize, onProgress) ?: run {
                temp.delete()
                return ImportOutcome.Failure(
                    com.luma.local.util.AppLanguage.tr("无法读取所选文件，请重新选择。", "Unable to read the selected file. Please choose again."),
                )
            }
            if (copied <= 0L) {
                temp.delete()
                return ImportOutcome.Failure(
                    com.luma.local.util.AppLanguage.tr("所选文件为空，导入失败。", "The selected file is empty. Import failed."),
                )
            }
            onProgress(0.96f)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                return ImportOutcome.Failure(
                    com.luma.local.util.AppLanguage.tr("保存模型文件失败，请检查存储空间。", "Failed to save model file. Please check storage space."),
                )
            }

            val insight = try {
                ModelInspector.inspect(target.absolutePath)
            } catch (t: Throwable) {
                target.delete()
                val detail = t.message?.take(180)
                    ?: com.luma.local.util.AppLanguage.tr("文件格式不受支持", "Unsupported file format")
                return ImportOutcome.Failure(
                    com.luma.local.util.AppLanguage.tr("模型校验失败：$detail", "Model validation failed: $detail"),
                )
            }

            val now = System.currentTimeMillis()
            val entity = ModelEntity(
                displayName = displayNameFor(file.rawName),
                fileName = target.name,
                relativePath = "models/${target.name}",
                sizeBytes = copied,
                importedAt = now,
                lastUsedAt = now,
                maxContextTokens = insight.maxContextTokens,
                isDynamicContext = insight.isDynamicContext,
                supportsGpu = insight.supportsGpu,
                supportsVision = insight.supportsVision,
                supportsAudio = insight.supportsAudio,
                minRuntimeVersion = insight.minRuntimeVersion,
            )
            val id = dao.insert(entity)
            onProgress(1f)
            ImportOutcome.Success(entity.copy(id = id))
        } catch (t: Throwable) {
            runCatching { temp.delete() }
            runCatching { target.delete() }
            val detail = t.message?.take(180) ?: com.luma.local.util.AppLanguage.tr("未知错误", "Unknown error")
            ImportOutcome.Failure(com.luma.local.util.AppLanguage.tr("导入失败：$detail", "Import failed: $detail"))
        }
    }

    /** 导入同一套 GGUF 分片：先复制到临时目录，校验整套齐全后再落盘。 */
    private suspend fun importShardSet(
        files: List<Pair<SelectedFile, GgufShard>>,
        modelsDir: File,
        onProgress: (Float) -> Unit,
    ): ImportOutcome {
        val firstShard = files.first().second
        if (files.any {
                it.second.prefix != firstShard.prefix || it.second.count != firstShard.count
            }
        ) {
            return ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr(
                    "所选分片不属于同一套模型（前缀或总片数不一致）。请选择形如 model-00001-of-00002.gguf 的同一组文件。",
                    "Selected shards do not belong to the same model (prefix or shard count mismatch). Choose matching files like model-00001-of-00002.gguf.",
                ),
            )
        }
        val total = firstShard.count
        val indexes = files.map { it.second.index }
        if (indexes.distinct().size != indexes.size) {
            return ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr("重复选择了同一分片，请重新选择。", "Duplicate shard selected. Please choose again."),
            )
        }
        val missingSelected = (1..total).filter { it !in indexes }
        if (missingSelected.isNotEmpty()) {
            return ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr(
                    "该模型共 $total 个分片，还缺少第 ${missingSelected.joinToString("、")} 片。请一次性选中整套分片后再导入。",
                    "This model has $total shards and is missing shard(s) ${missingSelected.joinToString(", ")}. Select all shards together to import.",
                ),
            )
        }

        val weights = files.sumOf { it.first.declaredSize.coerceAtLeast(1L) }
        if (!hasSpaceFor(modelsDir, weights)) {
            return ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr(
                    "存储空间不足：需要约 ${formatSize(weights)} 空间，请清理后重试。",
                    "Not enough storage: about ${formatSize(weights)} required. Free up space and try again.",
                ),
            )
        }

        val tempDir = File(modelsDir, ".import-${System.currentTimeMillis()}").apply { mkdirs() }
        var copiedTotal = 0L
        return try {
            files.sortedBy { it.second.index }.forEach { (file, _) ->
                val partName = sanitizeFileName(file.rawName)
                val partTarget = File(tempDir, partName)
                val weight = file.declaredSize.coerceAtLeast(1L)
                val copied = copyUriToFile(file.uri, partTarget, file.declaredSize) { p ->
                    val soFar = ((copiedTotal + p * weight) / weights.toFloat())
                    onProgress(soFar.coerceIn(0f, 0.95f))
                } ?: run {
                    tempDir.deleteRecursively()
                    return ImportOutcome.Failure(
                        com.luma.local.util.AppLanguage.tr(
                            "无法读取分片文件「${file.rawName}」，请重新选择。",
                            "Unable to read shard file \"${file.rawName}\". Please choose again.",
                        ),
                    )
                }
                if (copied <= 0L) {
                    tempDir.deleteRecursively()
                    return ImportOutcome.Failure(
                        com.luma.local.util.AppLanguage.tr(
                            "分片「${file.rawName}」为空，导入失败。",
                            "Shard \"${file.rawName}\" is empty. Import failed.",
                        ),
                    )
                }
                copiedTotal += copied
            }

            val shard = GgufInspector.parseShard(sanitizeFileName(files.first().first.rawName))
                ?: run {
                    tempDir.deleteRecursively()
                    return ImportOutcome.Failure(
                        com.luma.local.util.AppLanguage.tr(
                            "分片文件名异常，请重新下载后再导入。",
                            "Invalid shard filename. Please re-download and try again.",
                        ),
                    )
                }
            val absent = GgufInspector.missingShards(tempDir, shard)
            if (absent.isNotEmpty()) {
                tempDir.deleteRecursively()
                return ImportOutcome.Failure(
                    com.luma.local.util.AppLanguage.tr(
                        "分片不完整，缺少 ${absent.take(3).joinToString("、")}。请把同一模型的整套分片一起导入。",
                        "Incomplete shards, missing ${absent.take(3).joinToString(", ")}. Import the full shard set together.",
                    ),
                )
            }

            onProgress(0.96f)
            val firstFileInTemp = File(tempDir, shard.fileNameFor(1))
            val insight = try {
                ModelInspector.inspect(firstFileInTemp.absolutePath)
            } catch (t: Throwable) {
                tempDir.deleteRecursively()
                val detail = t.message?.take(180)
                    ?: com.luma.local.util.AppLanguage.tr("文件格式不受支持", "Unsupported file format")
                return ImportOutcome.Failure(
                    com.luma.local.util.AppLanguage.tr("模型校验失败：$detail", "Model validation failed: $detail"),
                )
            }

            val dirBase = sanitizeFileName(shard.setBase).ifBlank { "gguf-shards" }
            val finalDir = uniqueDir(modelsDir, dirBase)
            if (!tempDir.renameTo(finalDir)) {
                tempDir.deleteRecursively()
                return ImportOutcome.Failure(
                    com.luma.local.util.AppLanguage.tr("保存模型文件失败，请检查存储空间。", "Failed to save model file. Please check storage space."),
                )
            }

            val firstFile = File(finalDir, shard.fileNameFor(1))
            val totalSize = finalDir.listFiles()
                ?.filter { it.isFile }
                ?.sumOf { it.length() }
                ?: copiedTotal
            val now = System.currentTimeMillis()
            val entity = ModelEntity(
                displayName = displayNameFor(shard.setBase + ".gguf"),
                fileName = firstFile.name,
                relativePath = "models/${finalDir.name}/${firstFile.name}",
                sizeBytes = totalSize,
                importedAt = now,
                lastUsedAt = now,
                maxContextTokens = insight.maxContextTokens,
                isDynamicContext = insight.isDynamicContext,
                supportsGpu = insight.supportsGpu,
                supportsVision = insight.supportsVision,
                supportsAudio = insight.supportsAudio,
                minRuntimeVersion = insight.minRuntimeVersion,
            )
            val id = dao.insert(entity)
            onProgress(1f)
            ImportOutcome.Success(entity.copy(id = id))
        } catch (t: Throwable) {
            runCatching { tempDir.deleteRecursively() }
            val detail = t.message?.take(180) ?: com.luma.local.util.AppLanguage.tr("未知错误", "Unknown error")
            ImportOutcome.Failure(com.luma.local.util.AppLanguage.tr("导入失败：$detail", "Import failed: $detail"))
        }
    }

    /**
     * 把下载器已经落盘、并完成大小与 SHA-256 校验的文件注册进模型库。
     *
     * 文件必须位于应用私有目录（通常是 filesDir/models），这里只做格式校验与入库，
     * 不重复复制数据。若同一路径已存在记录则直接复用，避免重复下载后出现两条记录。
     */
    suspend fun registerDownloadedFile(file: File): ImportOutcome = withContext(ioDispatcher) {
        if (!file.isFile || file.length() <= 0L) {
            return@withContext ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr("下载的文件不存在或为空。", "Downloaded file is missing or empty."),
            )
        }
        if (ModelFormat.of(file.name) == null) {
            file.delete()
            return@withContext ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr("文件格式不受支持，已删除下载内容。", "Unsupported file format. Downloaded file was removed."),
            )
        }
        val modelsDir = File(context.filesDir, "models")
        val relativePath = "models/${file.name}"
        if (!file.absolutePath.startsWith(modelsDir.absolutePath)) {
            return@withContext ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr("模型文件位置异常，无法注册。", "Invalid model file location; cannot register."),
            )
        }

        dao.getByPath(relativePath)?.let { existing ->
            return@withContext run {
                // 文件已在库中：更新最后使用时间即可。
                dao.touch(existing.id, System.currentTimeMillis())
                ImportOutcome.Success(existing)
            }
        }

        val insight = try {
            ModelInspector.inspect(file.absolutePath)
        } catch (t: Throwable) {
            runCatching { file.delete() }
            val detail = t.message?.take(180)
                ?: com.luma.local.util.AppLanguage.tr("文件格式不受支持", "Unsupported file format")
            return@withContext ImportOutcome.Failure(
                com.luma.local.util.AppLanguage.tr("模型校验失败：$detail", "Model validation failed: $detail"),
            )
        }

        val now = System.currentTimeMillis()
        val entity = ModelEntity(
            displayName = displayNameFor(file.name),
            fileName = file.name,
            relativePath = relativePath,
            sizeBytes = file.length(),
            importedAt = now,
            lastUsedAt = now,
            maxContextTokens = insight.maxContextTokens,
            isDynamicContext = insight.isDynamicContext,
            supportsGpu = insight.supportsGpu,
            supportsVision = insight.supportsVision,
            supportsAudio = insight.supportsAudio,
            minRuntimeVersion = insight.minRuntimeVersion,
        )
        val id = dao.insert(entity)
        ImportOutcome.Success(entity.copy(id = id))
    }

    suspend fun delete(model: ModelEntity): Boolean = withContext(ioDispatcher) {
        val file = absolutePath(model)
        val shard = GgufInspector.parseShard(file.name)
        if (shard != null) {
            // 分片模型存放在独立目录中，整套删除，避免残留占用空间。
            val dir = file.parentFile
            if (dir != null && dir.absolutePath != File(context.filesDir, "models").absolutePath) {
                dir.deleteRecursively()
            }
        }
        runCatching { file.delete() }
        dao.deleteById(model.id)
        true
    }

    /** 复制 content:// 到本地文件；返回写入字节数，无法打开时返回 null。 */
    private fun copyUriToFile(
        uri: Uri,
        dest: File,
        declaredSize: Long,
        onProgress: (Float) -> Unit,
    ): Long? {
        val input = context.contentResolver.openInputStream(uri) ?: return null
        var copied = 0L
        input.use { source ->
            dest.outputStream().buffered(1024 * 1024).use { output ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    copied += read
                    if (declaredSize > 0) {
                        onProgress((copied.toFloat() / declaredSize).coerceIn(0f, 0.95f))
                    }
                }
                output.flush()
            }
        }
        return copied
    }

    private fun hasSpaceFor(dir: File, bytes: Long): Boolean =
        dir.usableSpace >= bytes + 256L * 1024 * 1024

    private fun queryMeta(uri: Uri): Pair<String?, Long> {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
                    val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        cursor.getLong(sizeIndex)
                    } else {
                        0L
                    }
                    name to size
                } else {
                    null to 0L
                }
            } ?: (null to 0L)
        } catch (t: Throwable) {
            null to 0L
        }
    }

    private fun sanitizeFileName(name: String): String {
        val base = name.substringAfterLast('/').replace(Regex("[\\\\:*?\"<>|\\s]+"), "-")
        val trimmed = base.trim('-', '.').ifBlank { "model-${System.currentTimeMillis()}.litertlm" }
        return if (trimmed.length <= 90) trimmed else trimmed.takeLast(90)
    }

    private fun uniqueTarget(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var index = 2
        while (candidate.exists()) {
            val suffix = if (ext.isNotBlank()) ".$ext" else ""
            candidate = File(dir, "$base-$index$suffix")
            index++
        }
        return candidate
    }

    private fun uniqueDir(dir: File, name: String): File {
        var candidate = File(dir, name)
        var index = 2
        while (candidate.exists()) {
            candidate = File(dir, "$name-$index")
            index++
        }
        return candidate
    }

    private fun displayNameFor(rawName: String): String =
        rawName.substringAfterLast('/')
            .replace(Regex("\\.(litertlm|gguf)$", RegexOption.IGNORE_CASE), "")
            .replace('-', ' ')
            .replace('_', ' ')
            .trim()
            .ifBlank { "本地模型" }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> String.format("%.0f MB", bytes / (1024.0 * 1024))
        else -> String.format("%.0f KB", bytes / 1024.0)
    }
}
