package com.luma.local.data.download

import java.io.IOException
import java.net.URL

/**
 * Untrusted HTTP response validation for catalog-only, SHA-256-pinned model downloads.
 * Refuse public cleartext / TLS downgrade and mismatched partial responses.
 */
internal object DownloadResponsePolicy {
    private val rangePattern = Regex("""bytes (\d+)-(\d+)/(\d+)""")

    fun requireHttps(
        url: URL,
        resolve: (String) -> List<String> = { host ->
            java.net.InetAddress.getAllByName(host).mapNotNull { it.hostAddress }
        },
    ) {
        if (url.protocol.equals("https", ignoreCase = true)) return
        // 与 CloudTransportPolicy 一致：仅回环 / 私有网段可走明文，公网必须 HTTPS。
        if (url.protocol.equals("http", ignoreCase = true) &&
            com.luma.local.domain.CloudTransportPolicy.isPrivateEndpoint(url.host.orEmpty())
        ) {
            // `.local` 等域名可能被 DNS 指向公网；每一跳都按真实解析结果复核。
            com.luma.local.domain.CloudTransportPolicy.resolvedCleartextIssue(url.toString(), resolve)
                ?.let { throw IOException(it) }
            return
        }
        throw IOException("模型下载必须使用 HTTPS；已拒绝不安全的跳转")
    }

    /** 解析 3xx 的 Location（相对地址按当前请求拼接），并立即校验下一跳协议。 */
    fun resolveRedirect(from: URL, location: String?): URL {
        if (location.isNullOrBlank()) throw IOException("下载跳转缺少 Location")
        val next = runCatching { URL(from, location) }.getOrElse {
            throw IOException("下载跳转地址无效")
        }
        requireHttps(next)
        return next
    }

    fun validatePartialResponse(
        requestedStart: Long,
        contentRange: String?,
        expectedSize: Long,
    ) {
        if (requestedStart < 0 || expectedSize <= 0) {
            throw IOException("下载进度或预期文件大小无效")
        }
        val match = contentRange?.trim()?.let { rangePattern.matchEntire(it) }
            ?: throw IOException("服务器返回 206，但缺少有效的 Content-Range")
        val start = match.groupValues[1].toLongOrNull()
        val end = match.groupValues[2].toLongOrNull()
        val total = match.groupValues[3].toLongOrNull()
        if (start == null || end == null || total == null ||
            start != requestedStart || total != expectedSize ||
            start < 0L || end < start || end >= total
        ) {
            throw IOException("服务器返回的续传范围与本地文件不一致")
        }
    }

    fun requireWithinExpectedSize(downloaded: Long, nextChunk: Int, expectedSize: Long) {
        if (nextChunk < 0 || downloaded < 0 || expectedSize <= 0 ||
            downloaded > expectedSize || nextChunk.toLong() > expectedSize - downloaded
        ) {
            throw IOException("下载数据超过已验证的模型文件大小")
        }
    }
}
