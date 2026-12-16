package com.luma.local.inference

import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

/**
 * GGUF 文件头解析器。
 *
 * 只读取元数据（不加载张量），用于导入时校验文件、读取上下文长度、
 * 判断是否为多模态投影文件（mmproj）或分片文件。
 *
 * 格式参考：https://github.com/ggml-org/ggml/blob/master/docs/gguf.md
 */
data class GgufInfo(
    val architecture: String?,
    val modelName: String?,
    val contextLength: Int,
    val embeddingLength: Int,
    val tensorCount: Long,
    val hasChatTemplate: Boolean,
    val isProjection: Boolean,
    val quantization: String?,
)

/** GGUF 分片文件名（prefix-00001-of-00003.gguf）解析结果。 */
data class GgufShard(
    val prefix: String,
    val index: Int,
    val count: Int,
) {
    val isFirst: Boolean get() = index == 1

    /** 对应的第 i 片文件名，例如 prefix-00002-of-00003.gguf。 */
    fun fileNameFor(i: Int): String = String.format(java.util.Locale.ROOT, "%s-%05d-of-%05d.gguf", prefix, i, count)

    /** 去掉分片后缀的模型名，用于展示。 */
    val setBase: String get() = prefix
}

object GgufInspector {

    private const val MAGIC = 0x46554747 // "GGUF" little-endian
    private const val MAX_SCAN_BYTES = 192L * 1024 * 1024

    private val SHARD_PATTERN =
        Regex("""^(.+)-(\d{5})-of-(\d{5})\.gguf$""", RegexOption.IGNORE_CASE)

    /** 解析分片文件名；不是分片命名时返回 null。 */
    fun parseShard(fileName: String): GgufShard? {
        val name = fileName.substringAfterLast('/').substringAfterLast('\\')
        val match = SHARD_PATTERN.matchEntire(name) ?: return null
        val index = match.groupValues[2].toIntOrNull() ?: return null
        val count = match.groupValues[3].toIntOrNull() ?: return null
        if (count < 2 || index < 1 || index > count) return null
        return GgufShard(prefix = match.groupValues[1], index = index, count = count)
    }

    /** 校验分片齐全：返回缺失或为空的文件名。 */
    fun missingShards(dir: File, shard: GgufShard): List<String> =
        (1..shard.count).mapNotNull { i ->
            val candidate = File(dir, shard.fileNameFor(i))
            if (!candidate.isFile || candidate.length() == 0L) candidate.name else null
        }

