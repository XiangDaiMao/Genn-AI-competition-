package com.luma.local.domain

import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * 角色世界观二维码跨端编解码器（与 iOS `WorldQRTransfer` 字节级兼容）。
 *
 * - 单码：`genn://world/z1/<base64url(raw-deflate(compactJSON))>`
 * - 分片：`genn://world/p/<4位ID>/<1..N>/<总页数>/<chunk>`
 * - 同时兼容旧版 `genn.world_memory` JSON、Android v1 世界观 JSON 与 `genn://chat-migrate?...` 链接解析。
 */
object WorldQrTransfer {
    const val SCHEMA = "genn.world_qr"
    const val VERSION = 1
    const val SINGLE_PREFIX = "genn://world/z1/"
    const val PART_PREFIX = "genn://world/p/"
    const val MAX_SINGLE_QR_CHARS = 1_500
    const val CHUNK_SIZE = 950

    data class RoleSnapshot(
        val id: String,
        val name: String,
        val background: String = "",
        val personality: String = "",
        val languageStyle: String = "",
        val relationships: String = "",
        val worldview: String = "",
        val instructions: String = "",
        val memory: String = "",
        val greeting: String = "",
        val bio: String = "",
    )

    data class WorldBundle(
        val title: String,
        val summary: String,
        val personas: List<RoleSnapshot> = emptyList(),
    )

    data class Part(
        val transferId: String,
        val index: Int,
        val total: Int,
        val chunk: String,
    )

    sealed class DecodedQr {
        data class SingleWorld(val bundle: WorldBundle) : DecodedQr()
        data class ChunkPart(val part: Part) : DecodedQr()
        data class ChatMigration(val link: ChatMigrationLink) : DecodedQr()
    }

    data class ChatMigrationLink(
        val host: String,
        val port: Int,
        val token: String,
        val conversationCount: Int = 0,
        val byteCount: Int = 0,
    ) {
        val downloadUrl: String get() = "http://$host:$port/migrate?token=$token"
    }

    class ChunkCollector {
        var transferId: String? = null
            private set
        var total: Int = 0
            private set
        private val chunks = mutableMapOf<Int, String>()

        val receivedCount: Int get() = chunks.size
        val isCollecting: Boolean get() = transferId != null && total > 0

        fun reset() {
            transferId = null
            total = 0
            chunks.clear()
        }

        fun insert(part: Part): WorldBundle? {
            if (transferId != part.transferId || total != part.total) {
                transferId = part.transferId
                total = part.total
                chunks.clear()
            }
            chunks[part.index] = part.chunk
            if (chunks.size < total) return null
            val joined = (1..total).mapNotNull { chunks[it] }.joinToString("")
            reset()
            return decodeCompressedPayload(joined)
        }
    }

    fun encodeToQrStrings(
        title: String,
        summary: String,
        roles: List<RoleSnapshot> = emptyList(),
    ): List<String> {
        val cleanTitle = title.trim()
        require(cleanTitle.isNotEmpty()) { "世界观名称不能为空。" }
        val worldMap = linkedMapOf<String, Any?>(
            "id" to UUID.randomUUID().toString(),
            "title" to cleanTitle,
            "summary" to summary.trim(),
            "personaIDs" to roles.map { it.id },
        )
        val personasList = roles.map { role ->
            linkedMapOf<String, Any?>(
                "id" to role.id,
                "name" to role.name,
                "background" to role.background,
                "personality" to role.personality,
                "languageStyle" to role.languageStyle,
                "relationships" to role.relationships,
                "worldview" to role.worldview,
                "instructions" to role.instructions,
                "memory" to role.memory,
                "greeting" to role.greeting,
            ).apply {
                if (role.bio.isNotBlank()) put("bio", role.bio)
            }
        }
        val rootJson = LumaJson.encodeObject(
            "schema" to SCHEMA,
            "version" to VERSION,
            "world" to worldMap,
            "personas" to personasList,
        )
        val rawBytes = rootJson.toByteArray(Charsets.UTF_8)
        val compressed = rawDeflateCompress(rawBytes)
        val encoded = base64UrlEncode(compressed)
        if (SINGLE_PREFIX.length + encoded.length <= MAX_SINGLE_QR_CHARS) {
            return listOf(SINGLE_PREFIX + encoded)
        }
        val chunks = encoded.chunked(CHUNK_SIZE)
        require(chunks.size <= 16) { "世界观内容超过二维码分片上限，请改用 JSON 文件分享。" }
        val id = shortTransferId(rawBytes)
        return chunks.mapIndexed { idx, chunk ->
            "$PART_PREFIX$id/${idx + 1}/${chunks.size}/$chunk"
        }
    }

    fun decodeScannedText(raw: String): DecodedQr {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "二维码内容为空。" }

        parseChatMigrationLink(trimmed)?.let { return DecodedQr.ChatMigration(it) }

        if (trimmed.startsWith(SINGLE_PREFIX)) {
            val b64 = trimmed.removePrefix(SINGLE_PREFIX)
            return DecodedQr.SingleWorld(decodeCompressedPayload(b64))
        }

        if (trimmed.startsWith(PART_PREFIX)) {
            val remainder = trimmed.removePrefix(PART_PREFIX)
            val segments = remainder.split("/", limit = 4)
            require(segments.size == 4) { "分片二维码格式无效。" }
            val transferId = segments[0]
            val index = segments[1].toIntOrNull() ?: throw IllegalArgumentException("分片序号无效。")
            val total = segments[2].toIntOrNull() ?: throw IllegalArgumentException("分片总数无效。")
            val chunk = segments[3]
            require(transferId.isNotEmpty() && index in 1..total && total in 2..16 && chunk.isNotEmpty()) {
                "分片二维码参数非法。"
            }
            return DecodedQr.ChunkPart(Part(transferId, index, total, chunk))
        }

