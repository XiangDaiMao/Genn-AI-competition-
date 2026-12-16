package com.luma.local.data.download

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal data class ContentRange(val start: Long?, val end: Long?, val total: Long?)

internal object ContentRangeParser {
    private val satisfied = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
    private val unsatisfied = Regex("""bytes\s+\*/(\d+|\*)""", RegexOption.IGNORE_CASE)

    fun parse(header: String?): ContentRange? {
        val value = header?.trim().orEmpty()
        if (value.isEmpty()) return null
        satisfied.matchEntire(value)?.let { match ->
            return ContentRange(
                start = match.groupValues[1].toLongOrNull(),
                end = match.groupValues[2].toLongOrNull(),
                total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull(),
            )
        }
        unsatisfied.matchEntire(value)?.let { match ->
            return ContentRange(
                start = null,
                end = null,
                total = match.groupValues[1].takeIf { it != "*" }?.toLongOrNull(),
            )
        }
        return null
    }
}

/**
 * 纯 JVM 的 Range 下载客户端：只依赖 JDK HTTP，便于用本地 HttpServer 做 200/206/416 回归测试。
 * 它不负责 Android Context、状态流或模型导入，只保证「本地文件字节与服务端响应严格对齐」。
 */
internal class RangeDownloadClient(
    private val openConnection: (String, Long) -> HttpURLConnection = { url, start ->
        (URL(url).openConnection() as HttpURLConnection).apply {
            // 重定向由客户端逐跳校验协议，避免从 HTTPS 静默降级到 HTTP。
            instanceFollowRedirects = false
            connectTimeout = 20_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "LumaLocal/0.2 (Android)")
            setRequestProperty("Accept", "*/*")
            if (start > 0) setRequestProperty("Range", "bytes=$start-")
        }
    },
) {

    fun download(
        url: String,
        part: File,
        expectedBytes: Long,
        onConnection: (HttpURLConnection?) -> Unit = {},
        onProgress: (downloadedBytes: Long) -> Unit = {},
        isPaused: () -> Boolean = { false },
        isCancelled: () -> Boolean = { false },
    ): Long {
        require(expectedBytes > 0) { "expectedBytes must be positive" }
        var rangeRestarts = 0
        var chunkRequests = 0
        while (true) {
            if (isPaused()) throw IOException("paused")
            if (isCancelled()) throw IOException("cancelled")
            val start = part.length()
            if (start == expectedBytes) return start
            if (start > expectedBytes) {
                part.delete()
                continue
            }
            if (chunkRequests++ > MAX_CHUNK_REQUESTS) {
                throw IOException("下载分段次数过多，已停止以避免无限重试")
            }

            val connection = openViaSecureRedirects(url, start)
            onConnection(connection)
            try {
                when (val code = connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> {
                        // 服务端忽略了 Range：必须丢弃残片，从头覆盖，绝不能追加到旧数据后面。
                        if (start > 0) part.delete()
                        copyBody(connection, part, append = false, base = 0L, expectedBytes = expectedBytes, onProgress = onProgress, isPaused = isPaused, isCancelled = isCancelled)
                    }

                    HttpURLConnection.HTTP_PARTIAL -> {
                        val range = ContentRangeParser.parse(connection.getHeaderField("Content-Range"))
                        if (range?.start == null || range.start != start) {
                            if (rangeRestarts++ == 0) {
                                part.delete()
                                continue
                            }
                            throw IOException("服务端 206 的 Content-Range 起点与本地偏移不一致")
                        }
                        if (range.total != null && range.total != expectedBytes) {
                            throw IOException("下载源声明总长度 ${range.total} 与已验证 ${expectedBytes} 不一致")
                        }
                        if (range.end != null && range.end >= (range.total ?: expectedBytes)) {
                            throw IOException("服务端 206 的 Content-Range 结束位置非法")
                        }
                        copyBody(connection, part, append = true, base = start, expectedBytes = expectedBytes, onProgress = onProgress, isPaused = isPaused, isCancelled = isCancelled)
                    }

                    416 -> {
                        val total = ContentRangeParser.parse(connection.getHeaderField("Content-Range"))?.total
                        if (total != null && total != expectedBytes) {
                            throw IOException("下载源声明的完整长度 $total 与已验证 ${expectedBytes} 不一致")
                        }
                        if (start >= expectedBytes) return start
                        if (rangeRestarts++ == 0) {
                            part.delete()
                            continue
                        }
                        throw IOException("HTTP 416：重置残片后仍无法继续")
                    }

                    else -> throw IOException("HTTP $code")
                }
            } finally {
                onConnection(null)
                runCatching { connection.disconnect() }
            }

            val size = part.length()
            if (size == expectedBytes) return size
            // 206 可能只返回一个分段；继续请求剩余区间，直到完整或确认无进展。
            if (size <= start) throw IOException("下载未取得新数据（$size / $expectedBytes 字节）")
        }
    }

    /**
     * 手动跟随 3xx，每一跳都要求 HTTPS（本机/私网 HTTP 例外），最多 3 次。
     * [openConnection] 的初始请求同样过策略检查，防止调用方传入 http 公网地址。
     */
    private fun openViaSecureRedirects(url: String, start: Long): HttpURLConnection {
        var current = url
        var redirects = 0
        while (true) {
            val connection = openConnection(current, start)
            DownloadResponsePolicy.requireHttps(connection.url)
            val code = connection.responseCode
            if (code !in 300..399) return connection
            val from = connection.url
            val location = connection.getHeaderField("Location")
            connection.disconnect()
            val next = DownloadResponsePolicy.resolveRedirect(from, location)
            connection.disconnect()
            if (redirects++ >= MAX_REDIRECTS) throw IOException("下载跳转次数过多")
            current = next.toString()
        }
    }

    private fun copyBody(
        connection: HttpURLConnection,
        part: File,
        append: Boolean,
        base: Long,
        expectedBytes: Long,
        onProgress: (Long) -> Unit,
        isPaused: () -> Boolean,
        isCancelled: () -> Boolean,
    ) {
        part.parentFile?.mkdirs()
        var downloaded = base
        val buffer = ByteArray(256 * 1024)
        connection.inputStream.use { input ->
            FileOutputStream(part, append).use { output ->
                while (true) {
                    if (isPaused()) throw IOException("paused")
                    if (isCancelled()) throw IOException("cancelled")
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    downloaded += read
                    if (downloaded > expectedBytes) {
                        throw IOException("下载字节超过已验证文件长度")
                    }
                    onProgress(downloaded)
                }
            }
        }
    }

    private companion object {
        const val MAX_CHUNK_REQUESTS = 32
        const val MAX_REDIRECTS = 3
    }
}