    fun inspect(file: File): GgufInfo {
        if (!file.isFile) throw IllegalArgumentException(com.luma.local.util.AppLanguage.tr("模型文件不存在", "Model file does not exist"))
        val shard = parseShard(file.name)
        if (shard != null) {
            if (!shard.isFirst) {
                throw IllegalArgumentException(
                    com.luma.local.util.AppLanguage.tr(
                        "请从该模型的第一片（${shard.fileNameFor(1)}）开始导入，并把整套 ${shard.count} 个分片一起选中。",
                        "Start importing from the first shard (${shard.fileNameFor(1)}) and select all ${shard.count} shards together.",
                    ),
                )
            }
            val missing = missingShards(file.parentFile ?: File("."), shard)
            if (missing.isNotEmpty()) {
                val headZh = missing.take(3).joinToString("、")
                val tailZh = if (missing.size > 3) " 等 ${missing.size} 个文件" else ""
                val headEn = missing.take(3).joinToString(", ")
                val tailEn = if (missing.size > 3) " and ${missing.size - 3} more" else ""
                throw IllegalArgumentException(
                    com.luma.local.util.AppLanguage.tr(
                        "分片不完整，缺少 $headZh$tailZh。请一次性选中同一模型的整套分片（共 ${shard.count} 片）。",
                        "Incomplete shards, missing $headEn$tailEn. Select all ${shard.count} shards of the model together.",
                    ),
                )
            }
        }
        if (file.length() < 32) {
            throw IllegalArgumentException(
                com.luma.local.util.AppLanguage.tr("文件过小，不是有效的 GGUF 模型", "File is too small to be a valid GGUF model"),
            )
        }

        RandomAccessFile(file, "r").use { raf ->
            val input = BoundedInputStream(raf, MAX_SCAN_BYTES)
            val magic = input.readUInt32()
            if (magic != MAGIC) {
                throw IllegalArgumentException(
                    com.luma.local.util.AppLanguage.tr(
                        "文件头不是 GGUF，无法由 llama.cpp 引擎加载",
                        "File header is not GGUF and cannot be loaded by llama.cpp",
                    ),
                )
            }
            val version = input.readUInt32()
            if (version != 2 && version != 3) {
                throw IllegalArgumentException(
                    com.luma.local.util.AppLanguage.tr(
                        "不支持的 GGUF 版本：$version（仅支持 v2 / v3）",
                        "Unsupported GGUF version: $version (only v2 / v3 supported)",
                    ),
                )
            }
            val tensorCount = input.readUInt64()
            val kvCount = input.readUInt64()
            if (kvCount <= 0 || kvCount > 1_000_000) {
                throw IllegalArgumentException(
                    com.luma.local.util.AppLanguage.tr(
                        "GGUF 元数据数量异常，文件可能已损坏",
                        "Invalid GGUF metadata count; the file may be corrupted",
                    ),
                )
            }

            var architecture: String? = null
            var modelName: String? = null
            var contextLength = 0
            var embeddingLength = 0
            var hasChatTemplate = false
            var hasVisionEncoder = false
            var hasAudioEncoder = false
            var quantization: String? = null

            for (i in 0 until kvCount) {
                val key = try {
                    input.readString()
                } catch (e: EOFException) {
                    break
                }
                val type = input.readUInt32()
                when {
                    key == "general.architecture" -> architecture = input.readValueAsString(type)
                    key == "general.name" -> modelName = input.readValueAsString(type)?.trim()
                    key == "general.file_type" -> quantization = fileTypeName(input.readUIntAsInt(type))
                    key == "tokenizer.chat_template" -> {
                        hasChatTemplate = true
                        input.skipValue(type)
                    }
                    key == "clip.has_vision_encoder" || key == "clip.has_audio_encoder" -> {
                        hasVisionEncoder = hasVisionEncoder || key.contains("vision")
                        hasAudioEncoder = hasAudioEncoder || key.contains("audio")
                        input.skipValue(type)
                    }
                    key.endsWith(".context_length") -> contextLength = input.readUIntAsInt(type)
                    key.endsWith(".embedding_length") -> embeddingLength = input.readUIntAsInt(type)
                    else -> input.skipValue(type)
                }
            }

            val isProjection = hasVisionEncoder || hasAudioEncoder || architecture == "clip"
            if (architecture.isNullOrBlank() && !isProjection) {
                throw IllegalArgumentException(
                    com.luma.local.util.AppLanguage.tr(
                        "该 GGUF 文件缺少 general.architecture，可能不是可对话的语言模型",
                        "This GGUF file is missing general.architecture and may not be a chat language model",
                    ),
                )
            }
            if (isProjection) {
                throw IllegalArgumentException(
                    com.luma.local.util.AppLanguage.tr(
                        "这是多模态投影文件（mmproj），需要配合主模型使用；请导入主模型 .gguf 文件。",
                        "This is a multimodal projector file (mmproj) used with a main model. Please import the main .gguf model file.",
                    ),
                )
            }

            return GgufInfo(
                architecture = architecture,
                modelName = modelName,
                contextLength = contextLength,
                embeddingLength = embeddingLength,
                tensorCount = tensorCount,
                hasChatTemplate = hasChatTemplate,
                isProjection = isProjection,
                quantization = quantization,
            )
        }
    }

    private fun fileTypeName(fileType: Int): String? = when (fileType) {
        0 -> "F32"
        1 -> "F16"
        2 -> "Q4_0"
        3 -> "Q4_1"
        7 -> "Q8_0"
        8 -> "Q5_0"
        9 -> "Q5_1"
        10 -> "Q2_K"
        11 -> "Q3_K_S"
        12 -> "Q3_K_M"
        13 -> "Q3_K_L"
        14 -> "Q4_K_S"
        15 -> "Q4_K_M"
        16 -> "Q5_K_S"
        17 -> "Q5_K_M"
        18 -> "Q6_K"
        else -> null
    }

