package com.luma.local.data.download

import java.io.IOException
import java.net.URL
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadResponsePolicyTest {
    @Test
    fun redirectsCannotDowngradeModelDownloadsToPlainHttp() {
        DownloadResponsePolicy.requireHttps(URL("https://huggingface.co/model"))
        DownloadResponsePolicy.requireHttps(URL("https://cdn.example.test/file"))
        assertRejected { DownloadResponsePolicy.requireHttps(URL("http://cdn.example.test/file")) }
        assertRejected { DownloadResponsePolicy.requireHttps(URL("ftp://cdn.example.test/file")) }
    }

    @Test
    fun validRangeMatchesExistingFileAndCatalogMetadata() {
        DownloadResponsePolicy.validatePartialResponse(
            requestedStart = 1024L,
            contentRange = "bytes 1024-2047/4096",
            expectedSize = 4096L,
        )
        DownloadResponsePolicy.validatePartialResponse(
            requestedStart = 0,
            contentRange = "bytes 0-4095/4096",
            expectedSize = 4096,
        )
    }

    @Test
    fun rejectsRangeMismatchesBeforeAppendingToModelFile() {
        val headers = listOf(
            null,
            "bytes 0-2047/4096",
            "bytes 1024-2047/8192",
            "bytes 1024-4096/4096",
            "bytes 1024-1023/4096",
            "bytes */4096",
            "bytes 1024-2047/*",
            "bytes 1024-2047/invalid",
            "bytes 99999999999999999999999-100000000000000000000000/4096",
        )
        headers.forEach { header ->
            assertRejected {
                DownloadResponsePolicy.validatePartialResponse(1024L, header, 4096L)
            }
        }
    }

    @Test
    fun rejectsOversizedOrOverflowingDownloadChunksBeforeWriting() {
        DownloadResponsePolicy.requireWithinExpectedSize(0, 4096, 4096)
        DownloadResponsePolicy.requireWithinExpectedSize(4094, 2, 4096)
        assertRejected { DownloadResponsePolicy.requireWithinExpectedSize(4094, 3, 4096) }
        assertRejected { DownloadResponsePolicy.requireWithinExpectedSize(Long.MAX_VALUE, 1, 4096) }
        assertRejected { DownloadResponsePolicy.requireWithinExpectedSize(1, -1, 4096) }
        assertRejected { DownloadResponsePolicy.requireWithinExpectedSize(0, 1, 0) }
    }

    @Test
    fun redirectResolutionRefusesCleartextDowngradeAndAllowsRelativeHttps() {
        val https = URL("https://huggingface.co/model/resolve/main/a.bin")
        val relative = DownloadResponsePolicy.resolveRedirect(https, "../other/a.bin")
        assertTrue("relative redirect must stay on https: $relative", relative.protocol == "https" && relative.path.endsWith("/other/a.bin"))
        assertRejected { DownloadResponsePolicy.resolveRedirect(https, "http://cdn.example.test/a.bin") }
        assertRejected { DownloadResponsePolicy.resolveRedirect(https, "") }
    }

    private inline fun assertRejected(block: () -> Unit) {
        assertTrue(runCatching(block).exceptionOrNull() is IOException)
    }

    @Test
    fun lanHostnamesAreCheckedAgainstResolvedAddressesOnEveryHop() {
        DownloadResponsePolicy.requireHttps(URL("http://router.local:8080/model.bin")) { listOf("192.168.1.9") }
        assertRejected {
            DownloadResponsePolicy.requireHttps(URL("http://router.local:8080/model.bin")) { listOf("8.8.8.8") }
        }
        assertRejected {
            DownloadResponsePolicy.requireHttps(URL("http://router.local:8080/model.bin")) {
                throw java.net.UnknownHostException("dns down")
            }
        }
        // 字面私网 IP 不触发 DNS。
        DownloadResponsePolicy.requireHttps(URL("http://10.0.0.5:8080/model.bin")) {
            throw AssertionError("literal private hosts must not resolve")
        }
    }
}
