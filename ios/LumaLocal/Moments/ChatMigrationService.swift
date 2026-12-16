import CoreImage
import CoreImage.CIFilterBuiltins
import Darwin
import Foundation
import Network
import SwiftUI
import UIKit
import Vision
import VisionKit

struct ChatMigrationError: LocalizedError, Sendable {
    let message: String
    var errorDescription: String? { message }
}

// MARK: - 通用高精度二维码渲染与扫描工具

enum GennQRCodeToolkit {
    @MainActor private static let ciContext = CIContext()

    /// 生成带标准白边（Quiet Zone）的高对比度二维码 PNG，真机远距离也能瞬间识别。
    @MainActor
    static func renderPNG(from text: String, correctionLevel: String = "M", scale: CGFloat = 10) -> Data? {
        guard let messageData = text.data(using: .utf8), !messageData.isEmpty else { return nil }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = messageData
        filter.correctionLevel = correctionLevel
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        guard let cgImage = ciContext.createCGImage(scaled, from: scaled.extent) else { return nil }

        let qrImage = UIImage(cgImage: cgImage)
        let padding: CGFloat = 24
        let canvasSize = CGSize(
            width: qrImage.size.width + padding * 2,
            height: qrImage.size.height + padding * 2
        )
        let renderer = UIGraphicsImageRenderer(size: canvasSize)
        let finalImage = renderer.image { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(origin: .zero, size: canvasSize))
            ctx.cgContext.interpolationQuality = .none
            qrImage.draw(in: CGRect(origin: CGPoint(x: padding, y: padding), size: qrImage.size))
        }
        return finalImage.pngData()
    }

    /// 从相册图片字节中识别二维码文本（支持多码时取第一条有效载荷）。
    static func detectQRStrings(in imageData: Data) throws -> [String] {
        let request = VNDetectBarcodesRequest()
        request.symbologies = [.qr]
        try VNImageRequestHandler(data: imageData, options: [:]).perform([request])
        return request.results?.compactMap(\.payloadStringValue) ?? []
    }
}

struct GennQRShareImage: Transferable {
    let data: Data
    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .png) { $0.data }
    }
}

/// 可复用的实时摄像头二维码扫描器：支持单码一次回调，也支持长世界观分片二维码连续收集不中断。
struct GennQRCodeCameraScanner: UIViewControllerRepresentable {
    var continuous: Bool = false
    let onScanned: (String) -> Void
    let onFailure: (String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(continuous: continuous, onScanned: onScanned, onFailure: onFailure)
    }

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let scanner = DataScannerViewController(
            recognizedDataTypes: [.barcode(symbologies: [.qr])],
            qualityLevel: .accurate,
            recognizesMultipleItems: false,
            isHighFrameRateTrackingEnabled: false,
            isPinchToZoomEnabled: true,
            isGuidanceEnabled: true,
            isHighlightingEnabled: true
        )
        scanner.delegate = context.coordinator
        let coordinator = context.coordinator
        Task { @MainActor in
            do {
                try scanner.startScanning()
            } catch {
                coordinator.fail("相机无法启动扫描：\(error.localizedDescription)")
            }
        }
        return scanner
    }

    func updateUIViewController(_ scanner: DataScannerViewController, context: Context) {}

    static func dismantleUIViewController(_ scanner: DataScannerViewController, coordinator: Coordinator) {
        scanner.stopScanning()
    }

    @MainActor
    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        let continuous: Bool
        let onScanned: (String) -> Void
        let onFailure: (String) -> Void
        private var consumed = false
        private var seenPayloads: Set<String> = []

        init(
            continuous: Bool,
            onScanned: @escaping (String) -> Void,
            onFailure: @escaping (String) -> Void
        ) {
            self.continuous = continuous
            self.onScanned = onScanned
            self.onFailure = onFailure
        }

        private func handleBarcode(_ value: String, scanner: DataScannerViewController) {
            if continuous {
                guard seenPayloads.insert(value).inserted else { return }
                onScanned(value)
            } else {
                guard !consumed else { return }
                consumed = true
                scanner.stopScanning()
                onScanned(value)
            }
        }

        func dataScanner(
            _ dataScanner: DataScannerViewController,
            didAdd addedItems: [RecognizedItem],
            allItems: [RecognizedItem]
        ) {
            for item in addedItems {
                if case .barcode(let barcode) = item, let value = barcode.payloadStringValue {
                    handleBarcode(value, scanner: dataScanner)
                    if !continuous { return }
                }
            }
        }

        func dataScanner(_ dataScanner: DataScannerViewController, didTapOn item: RecognizedItem) {
            if case .barcode(let barcode) = item, let value = barcode.payloadStringValue {
                handleBarcode(value, scanner: dataScanner)
            }
        }

        func dataScanner(
            _ dataScanner: DataScannerViewController,
            becameUnavailableWithError error: Error
        ) {
            fail("相机扫描中断：\(error.localizedDescription)")
        }

        func fail(_ message: String) {
            guard !consumed else { return }
            consumed = true
            onFailure(message)
        }
    }
}

