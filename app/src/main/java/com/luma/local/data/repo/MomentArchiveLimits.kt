package com.luma.local.data.repo

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Limits untrusted moment ZIP data before allocating in-memory JSON or writing images.
 * ZIP entry sizes are often unknown or untrustworthy: count actual decompressed bytes.
 */
internal object MomentArchiveLimits {
    const val MAX_ENTRIES = 2_000
    const val MAX_JSON_BYTES = 24 * 1024 * 1024
    const val MAX_IMAGE_BYTES = 64L * 1024 * 1024
    const val MAX_ARCHIVE_BYTES = 4L * 1024 * 1024 * 1024

    private val imagePath = Regex("""images/[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}""")

    fun requireImageEntry(name: String) {
        if (!imagePath.matches(name) || name.contains("..")) {
            throw IOException("ZIP 含有无效图片路径")
        }
    }

    /**
     * [remainingArchiveBytes] 是本条目还能占用的总量预算，实际读取上限取
     * min(单 JSON 上限, 总量剩余)，避免"先写满 64MB 再发现超总量"。
     */
    fun readJson(input: InputStream, remainingArchiveBytes: Long = MAX_ARCHIVE_BYTES): ByteArray {
        val output = ByteArrayOutputStream(minOf(MAX_JSON_BYTES.toLong(), remainingArchiveBytes, 64 * 1024L).toInt().coerceAtLeast(1))
        copyLimited(input, output, minOf(MAX_JSON_BYTES.toLong(), remainingArchiveBytes))
        return output.toByteArray()
    }

    fun copyImage(
        input: InputStream,
        output: OutputStream,
        remainingArchiveBytes: Long = MAX_ARCHIVE_BYTES,
    ): Long = copyLimited(input, output, minOf(MAX_IMAGE_BYTES, remainingArchiveBytes))

    fun totalSoFar(total: Long, nextEntryBytes: Long): Long {
        if (nextEntryBytes < 0 || total < 0 ||
            total > MAX_ARCHIVE_BYTES || nextEntryBytes > MAX_ARCHIVE_BYTES - total
        ) {
            throw IOException("ZIP 解压总量超过允许范围")
        }
        return total + nextEntryBytes
    }

    private fun copyLimited(input: InputStream, output: OutputStream, maxBytes: Long): Long {
        if (maxBytes < 0) throw IOException("ZIP 解压总量超过允许范围")
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return copied
            if (read == 0) continue
            if (read.toLong() > maxBytes - copied) {
                throw IOException("ZIP 条目解压后超过允许大小")
            }
            output.write(buffer, 0, read)
            copied += read
        }
    }
}
