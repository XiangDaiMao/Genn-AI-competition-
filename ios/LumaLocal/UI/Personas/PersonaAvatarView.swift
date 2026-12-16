import SwiftUI
import Foundation
import ImageIO
import UIKit

/// 角色照片缩略图缓存（对齐 Android `RoleAvatar` 的 LruCache）。
///
/// 角色照片是 <=1024 的 JPEG，但列表/顶栏/编辑页会在不同尺寸反复显示；
/// 这里用 ImageIO 只在后台解码目标像素大小并缓存 `UIImage`，避免每次全量解码。
/// iOS-only：不放进 `ios/scripts/verify.sh` 的 macOS 编译清单（那套只测纯逻辑）。
@MainActor
enum AvatarThumbnailCache {
    /// `UIImage` 在 Swift 6 严格并发下不是 `Sendable`。
    /// 缩略图由后台线程生成后以不可变快照形式回传（`UIImage` 本身不可变，跨线程只读安全）。
    private struct SendableThumbnail: @unchecked Sendable {
        let image: UIImage?
    }

    private static let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.totalCostLimit = 32 * 1024 * 1024
        return cache
    }()

    /// 同步读取缓存。命中时视图首帧直接显示照片，避免先闪一下 SF Symbol。
    static func cachedImage(for attachment: ImageAttachment, pixelSize: Int) -> UIImage? {
        cache.object(forKey: key(filename: attachment.filename, pixelSize: pixelSize))
    }

    static func image(for attachment: ImageAttachment, pixelSize: Int) async -> UIImage? {
        let cacheKey = key(filename: attachment.filename, pixelSize: pixelSize)
        if let cached = cache.object(forKey: cacheKey) { return cached }
        let filename = attachment.filename
        let result = await Task.detached(priority: .userInitiated) {
            Self.makeThumbnail(filename: filename, pixelSize: pixelSize)
        }.value
        guard !Task.isCancelled, let image = result.image else { return nil }
        let cost = image.cgImage.map { $0.width * $0.height * 4 } ?? 0
        cache.setObject(image, forKey: cacheKey, cost: cost)
        return image
    }

    private static func key(filename: String, pixelSize: Int) -> NSString {
        "\(filename)@\(pixelSize)" as NSString
    }

    /// 后台线程执行：读盘 + 按最长边生成缩略图（`WithTransform` 顺带修正 EXIF 方向）。
    private nonisolated static func makeThumbnail(filename: String, pixelSize: Int) -> SendableThumbnail {
        let url = AttachmentStore.shared.fileURL(filename: filename)
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else {
            return SendableThumbnail(image: nil)
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: max(1, pixelSize),
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            return SendableThumbnail(image: nil)
        }
        return SendableThumbnail(image: UIImage(cgImage: image))
    }
}

/// 角色头像：照片优先，SF Symbol 回退的圆形头像。
///
/// 回退顺序（与规格 A3.3 一致）：
/// 1. `photo` 非空且文件能解码 → 显示照片（圆形中心裁切 + 轻薄描边）；
/// 2. 否则 `symbol` 非空 → 显示该 SF Symbol；
/// 3. 否则回退 `"person.crop.circle"`（旧数据没有 `avatarSymbol` 也能显示）。
///
/// 加载中/加载失败都静默回退 Symbol（不显示灰块或 ProgressView），避免列表闪烁。
/// `persona-avatar` identifier 与「角色头像」label 在照片分支同样保留，保护既有 UI 测试。
struct PersonaAvatarView: View {
    let symbol: String?
    let photo: ImageAttachment?
    let size: CGFloat
    /// Optional display name, for a clean letter avatar when no custom image exists.
    let name: String?
    /// `nil` 为圆形头像；传入具体圆角值（如微信风格 `7`）则裁剪为圆角方形。
    let cornerRadius: CGFloat?

    @Environment(\.displayScale) private var displayScale
    @State private var loadedPhoto: UIImage?
    @State private var loadedPhotoKey: String?

    init(symbol: String?, photo: ImageAttachment? = nil, size: CGFloat = 44,
         name: String? = nil, cornerRadius: CGFloat? = nil) {
        self.symbol = symbol
        self.photo = photo
        self.size = size
        self.name = name
        self.cornerRadius = cornerRadius
    }

