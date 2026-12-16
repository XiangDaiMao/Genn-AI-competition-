import Foundation

enum ModelDownloadError: LocalizedError {
    case server(Int), invalidResponse, invalidRange, sizeMismatch, checksumMismatch

    var errorDescription: String? {
        switch self {
        case .server(let status): "下载失败（HTTP \(status)），请稍后重试。"
        case .invalidResponse: "下载服务未返回有效响应。"
        case .invalidRange: "下载服务返回了不匹配的续传范围。"
        case .sizeMismatch: "下载文件大小与目录记录不符，请重试。"
        case .checksumMismatch: "下载文件未通过 SHA-256 校验，请重试。"
        }
    }
}

struct ModelDownloader {
    static func receivedBytes(at file: URL) -> Int64 {
        // URL resource values can cache the size while a transfer is appending.
        let attributes = try? FileManager.default.attributesOfItem(atPath: file.path)
        return (attributes?[.size] as? NSNumber)?.int64Value ?? 0
    }

    /// A 200 response replaces the partial file. Only a matching 206 may append.
    static func writeOffset(status: Int, contentRange: String?, requested: Int64, total: Int64) throws -> Int64 {
        if status == 200 { return 0 }
        guard status == 206 else { throw ModelDownloadError.server(status) }
        guard requested > 0,
              contentRange == "bytes \(requested)-\(total - 1)/\(total)" else {
            throw ModelDownloadError.invalidRange
        }
        return requested
    }

    /// 断网重连 / Range 不匹配或局部文件长度异常时，决定是否应丢弃残片重新下载。
    static func shouldDiscardPartial(for error: Error) -> Bool {
        switch error as? ModelDownloadError {
        case .invalidRange, .sizeMismatch, .checksumMismatch:
            return true
        case .server(let code):
            return code == 416
        default:
            return false
        }
    }

    func fetch(_ model: CatalogModel, from source: ModelDownloadSource = .huggingFace,
               into file: URL, progress: @escaping @Sendable (Int64) -> Void) async throws {
        try Task.checkCancellation()
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        var offset = Self.receivedBytes(at: file)
        if offset == model.byteCount { return }
        if offset > model.byteCount {
            try FileManager.default.removeItem(at: file)
            offset = 0
        }

        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 60
        configuration.timeoutIntervalForResource = 60 * 60
        let (results, continuation) = AsyncThrowingStream<Void, Error>.makeStream()
        let delegate = Transfer(file: file, offset: offset, expected: model.byteCount,
                                progress: progress, result: continuation)
        let callbacks = OperationQueue()
        callbacks.maxConcurrentOperationCount = 1
        let session = URLSession(configuration: configuration, delegate: delegate, delegateQueue: callbacks)
        defer { session.finishTasksAndInvalidate() }

        var request = URLRequest(url: model.downloadURL(from: source))
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        if offset > 0 { request.setValue("bytes=\(offset)-", forHTTPHeaderField: "Range") }
        let task = session.dataTask(with: request)
        // Wait for the delegate to close the partial file before a retry or cancellation.
        let completion = Task {
            var iterator = results.makeAsyncIterator()
            guard try await iterator.next() != nil else { throw ModelDownloadError.invalidResponse }
        }
        try await withTaskCancellationHandler {
            task.resume()
            try await completion.value
        } onCancel: {
            task.cancel()
        }
        try Task.checkCancellation()
    }

    // Mutable transfer state is used only by the session's serial delegate queue.
    private final class Transfer: NSObject, URLSessionDataDelegate, @unchecked Sendable {
        let file: URL
        let expected: Int64
        let progress: @Sendable (Int64) -> Void
        let result: AsyncThrowingStream<Void, Error>.Continuation
        var received: Int64
        var handle: FileHandle?
        var failure: Error?

        init(file: URL, offset: Int64, expected: Int64,
             progress: @escaping @Sendable (Int64) -> Void,
             result: AsyncThrowingStream<Void, Error>.Continuation) {
            self.file = file
            self.received = offset
            self.expected = expected
            self.progress = progress
            self.result = result
        }

        func urlSession(
            _ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
            completionHandler: @escaping @Sendable (URLSession.ResponseDisposition) -> Void
        ) {
            do {
                guard let response = response as? HTTPURLResponse, response.url?.scheme == "https" else {
                    throw ModelDownloadError.invalidResponse
                }
                let offset = try ModelDownloader.writeOffset(
                    status: response.statusCode, contentRange: response.value(forHTTPHeaderField: "Content-Range"),
                    requested: received, total: expected
                )
                try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
                if !FileManager.default.fileExists(atPath: file.path) {
                    try Data().write(to: file)
                }
                let handle = try FileHandle(forWritingTo: file)
                self.handle = handle
                try handle.truncate(atOffset: UInt64(offset))
                try handle.seek(toOffset: UInt64(offset))
                received = offset
                progress(received)
                completionHandler(.allow)
            } catch {
                failure = error
                completionHandler(.cancel)
            }
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
            do {
                guard let handle else { throw ModelDownloadError.invalidResponse }
                guard Int64(data.count) <= expected - received else { throw ModelDownloadError.sizeMismatch }
                try handle.write(contentsOf: data)
                received += Int64(data.count)
                progress(received)
            } catch {
                failure = error
                dataTask.cancel()
            }
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
            do {
                try handle?.close()
                handle = nil
                if let error = failure ?? error { throw error }
                guard received == expected else { throw ModelDownloadError.sizeMismatch }
                result.yield(())
                result.finish()
            } catch {
                result.finish(throwing: error)
            }
        }

        func urlSession(
            _ session: URLSession, task: URLSessionTask,
            willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
            completionHandler: @escaping @Sendable (URLRequest?) -> Void
        ) {
            guard request.url?.scheme == "https" else { completionHandler(nil); return }
            var redirected = request
            redirected.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
            if received > 0 { redirected.setValue("bytes=\(received)-", forHTTPHeaderField: "Range") }
            completionHandler(redirected)
        }
    }
}