// MARK: - 微信式局域网扫码聊天记录迁移协议与一次性本地 HTTP 传输服务

struct ChatMigrationLink: Equatable, Sendable {
    let host: String
    let port: UInt16
    let token: String
    let conversationCount: Int
    let byteCount: Int

    var qrString: String {
        "genn://chat-migrate?host=\(host)&port=\(port)&token=\(token)&count=\(conversationCount)&bytes=\(byteCount)"
    }

    var downloadURL: URL? {
        var components = URLComponents()
        components.scheme = "http"
        components.host = host
        components.port = Int(port)
        components.path = "/migrate"
        components.queryItems = [URLQueryItem(name: "token", value: token)]
        return components.url
    }

    static func parse(_ raw: String) -> ChatMigrationLink? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let components = URLComponents(string: trimmed) else { return nil }
        if components.scheme == "genn", components.host == "chat-migrate" {
            let items = Dictionary(
                uniqueKeysWithValues: (components.queryItems ?? []).compactMap { item in
                    item.value.map { (item.name, $0) }
                }
            )
            guard let host = items["host"], !host.isEmpty,
                  let portRaw = items["port"], let port = UInt16(portRaw), port > 0,
                  let token = items["token"], !token.isEmpty else {
                return nil
            }
            let count = Int(items["count"] ?? "") ?? 0
            let bytes = Int(items["bytes"] ?? "") ?? 0
            return ChatMigrationLink(
                host: host,
                port: port,
                token: token,
                conversationCount: count,
                byteCount: bytes
            )
        }
        // 也允许直接粘贴 http://192.168.x.x:port/migrate?token=xxxx
        if components.scheme == "http",
           let host = components.host, !host.isEmpty,
           let portInt = components.port, let port = UInt16(exactly: portInt),
           let token = components.queryItems?.first(where: { $0.name == "token" })?.value,
           !token.isEmpty {
            return ChatMigrationLink(host: host, port: port, token: token, conversationCount: 0, byteCount: 0)
        }
        return nil
    }
}

/// 纯本机一次性局域网迁移传输服务（类似微信「迁移聊天记录到另一台设备」）。
/// 仅在当前 Wi-Fi 局域网响应带一次性配对令牌的下载请求，关闭页面即停止监听。
@MainActor
@Observable
final class LocalChatMigrationServer {
    enum State: Equatable {
        case idle
        case starting
        case ready(ChatMigrationLink)
        case transferring
        case completed
        case failed(String)
    }

    private(set) var state: State = .idle
    private var listener: NWListener?
    private let queue = DispatchQueue(label: "com.luma.local.chat-migration-server")