    /** 限制扫描量，避免异常文件导致导入卡住。 */
    private class BoundedInputStream(
        private val raf: RandomAccessFile,
        private val limit: Long,
    ) : InputStream() {
        private var consumed = 0L

        override fun read(): Int {
            if (consumed >= limit) {
                throw IllegalArgumentException(
                    com.luma.local.util.AppLanguage.tr("GGUF 元数据过大，文件可能已损坏", "GGUF metadata is too large; the file may be corrupted"),
                )
            }
            val b = raf.read()
            if (b >= 0) consumed++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (consumed >= limit) {
                throw IllegalArgumentException(
                    com.luma.local.util.AppLanguage.tr("GGUF 元数据过大，文件可能已损坏", "GGUF metadata is too large; the file may be corrupted"),
                )
            }
            val read = raf.read(b, off, len)
            if (read > 0) consumed += read
            return read
        }

        fun readUInt32(): Int {
            val b0 = read()
            val b1 = read()
            val b2 = read()
            val b3 = read()
            if (b0 < 0 || b1 < 0 || b2 < 0 || b3 < 0) {
                throw EOFException(com.luma.local.util.AppLanguage.tr("GGUF 文件不完整", "GGUF file is incomplete"))
            }
            return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }

        fun readUInt64(): Long {
            var value = 0L
            for (i in 0 until 8) {
                val b = read()
                if (b < 0) throw EOFException(com.luma.local.util.AppLanguage.tr("GGUF 文件不完整", "GGUF file is incomplete"))
                value = value or (b.toLong() shl (8 * i))
            }
            return value
        }

        fun readBytes(count: Long): ByteArray {
            if (count < 0 || count > 64L * 1024 * 1024) {
                throw IllegalArgumentException(com.luma.local.util.AppLanguage.tr("GGUF 字段长度异常", "Invalid GGUF field length"))
            }
            val bytes = ByteArray(count.toInt())
            var offset = 0
            while (offset < bytes.size) {
                val read = read(bytes, offset, bytes.size - offset)
                if (read < 0) throw EOFException(com.luma.local.util.AppLanguage.tr("GGUF 文件不完整", "GGUF file is incomplete"))
                offset += read
            }
            return bytes
        }

        fun readString(): String {
            val length = readUInt64()
            return String(readBytes(length), Charsets.UTF_8)
        }

        fun readUIntAsInt(type: Int): Int = when (type) {
            0, 2, 4 -> readUInt32()
            1, 3, 5 -> readUInt32()
            10, 11 -> readUInt64().toInt()
            else -> {
                skipValue(type)
                0
            }
        }

        fun readValueAsString(type: Int): String? {
            if (type != 8) {
                skipValue(type)
                return null
            }
            return readString()
        }

        fun skipValue(type: Int) {
            when (type) {
                0, 1, 7 -> skipBytes(1)
                2, 3 -> skipBytes(2)
                4, 5, 6 -> skipBytes(4)
                10, 11, 12 -> skipBytes(8)
                8 -> skipBytes(readUInt64())
                9 -> {
                    val elementType = readUInt32()
                    val count = readUInt64()
                    if (count < 0 || count > 1_000_000_000L) {
                        throw IllegalArgumentException("GGUF 数组长度异常")
                    }
                    val elementSize = when (elementType) {
                        0, 1, 7 -> 1L
                        2, 3 -> 2L
                        4, 5, 6 -> 4L
                        10, 11, 12 -> 8L
                        else -> 0L
                    }
                    if (elementSize > 0) {
                        skipBytes(elementSize * count)
                    } else {
                        for (i in 0 until count) skipValue(elementType)
                    }
                }
                else -> throw IllegalArgumentException("未知的 GGUF 元数据类型：$type")
            }
        }

        fun skipBytes(count: Long) {
            if (count < 0) throw IllegalArgumentException("GGUF 字段长度异常")
            if (count > 0) {
                if (consumed + count > limit) {
                    throw IllegalArgumentException("GGUF 元数据过大，文件可能已损坏")
                }
                val target = raf.filePointer + count
                if (target > raf.length()) throw EOFException("GGUF 文件不完整")
                raf.seek(target)
                consumed += count
            }
        }
    }
}