        if (trimmed.startsWith("{")) {
            return DecodedQr.SingleWorld(parseWorldJson(trimmed))
        }

        throw IllegalArgumentException("不是有效的 Genn AI 世界观二维码。")
    }

    fun parseChatMigrationLink(raw: String): ChatMigrationLink? {
        val trimmed = raw.trim()
        return runCatching {
            val uri = URI(trimmed)
            val query = uri.rawQuery.orEmpty().split("&").mapNotNull { kv ->
                val parts = kv.split("=", limit = 2)
                if (parts.size == 2) {
                    URLDecoder.decode(parts[0], "UTF-8") to URLDecoder.decode(parts[1], "UTF-8")
                } else null
            }.toMap()
            when {
                uri.scheme == "genn" && uri.host == "chat-migrate" -> {
                    val host = query["host"].orEmpty()
                    val port = query["port"]?.toIntOrNull() ?: 0
                    val token = query["token"].orEmpty()
                    if (host.isEmpty() || port <= 0 || token.isEmpty()) null
                    else ChatMigrationLink(
                        host = host,
                        port = port,
                        token = token,
                        conversationCount = query["count"]?.toIntOrNull() ?: 0,
                        byteCount = query["bytes"]?.toIntOrNull() ?: 0,
                    )
                }
                uri.scheme == "http" && !uri.host.isNullOrBlank() && uri.port > 0 && !query["token"].isNullOrBlank() -> {
                    ChatMigrationLink(
                        host = uri.host,
                        port = uri.port,
                        token = query["token"].orEmpty(),
                    )
                }
                else -> null
            }
        }.getOrNull()
    }

    fun decodeCompressedPayload(base64Url: String): WorldBundle {
        val compressed = base64UrlDecode(base64Url)
        val jsonBytes = rawDeflateDecompress(compressed)
        return parseWorldJson(jsonBytes.toString(Charsets.UTF_8))
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseWorldJson(jsonText: String): WorldBundle {
        val obj = LumaJson.decodeObject(jsonText)
        val schema = LumaJson.string(obj["schema"])
        if (schema == SCHEMA) {
            val world = (obj["world"] as? Map<String, Any?>)
                ?: throw IllegalArgumentException("缺少世界观字段。")
            val title = LumaJson.string(world["title"]).trim()
            require(title.isNotEmpty()) { "世界观名称为空。" }
            val summary = LumaJson.string(world["summary"])
            val roles = (obj["personas"] as? List<Any?>).orEmpty().mapNotNull { item ->
                val p = item as? Map<String, Any?> ?: return@mapNotNull null
                val name = LumaJson.string(p["name"]).trim()
                if (name.isEmpty()) return@mapNotNull null
                RoleSnapshot(
                    id = LumaJson.string(p["id"]),
                    name = name,
                    background = LumaJson.string(p["background"]),
                    personality = LumaJson.string(p["personality"]),
                    languageStyle = LumaJson.string(p["languageStyle"]),
                    relationships = LumaJson.string(p["relationships"]),
                    worldview = LumaJson.string(p["worldview"]),
                    instructions = LumaJson.string(p["instructions"]),
                    memory = LumaJson.string(p["memory"]),
                    greeting = LumaJson.string(p["greeting"]),
                    bio = LumaJson.string(p["bio"]),
                )
            }
            return WorldBundle(title = title, summary = summary, personas = roles)
        }

        // 兼容 genn.world_memory 与 Android v1 worlds 数组
        val worldsArr = obj["worlds"] as? List<Any?>
        val first = worldsArr?.firstOrNull() as? Map<String, Any?>
        if (first != null) {
            val title = LumaJson.string(first["title"]).trim()
            val summary = LumaJson.string(first["summary"]).ifBlank { LumaJson.string(first["description"]) }
            require(title.isNotEmpty()) { "世界观名称为空。" }
            return WorldBundle(title = title, summary = summary, personas = emptyList())
        }

        throw IllegalArgumentException("无法识别的世界观数据格式。")
    }

    private fun rawDeflateCompress(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(2048)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count > 0) out.write(buf, 0, count) else break
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun rawDeflateDecompress(input: ByteArray): ByteArray {
        return runCatching { inflateBytes(input, nowrap = true) }
            .recoverCatching { inflateBytes(input, nowrap = false) }
            .getOrThrow()
    }

    private fun inflateBytes(input: ByteArray, nowrap: Boolean): ByteArray {
        val inflater = Inflater(nowrap)
        return try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(input.size * 2)
            val buf = ByteArray(2048)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) {
                    out.write(buf, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            val result = out.toByteArray()
            require(result.isNotEmpty()) { "解压后数据为空。" }
            result
        } finally {
            inflater.end()
        }
    }

    private fun base64UrlEncode(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun base64UrlDecode(text: String): ByteArray =
        Base64.getUrlDecoder().decode(text)

    private fun shortTransferId(data: ByteArray): String {
        var hash = 2166136261L
        for (b in data) {
            hash = (hash xor (b.toInt() and 0xFF).toLong()) * 16777619L
            hash = hash and 0xFFFFFFFFL
        }
        return String.format("%04x", hash and 0xFFFFL)
    }
}