    func start(archiveData: Data, conversationCount: Int) {
        stop()
        guard let ip = Self.localWiFiIPv4Address() else {
            state = .failed("未检测到局域网 Wi-Fi 地址。请确保手机已连接 Wi-Fi，或改用下方的「隔空投送 / 文件导出」或「iCloud 云盘备份」。")
            return
        }
        let token = Self.generateToken()
        state = .starting

        do {
            let params = NWParameters.tcp
            params.allowLocalEndpointReuse = true
            let listener = try NWListener(using: params, on: .any)
            self.listener = listener

            listener.stateUpdateHandler = { [weak self] newState in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    switch newState {
                    case .ready:
                        if let port = listener.port?.rawValue, port > 0 {
                            let link = ChatMigrationLink(
                                host: ip,
                                port: port,
                                token: token,
                                conversationCount: conversationCount,
                                byteCount: archiveData.count
                            )
                            self.state = .ready(link)
                        } else {
                            self.state = .failed("局域网迁移端口分配失败，请重试。")
                        }
                    case .failed(let error):
                        self.state = .failed("局域网传输启动失败：\(error.localizedDescription)")
                    default:
                        break
                    }
                }
            }

            listener.newConnectionHandler = { [weak self] connection in
                self?.handle(connection: connection, expectedToken: token, payload: archiveData)
            }
            listener.start(queue: queue)
        } catch {
            state = .failed("无法开启本地传输服务：\(error.localizedDescription)")
        }
    }

    func stop() {
        listener?.cancel()
        listener = nil
        state = .idle
    }

    private nonisolated func handle(
        connection: NWConnection,
        expectedToken: String,
        payload: Data
    ) {
        connection.start(queue: queue)
        connection.receive(minimumIncompleteLength: 1, maximumLength: 8_192) { [weak self] data, _, _, error in
            guard error == nil, let data, let requestText = String(data: data, encoding: .utf8) else {
                connection.cancel()
                return
            }
            let firstLine = requestText.components(separatedBy: "\r\n").first ?? ""
            let parts = firstLine.split(separator: " ")
            guard parts.count >= 2, parts[0] == "GET" else {
                Self.sendText(connection: connection, status: "405 Method Not Allowed", body: "Method Not Allowed")
                return
            }
            let target = String(parts[1])
            let urlComponents = URLComponents(string: "http://localhost" + target)
            let token = urlComponents?.queryItems?.first(where: { $0.name == "token" })?.value
            guard urlComponents?.path == "/migrate", token == expectedToken else {
                Self.sendText(connection: connection, status: "403 Forbidden", body: "Invalid migration token")
                return
            }

            Task { @MainActor [weak self] in
                self?.state = .transferring
            }

            let header = [
                "HTTP/1.1 200 OK",
                "Content-Type: application/zip",
                "Content-Length: \(payload.count)",
                "Connection: close",
                "",
                ""
            ].joined(separator: "\r\n")
            var response = Data(header.utf8)
            response.append(payload)
            connection.send(content: response, completion: .contentProcessed { sendError in
                connection.cancel()
                Task { @MainActor [weak self] in
                    if let sendError {
                        self?.state = .failed("发送中断：\(sendError.localizedDescription)")
                    } else {
                        self?.state = .completed
                    }
                }
            })
        }
    }

    private nonisolated static func sendText(connection: NWConnection, status: String, body: String) {
        let bodyData = Data(body.utf8)
        let header = [
            "HTTP/1.1 \(status)",
            "Content-Type: text/plain; charset=utf-8",
            "Content-Length: \(bodyData.count)",
            "Connection: close",
            "",
            ""
        ].joined(separator: "\r\n")
        var data = Data(header.utf8)
        data.append(bodyData)
        connection.send(content: data, completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    private static func generateToken() -> String {
        let chars = Array("ABCDEFGHJKLMNPQRSTUVWXYZ23456789")
        return String((0..<8).map { _ in chars[Int.random(in: 0..<chars.count)] })
    }

    /// 查找当前 Wi-Fi（en0 / en1 / bridge100）的 IPv4 地址。
    static func localWiFiIPv4Address() -> String? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let firstAddr = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }

        var fallback: String?
        var cursor: UnsafeMutablePointer<ifaddrs>? = firstAddr
        while let current = cursor {
            let flags = Int32(current.pointee.ifa_flags)
            let isUp = (flags & IFF_UP) != 0
            let isLoopback = (flags & IFF_LOOPBACK) != 0
            if isUp && !isLoopback, let addr = current.pointee.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET) {
                let name = String(cString: current.pointee.ifa_name)
                var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                let res = getnameinfo(
                    addr,
                    socklen_t(addr.pointee.sa_len),
                    &hostname,
                    socklen_t(hostname.count),
                    nil,
                    0,
                    NI_NUMERICHOST
                )
                if res == 0 {
                    let ip = String(cString: hostname)
                    if name == "en0" { return ip }
                    if name == "en1" || name == "bridge100" { fallback = ip }
                }
            }
            cursor = current.pointee.ifa_next
        }
        return fallback
    }

    /// 从局域网迁移链接拉取 ZIP 备份包。
    static func downloadArchive(from link: ChatMigrationLink) async throws -> Data {
        guard let url = link.downloadURL else {
            throw ChatMigrationError(message: "迁移二维码地址无效。")
        }
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 30
        config.timeoutIntervalForResource = 300
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }
        let (data, response) = try await session.data(from: url)
        if let http = response as? HTTPURLResponse, http.statusCode != 200 {
            throw ChatMigrationError(message: "迁移连接被拒绝（HTTP \(http.statusCode)），请确认旧设备仍停留在二维码页。")
        }
        guard !data.isEmpty else {
            throw ChatMigrationError(message: "未收到有效的聊天记录数据。")
        }
        return data
    }
}

