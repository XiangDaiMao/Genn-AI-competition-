package com.luma.local.domain

import com.luma.local.util.AppLanguage
import java.net.URI
import java.util.Locale

/**
 * 传输层护栏：公网云端地址必须 HTTPS；本机 / 私有局域网 HTTP 服务保持可用。
 *
 * 这是应用层策略，不等于"局域网 HTTP 一定安全"——同一局域网内的其他设备仍可观察流量，
 * 因此 UI 需明确提示用户仅在可信网络使用 HTTP 自建服务。
 */
internal object CloudTransportPolicy {

    fun issue(baseUrl: String): String? {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrNull()
            ?: return AppLanguage.tr("请填写有效的 HTTPS 地址", "Enter a valid HTTPS address")
        if (uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.scheme.equals("http", ignoreCase = true)) {
            return AppLanguage.tr("仅支持 HTTP 或 HTTPS 服务地址", "Only HTTP or HTTPS base URLs are supported")
        }
        val host = uri.host.orEmpty().lowercase(Locale.ROOT).trimEnd('.')
        return if (isPrivateEndpoint(host)) null else AppLanguage.tr(
            "公网 API 地址必须使用 HTTPS；HTTP 仅可用于本机或私有局域网服务",
            "Public API endpoints must use HTTPS; HTTP is allowed only for local or private LAN services",
        )
    }

    /**
     * 请求边界专用：HTTP 主机名必须解析到私有/回环地址。
     *
     * [issue] 只做字面判断（不能阻塞 UI）；真正建连前再解析一次，避免 `router.local`
     * 或攻击者可控 DNS 把明文连接指向公网。解析失败按拒绝处理（fail closed）。
     * 本机/私网**字面 IP** 不触发 DNS。
     */
    fun resolvedCleartextIssue(
        baseUrl: String,
        resolve: (String) -> List<String> = { host ->
            java.net.InetAddress.getAllByName(host).mapNotNull { it.hostAddress }
        },
    ): String? {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("http", ignoreCase = true)) return null
        val host = uri.host.orEmpty().lowercase(Locale.ROOT).trimEnd('.')
        if (host.isEmpty()) return null
        // 只有本机名/字面 IP 可以不做 DNS；`.local` 等域名必须解析后判断，
        // 否则攻击者可控 DNS 可把明文连接指向公网。
        val literal = host == "localhost" || host == "::1" ||
            host == "0:0:0:0:0:0:0:1" || host.all { it.isDigit() || it == '.' } ||
            host.contains(':')
        if (literal && isPrivateEndpoint(host)) return null
        val addresses = runCatching { resolve(host) }.getOrElse {
            return AppLanguage.tr(
                "无法解析局域网服务地址；HTTP 仅允许连接可解析的私有地址",
                "Cannot resolve the LAN host; HTTP is allowed only for resolvable private addresses",
            )
        }
        if (addresses.isEmpty() || addresses.any { !isPrivateEndpoint(it) }) {
            return AppLanguage.tr(
                "该 HTTP 主机解析到公网地址；请改用 HTTPS",
                "This HTTP host resolves to a public address; use HTTPS instead",
            )
        }
        return null
    }

    /** LAN 提示文案：允许连接，但要求用户明确知道明文风险。 */
    fun cleartextNotice(baseUrl: String): String? {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("http", ignoreCase = true)) return null
        if (!isPrivateEndpoint(uri.host.orEmpty())) return null
        return AppLanguage.tr(
            "正在使用局域网 HTTP 服务：仅限可信网络，流量可能被同网设备观察",
            "Using a LAN HTTP service: trusted networks only, traffic may be observed on the same network",
        )
    }

    /** 不做 DNS 查询（可能运行在 UI 线程），只按字面判断回环 / 保留网段。 */
    internal fun isPrivateEndpoint(host: String): Boolean {
        val normalized = host.lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]")
        if (normalized == "localhost" || normalized.endsWith(".localhost") ||
            normalized.endsWith(".local") || normalized == "::1" ||
            normalized == "0:0:0:0:0:0:0:1"
        ) return true

        // IPv6 ULA / link-local；公网 IPv6 不放行明文。
        if (normalized.contains(':')) {
            val prefix = normalized.substringBefore(':')
            return prefix.startsWith("fc") || prefix.startsWith("fd") ||
                prefix in setOf("fe8", "fe9", "fea", "feb")
        }
        val octets = normalized.split('.')
        if (octets.size != 4 || octets.any {
                it.length !in 1..3 || it.any { digit -> !digit.isDigit() } ||
                    (it.length > 1 && it.startsWith('0')) ||
                    (it.toIntOrNull()?.let { value -> value !in 0..255 } ?: true)
            }
        ) return false
        val a = octets[0].toInt()
        val b = octets[1].toInt()
        return a == 10 || a == 127 || (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) || (a == 169 && b == 254)
    }
}