    private var clipShape: AnyShape {
        if let cornerRadius {
            return AnyShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        }
        return AnyShape(Circle())
    }

    var body: some View {
        ZStack {
            if let displayedPhoto {
                Image(uiImage: displayedPhoto)
                    .resizable()
                    .interpolation(.high)
                    .scaledToFill()
                    .frame(width: size, height: size)
                    .clipShape(clipShape)
                    .overlay { rim }
                    .accessibilityHidden(true)
            } else {
                ZStack {
                    // 不透明底色：默认头像会悬浮在聊天内容之上，
                    // 半透明填充会让底下的文字透出来，导致头像与对话都难以辨认。
                    if let cornerRadius {
                        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                            .fill(Color(uiColor: .secondarySystemBackground))
                        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                            .fill(Color.accentColor.opacity(0.16))
                    } else {
                        Circle()
                            .fill(Color(uiColor: .secondarySystemBackground))
                        Circle()
                            .fill(Color.accentColor.opacity(0.16))
                    }
                    if let initial = fallbackInitial {
                        Text(initial)
                            .font(.system(size: size * 0.44, weight: .semibold, design: .rounded))
                            .foregroundStyle(Color.accentColor)
                            .minimumScaleFactor(0.5)
                    } else {
                        Image(systemName: resolvedSymbol)
                            .resizable()
                            .scaledToFit()
                            .padding(size * 0.22)
                            .foregroundStyle(Color.accentColor)
                    }
                }
                .frame(width: size, height: size)
                .clipShape(clipShape)
                .overlay { rim }
                .accessibilityHidden(true)
            }
        }
        .frame(width: size, height: size)
        .accessibilityElement(children: .ignore)
        .accessibilityIdentifier("persona-avatar")
        .accessibilityLabel("角色头像")
        .task(id: loadKey) { await loadPhoto() }
    }

    /// Reuse an already-decoded thumbnail on the initial render. The stored
    /// image is keyed so a changed photo never displays a stale portrait.
    @MainActor private var displayedPhoto: UIImage? {
        guard let photo else { return nil }
        if loadedPhotoKey == loadKey { return loadedPhoto }
        return AvatarThumbnailCache.cachedImage(for: photo, pixelSize: pixelSize)
    }

    /// 同尺寸下按文件名区分，照片替换/移除时 `.task(id:)` 会重新加载并清空旧图。
    private var loadKey: String {
        guard let photo else { return "symbol" }
        return "\(photo.filename)@\(pixelSize)"
    }

    private var pixelSize: Int {
        max(1, Int((size * displayScale).rounded(.up)))
    }

    /// 单层动态分隔线：在明暗外观下都能轻柔地勾勒轮廓，
    /// 不叠加额外渐变或玻璃特效，避免抢走头像内容的视觉焦点。
    @ViewBuilder
    private var rim: some View {
        if let cornerRadius {
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .strokeBorder(Color(uiColor: .separator).opacity(0.35), lineWidth: 0.5)
        } else {
            Circle()
                .strokeBorder(Color(uiColor: .separator).opacity(0.45), lineWidth: 0.6)
        }
    }

    /// iMessage/Telegram-like fallback for roles that have not selected a
    /// meaningful SF Symbol. Explicitly customized symbols are preserved.
    private var fallbackInitial: String? {
        let rawSymbol = symbol?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard rawSymbol.isEmpty || rawSymbol == "person.crop.circle" ||
              rawSymbol == "person.crop.circle.fill" else { return nil }
        let trimmed = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? nil : String(trimmed.prefix(1)).uppercased()
    }

    private var resolvedSymbol: String {
        let trimmed = symbol?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? "person.crop.circle" : trimmed
    }

    private func loadPhoto() async {
        loadedPhoto = nil
        loadedPhotoKey = nil
        guard let photo else { return }
        let requestedKey = loadKey
        if let cached = AvatarThumbnailCache.cachedImage(for: photo, pixelSize: pixelSize) {
            loadedPhoto = cached
            loadedPhotoKey = requestedKey
            return
        }
        let image = await AvatarThumbnailCache.image(for: photo, pixelSize: pixelSize)
        guard !Task.isCancelled, requestedKey == loadKey else { return }
        loadedPhoto = image
        loadedPhotoKey = requestedKey
    }
}