// MARK: - iCloud 云盘聊天记录备份与恢复管理器（自动兼容专属容器与个人签名书签目录）

struct ICloudBackupSnapshot: Identifiable, Equatable, Sendable {
    let url: URL
    let filename: String
    let modifiedAt: Date
    let byteCount: Int
    let isUbiquitous: Bool

    var id: String { url.absoluteString }

    var formattedSize: String {
        ByteCountFormatter.string(fromByteCount: Int64(byteCount), countStyle: .file)
    }
}

@MainActor
@Observable
final class ICloudChatBackupManager {
    private static let bookmarkKey = "genn.icloud.backupFolderBookmark.v1"
    private static let folderNameKey = "genn.icloud.backupFolderName.v1"

    private(set) var snapshots: [ICloudBackupSnapshot] = []
    private(set) var connectedFolderName: String?
    private(set) var usesNativeUbiquityContainer = false
    private(set) var isBusy = false
    var statusMessage: String?

    var isFolderConnected: Bool {
        usesNativeUbiquityContainer || connectedFolderName != nil
    }

    init() {
        refreshConnectionState()
    }

    func refreshConnectionState() {
        if let container = FileManager.default.url(forUbiquityContainerIdentifier: nil) {
            usesNativeUbiquityContainer = true
            connectedFolderName = "iCloud 云盘 · Genn AI"
            _ = container
            return
        }
        usesNativeUbiquityContainer = false
        if UserDefaults.standard.data(forKey: Self.bookmarkKey) != nil {
            connectedFolderName = UserDefaults.standard.string(forKey: Self.folderNameKey) ?? "iCloud 云盘已选目录"
        } else {
            connectedFolderName = nil
        }
    }

    /// 绑定用户在系统「文件 / iCloud 云盘」中选中的备份文件夹（持久化 Security-Scoped Bookmark）。
    func bindFolder(_ folderURL: URL) throws {
        let accessed = folderURL.startAccessingSecurityScopedResource()
        defer { if accessed { folderURL.stopAccessingSecurityScopedResource() } }
        let bookmark = try folderURL.bookmarkData(
            options: [],
            includingResourceValuesForKeys: nil,
            relativeTo: nil
        )
        UserDefaults.standard.set(bookmark, forKey: Self.bookmarkKey)
        UserDefaults.standard.set(folderURL.lastPathComponent, forKey: Self.folderNameKey)
        refreshConnectionState()
        refreshSnapshots()
    }

    func unbindFolder() {
        UserDefaults.standard.removeObject(forKey: Self.bookmarkKey)
        UserDefaults.standard.removeObject(forKey: Self.folderNameKey)
        snapshots = []
        refreshConnectionState()
    }

