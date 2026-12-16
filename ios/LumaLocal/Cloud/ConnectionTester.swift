import Foundation

/// 连接测试结果。关联 String 本身即可直接作为 UI 文本与 accessibilityValue。
enum ConnectionTestResult: Sendable, Equatable {
    case success(String)
    case failure(String)

    var message: String {
        switch self {
        case .success(let text): return text
        case .failure(let reason): return "连接失败：\(reason)"
        }
    }
}

/// 非流式连接探测：15 秒超时，只判定 HTTP 2xx + 可解析响应体。
/// 不内置任何服务地址或密钥；只有用户点击测试、传入其自行配置的 Connection / key
/// 时才会发出请求，且不会把任何响应伪装成聊天回复。
actor ConnectionTester {
    init() {}

    func test(_ connection: Connection, key: String) async -> ConnectionTestResult {
        var request: URLRequest
        do {
            request = try CloudChat().makeRequest(
                connection: connection,
                key: key,
                persona: Persona.assistant,
                messages: [ChatMessage(role: .user, text: "ping")],
                stream: false
            )
        } catch {
            return .failure("配置无效：\(error.localizedDescription)")
        }
        // makeRequest 为 SSE 设置了 Accept: text/event-stream；非流式探测改回 JSON。
        request.setValue("application/json", forHTTPHeaderField: "Accept")

        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 15
        configuration.timeoutIntervalForResource = 15
        let session = URLSession(configuration: configuration, delegate: NoRedirects(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }

        let startedAt = Date()
        do {
            let (data, response) = try await session.data(for: request)
            guard let http = response as? HTTPURLResponse else {
                return .failure("服务没有返回有效的 HTTP 响应。")
            }
            guard (200...299).contains(http.statusCode) else {
                return .failure("HTTP \(http.statusCode)，请检查服务地址、模型和密钥。")
            }
            guard !data.isEmpty else {
                return .failure("服务返回了空响应体。")
            }
            // 只判定「可解析」，不关心具体字段，也不虚构成功内容。
            guard (try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])) != nil else {
                return .failure("服务返回了无法解析的响应体。")
            }
            let elapsed = max(0, Int((Date().timeIntervalSince(startedAt) * 1000).rounded()))
            return .success("连接成功：\(connection.model)（\(elapsed) ms）")
        } catch {
            return .failure(error.localizedDescription)
        }
    }

    /// 禁止重定向，避免密钥被转发到非预期地址。
    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(
            _ session: URLSession,
            task: URLSessionTask,
            willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest,
            completionHandler: @escaping @Sendable (URLRequest?) -> Void
        ) {
            completionHandler(nil)
        }
    }
}
