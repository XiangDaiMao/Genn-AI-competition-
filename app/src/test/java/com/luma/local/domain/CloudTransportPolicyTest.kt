package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 公网明文拒绝、私网 HTTP 兼容、伪装/畸形主机不放行。 */
class CloudTransportPolicyTest {

    private fun cloud(url: String, model: String = "fixture") = CloudSettings(
        provider = CloudProviderKind.CUSTOM,
        baseUrl = url,
        apiKey = "",
        model = model,
    )

    @Test
    fun publicPlaintextEndpointsAreRejectedBeforeNetworkRequests() {
        listOf(
            "http://api.example.com/v1",
            "http://8.8.8.8/v1",
            "http://172.32.0.1/v1",
            "http://192.169.1.1/v1",
            "http://[2001:db8::1]/v1",
        ).forEach { url ->
            assertNotNull("Expected rejection for $url", CloudTransportPolicy.issue(url))
            assertFalse("Public HTTP must not become a valid saved target: $url", cloud(url).isConfigured)
        }
    }

    @Test
    fun httpsAndPrivateSelfHostedEndpointsRemainAvailable() {
        listOf(
            "https://api.example.com/v1",
            "http://127.0.0.1:11434/v1",
            "http://localhost:11434/v1",
            "http://10.0.2.2:8099/v1",
            "http://192.168.1.23:11434/v1",
            "http://172.16.0.20:11434/v1",
            "http://my-ollama.local:11434/v1",
            "http://[::1]:11434/v1",
            "http://[fd00::1]:11434/v1",
        ).forEach { url ->
            assertNull(url, CloudTransportPolicy.issue(url))
            assertTrue(url, cloud(url).isConfigured)
        }
    }

    @Test
    fun malformedAndLookalikeHostsAreNotTreatedAsLan() {
        listOf(
            "http://192.168.1.999/v1",
            "http://192.168.1.1.attacker.example/v1",
            "http://010.0.0.1/v1",
            "ftp://127.0.0.1/v1",
            "http:///v1",
        ).forEach { url ->
            assertNotNull(url, CloudTransportPolicy.issue(url))
        }
    }

    @Test
    fun cleartextNoticeIsOnlyShownForPrivateHttp() {
        assertNotNull(CloudTransportPolicy.cleartextNotice("http://192.168.1.20:11434/v1"))
        assertNotNull(CloudTransportPolicy.cleartextNotice("http://localhost:8099/v1"))
        assertNull(CloudTransportPolicy.cleartextNotice("https://api.example.com/v1"))
        assertNull(CloudTransportPolicy.cleartextNotice("http://api.example.com/v1"))
    }

    @Test
    fun httpHostnamesMustResolveToPrivateAddresses() {
        val base = "http://router.local:8080/v1"
        assertNull(CloudTransportPolicy.resolvedCleartextIssue(base) { listOf("192.168.1.9", "10.0.0.8") })
        assertNotNull(CloudTransportPolicy.resolvedCleartextIssue(base) { listOf("192.168.1.9", "8.8.8.8") })
        assertNotNull(CloudTransportPolicy.resolvedCleartextIssue(base) { emptyList() })
        assertNotNull(CloudTransportPolicy.resolvedCleartextIssue(base) { throw java.net.UnknownHostException() })
    }

    @Test
    fun literalPrivateAddressesSkipDnsAndHttpsSkipsResolution() {
        var calls = 0
        assertNull(
            CloudTransportPolicy.resolvedCleartextIssue("http://10.0.0.5:8000/v1") {
                calls++; listOf("8.8.8.8")
            },
        )
        assertNull(
            CloudTransportPolicy.resolvedCleartextIssue("https://example.com/v1") {
                calls++; listOf("8.8.8.8")
            },
        )
        assertEquals(0, calls)
    }
}