    private func resolveBackupDirectory() -> (url: URL, needsStopAccess: Bool)? {
        if let ubiquity = FileManager.default.url(forUbiquityContainerIdentifier: nil) {
            let dir = ubiquity
                .appendingPathComponent("Documents", isDirectory: true)
                .appendingPathComponent("GennChatBackups", isDirectory: true)
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            return (dir, false)
        }
        guard let bookmark = UserDefaults.standard.data(forKey: Self.bookmarkKey) else { return nil }
        var isStale = false
        guard let url = try? URL(
            resolvingBookmarkData: bookmark,
            options: [],
            relativeTo: nil,
            bookmarkDataIsStale: &isStale
        ) else {
            return nil
        }
        let accessed = url.startAccessingSecurityScopedResource()
        if isStale, let fresh = try? url.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
            UserDefaults.standard.set(fresh, forKey: Self.bookmarkKey)
        }
        return (url, accessed)
    }

    func refreshSnapshots() {
        guard let resolved = resolveBackupDirectory() else {
            snapshots = []
            return
        }
        defer { if resolved.needsStopAccess { resolved.url.stopAccessingSecurityScopedResource() } }
        do {
            let keys: [URLResourceKey] = [.contentModificationDateKey, .fileSizeKey, .isUbiquitousItemKey]
            let items = try FileManager.default.contentsOfDirectory(
                at: resolved.url,
                includingPropertiesForKeys: keys,
                options: [.skipsHiddenFiles]
            )
            let zips = items.filter { $0.pathExtension.lowercased() == "zip" }
            snapshots = zips.compactMap { url -> ICloudBackupSnapshot? in
                let values = try? url.resourceValues(forKeys: Set(keys))
                return ICloudBackupSnapshot(
                    url: url,
                    filename: url.lastPathComponent,
                    modifiedAt: values?.contentModificationDate ?? .distantPast,
                    byteCount: values?.fileSize ?? 0,
                    isUbiquitous: values?.isUbiquitousItem ?? false
                )
            }
            .sorted { $0.modifiedAt > $1.modifiedAt }
        } catch {
            statusMessage = "读取 iCloud 云盘目录失败：\(error.localizedDescription)"
        }
    }

    func saveBackup(data: Data, identityName: String, conversationCount: Int) throws -> ICloudBackupSnapshot {
        guard let resolved = resolveBackupDirectory() else {
            throw ChatMigrationError(message: "请先选择或关联你的 iCloud 云盘备份文件夹。")
        }
        defer { if resolved.needsStopAccess { resolved.url.stopAccessingSecurityScopedResource() } }

        let formatter = DateFormatter()
        formatter.dateFormat = "yyyyMMdd-HHmmss"
        let safeName = identityName
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: ":", with: "_")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let prefix = safeName.isEmpty ? "Genn" : String(safeName.prefix(12))
        let filename = "GennChat_\(prefix)_\(conversationCount)chats_\(formatter.string(from: Date())).zip"
        let targetURL = resolved.url.appendingPathComponent(filename)

        var coordinatorError: NSError?
        var writeError: Error?
        let coordinator = NSFileCoordinator()
        coordinator.coordinate(writingItemAt: targetURL, options: .forReplacing, error: &coordinatorError) { url in
            do {
                try data.write(to: url, options: .atomic)
            } catch {
                writeError = error
            }
        }
        if let coordinatorError { throw coordinatorError }
        if let writeError { throw writeError }

        refreshSnapshots()
        return ICloudBackupSnapshot(
            url: targetURL,
            filename: filename,
            modifiedAt: Date(),
            byteCount: data.count,
            isUbiquitous: true
        )
    }

    func readSnapshot(_ snapshot: ICloudBackupSnapshot) async throws -> Data {
        guard let resolved = resolveBackupDirectory() else {
            throw ChatMigrationError(message: "无法访问已绑定的 iCloud 云盘目录，请重新关联。")
        }
        defer { if resolved.needsStopAccess { resolved.url.stopAccessingSecurityScopedResource() } }

        let targetURL = resolved.url.appendingPathComponent(snapshot.filename)
        try? FileManager.default.startDownloadingUbiquitousItem(at: targetURL)

        return try await Task.detached(priority: .userInitiated) {
            var coordinatorError: NSError?
            var readResult: Result<Data, Error>?
            let coordinator = NSFileCoordinator()
            coordinator.coordinate(readingItemAt: targetURL, options: [], error: &coordinatorError) { url in
                readResult = Result { try Data(contentsOf: url) }
            }
            if let coordinatorError { throw coordinatorError }
            return try readResult?.get() ?? Data()
        }.value
    }

    func deleteSnapshot(_ snapshot: ICloudBackupSnapshot) {
        guard let resolved = resolveBackupDirectory() else { return }
        defer { if resolved.needsStopAccess { resolved.url.stopAccessingSecurityScopedResource() } }
        let targetURL = resolved.url.appendingPathComponent(snapshot.filename)
        try? FileManager.default.removeItem(at: targetURL)
        refreshSnapshots()
    }
}
