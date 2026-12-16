import SwiftUI
import PhotosUI
import ImageIO
import UniformTypeIdentifiers

// MARK: - Store

/// 聊天背景的全局状态：设置写 UserDefaults，自选照片写 Application Support。
///
/// 照片按最长边 2048px 下采样后以 JPEG 落盘，避免把相机原图（可能 40MB+）常驻内存。
@MainActor @Observable
final class ChatWallpaperStore {
    private(set) var settings: ChatWallpaperSettings
    private(set) var photo: UIImage?
    private(set) var isSavingPhoto = false

    private let defaults: UserDefaults
    private let directory: URL

    init(defaults: UserDefaults = .standard, directory: URL? = nil) {
        self.defaults = defaults
        self.directory = directory ?? URL.applicationSupportDirectory
            .appending(path: "LumaLocal/Wallpaper", directoryHint: .isDirectory)
        var loaded = ChatWallpaperSettings.decode(defaults.data(forKey: ChatWallpaperSettings.storageKey))
        let image = UIImage(contentsOfFile: self.directory
            .appending(path: ChatWallpaperSettings.photoFilename).path(percentEncoded: false))
        if image == nil {
            // 照片文件丢失（例如从备份恢复了设置但没有照片）：回退渐变，不显示空白。
            loaded.hasPhoto = false
            if loaded.style == .photo { loaded.style = .luma }
        }
        settings = loaded
        photo = loaded.hasPhoto ? image : nil
    }

    func select(_ style: ChatWallpaperStyle) {
        guard style != .photo || settings.hasPhoto else { return }
        update { $0.style = style }
    }

    func selectAvatarStyle(_ avatarStyle: ChatAvatarStyle) {
        update { $0.avatarStyle = avatarStyle }
    }

    func setPhotoDim(_ value: Double) {
        update { $0.photoDim = ChatWallpaperSettings.clampDim(value) }
    }

    func setPhotoBlur(_ value: Bool) {
        update { $0.photoBlur = value }
    }

    /// 保存用户选择的照片并切换到照片背景。
    func savePhoto(_ data: Data) async throws {
        guard !isSavingPhoto else { return }
        isSavingPhoto = true
        defer { isSavingPhoto = false }
        let directory = directory
        let jpeg: Data = try await Task.detached(priority: .userInitiated) {
            try Self.downsampledJPEG(data, maxPixel: 2048)
        }.value
        try Task.checkCancellation()
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let url = directory.appending(path: ChatWallpaperSettings.photoFilename)
        try jpeg.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        photo = UIImage(data: jpeg)
        update {
            $0.hasPhoto = true
            $0.style = .photo
        }
    }

    func removePhoto() throws {
        guard !isSavingPhoto else { return }
        let url = directory.appending(path: ChatWallpaperSettings.photoFilename)
        do {
            try FileManager.default.removeItem(at: url)
        } catch CocoaError.fileNoSuchFile {
            // A missing file is already in the desired state.
        }
        photo = nil
        update {
            $0.hasPhoto = false
            if $0.style == .photo { $0.style = .luma }
        }
    }

    private func update(_ change: (inout ChatWallpaperSettings) -> Void) {
        var next = settings
        change(&next)
        guard next != settings else { return }
        settings = next
        defaults.set(next.encoded(), forKey: ChatWallpaperSettings.storageKey)
    }

    enum Failure: LocalizedError {
        case unreadable
        var errorDescription: String? { "无法读取所选照片。" }
    }

    private nonisolated static func downsampledJPEG(_ data: Data, maxPixel: Int) throws -> Data {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { throw Failure.unreadable }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixel,
            kCGImageSourceCreateThumbnailWithTransform: true
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            throw Failure.unreadable
        }
        let output = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(
            output, UTType.jpeg.identifier as CFString, 1, nil) else { throw Failure.unreadable }
        CGImageDestinationAddImage(destination, image,
                                   [kCGImageDestinationLossyCompressionQuality: 0.85] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { throw Failure.unreadable }
        return output as Data
    }
}

// MARK: - 背景视图

/// 聊天页背景：纯色 / 渐变（安卓 LumaBackdrop 同款绘制）/ 自选照片。
struct ChatWallpaperView: View {
    let settings: ChatWallpaperSettings
    let photo: UIImage?

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        switch settings.effectiveStyle {
        case .classic:
            Group {
                if settings.avatarStyle == .wechat {
                    Color(uiColor: UIColor { traits in
                        traits.userInterfaceStyle == .dark
                            ? UIColor(red: 17.0 / 255, green: 17.0 / 255, blue: 17.0 / 255, alpha: 1)
                            : UIColor(red: 237.0 / 255, green: 237.0 / 255, blue: 237.0 / 255, alpha: 1)
                    })
                } else {
                    Color(uiColor: .systemBackground)
                }
            }
            .ignoresSafeArea()
            .accessibilityHidden(true)
        case .photo:
            if let photo {
                Color.clear
                    .overlay {
                        Image(uiImage: photo)
                            .resizable()
                            .scaledToFill()
                            .blur(radius: settings.photoBlur ? 18 : 0, opaque: true)
                    }
                    .overlay {
                        // 深色模式额外压暗，保证浅色文字与深色气泡的对比度。
                        Color.black.opacity(settings.photoDim + (colorScheme == .dark ? 0.15 : 0))
                    }
                    .clipped()
                    .ignoresSafeArea()
                    .accessibilityHidden(true)
            } else {
                LumaBackdrop()
            }
        default:
            LumaBackdrop(palette: settings.effectiveStyle.palette(dark: colorScheme == .dark))
        }
    }
}

extension View {
    /// 让当前页面使用全局聊天背景。
    func chatWallpaperBackground(_ store: ChatWallpaperStore) -> some View {
        background { ChatWallpaperView(settings: store.settings, photo: store.photo) }
    }
}

private extension ChatWallpaperStyle {
    func palette(dark: Bool) -> LumaBackdrop.Palette {
        switch self {
        case .luma, .classic, .photo:
            return .luma(dark: dark)
        case .dusk:
            return dark
                ? .init(baseTop: 0x0B0612, baseBottom: 0x130A1C,
                          glows: [0xB0398F, 0x6A3CFF, 0x8E2DE2], glowOpacity: [0.30, 0.30, 0.34])
                : .init(baseTop: 0xFBF6FD, baseBottom: 0xF1E8F8,
                          glows: [0xF6A5D8, 0xB9A3FF, 0xD59BFF], glowOpacity: [0.30, 0.28, 0.30])
        case .ocean:
            return dark
                ? .init(baseTop: 0x02080F, baseBottom: 0x041220,
                          glows: [0x0077B6, 0x00B4D8, 0x0353A4], glowOpacity: [0.34, 0.30, 0.38])
                : .init(baseTop: 0xF2F9FD, baseBottom: 0xE1F1FA,
                          glows: [0x7CC6FE, 0x8EE3EF, 0x5AA9E6], glowOpacity: [0.28, 0.30, 0.28])
        case .sunset:
            return dark
                ? .init(baseTop: 0x120806, baseBottom: 0x1A0B0A,
                          glows: [0xE85D04, 0xD00060, 0xF48C06], glowOpacity: [0.26, 0.24, 0.28])
                : .init(baseTop: 0xFFF8F3, baseBottom: 0xFDEDE6,
                          glows: [0xFFB38A, 0xFF8FAB, 0xFFD6A5], glowOpacity: [0.34, 0.26, 0.40])
        case .meadow:
            return dark
                ? .init(baseTop: 0x040B07, baseBottom: 0x07130D,
                          glows: [0x2D9C6A, 0x00A6A6, 0x52B788], glowOpacity: [0.26, 0.24, 0.30])
                : .init(baseTop: 0xF5FBF7, baseBottom: 0xE6F4EC,
                          glows: [0x95D5B2, 0x8FE3D6, 0xB7E4C7], glowOpacity: [0.34, 0.28, 0.40])
        case .graphite:
            return dark
                ? .init(baseTop: 0x0A0A0B, baseBottom: 0x121214,
                          glows: [0x3A3A40, 0x2C2C30, 0x505058], glowOpacity: [0.40, 0.40, 0.40])
                : .init(baseTop: 0xF6F6F7, baseBottom: 0xE9E9EC,
                          glows: [0xC7C7CC, 0xD8D8DC, 0xB8B8BE], glowOpacity: [0.40, 0.40, 0.40])
        }
    }
}

// MARK: - 选择器

/// 「聊天背景」设置页：实时预览 + 预设网格 + 自选照片（压暗 / 柔化）。
struct ChatWallpaperPicker: View {
    @Environment(ChatWallpaperStore.self) private var wallpaper
    @Environment(AppLanguageStore.self) private var l10n
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicType
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .subheadline) private var previewHeight: CGFloat = 260

    /// 作为 sheet 弹出时显示「完成」；push 进导航栈时不显示。
    var showsDoneButton = false

    @State private var pickedPhoto: PhotosPickerItem?
    @State private var error: String?

    private var columns: [GridItem] {
        [.init(.adaptive(minimum: dynamicType.isAccessibilitySize ? 145 : 92,
                         maximum: dynamicType.isAccessibilitySize ? 220 : 120), spacing: 12)]
    }

    var body: some View {
        let isSaving = wallpaper.isSavingPhoto
        let photoPickerTitle = l10n.t(wallpaper.settings.hasPhoto ? "更换照片" : "从照片中选取")
        Form {
            Section {
                ChatWallpaperPreview(settings: wallpaper.settings, photo: wallpaper.photo)
                    .frame(height: min(previewHeight, 440))
                    .listRowInsets(EdgeInsets())
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(l10n.t("背景预览"))
                    .accessibilityValue(l10n.t(wallpaper.settings.effectiveStyle.title))
                    .accessibilityIdentifier("wallpaper-preview")
            }

            Section(l10n.t("头像与气泡样式")) {
                ForEach(ChatAvatarStyle.allCases) { avatarStyle in
                    Button {
                        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.18)) {
                            wallpaper.selectAvatarStyle(avatarStyle)
                        }
                    } label: {
                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(l10n.t(avatarStyle.title))
                                    .foregroundStyle(.primary)
                                Text(l10n.t(avatarStyle.subtitle))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if wallpaper.settings.avatarStyle == avatarStyle {
                                Image(systemName: "checkmark")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(Color.accentColor)
                            }
                        }
                    }
                    .accessibilityIdentifier("chat-avatar-style-\(avatarStyle.rawValue)")
                }
            }

            Section(l10n.t("预设")) {
                LazyVGrid(columns: columns, spacing: 14) {
                    tile(.classic)
                    ForEach(ChatWallpaperStyle.gradientPresets) { tile($0) }
                    if wallpaper.settings.hasPhoto { tile(.photo) }
                }
                .padding(.vertical, 6)
            }

            Section {
                PhotosPicker(selection: $pickedPhoto, matching: .images, photoLibrary: .shared()) {
                    HStack {
                        Label(photoPickerTitle, systemImage: "photo.on.rectangle.angled")
                        Spacer()
                        if isSaving { ProgressView() }
                    }
                }
                .disabled(wallpaper.isSavingPhoto)
                .accessibilityIdentifier("wallpaper-pick-photo")

                if wallpaper.settings.hasPhoto {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(l10n.t("压暗"))
                            Spacer()
                            Text(wallpaper.settings.photoDim, format: .percent.precision(.fractionLength(0)))
                                .foregroundStyle(.secondary)
                                .monospacedDigit()
                        }
                        Slider(value: Binding(get: { wallpaper.settings.photoDim },
                                              set: { wallpaper.setPhotoDim($0) }),
                               in: ChatWallpaperSettings.dimRange) {
                            Text(l10n.t("压暗"))
                        } minimumValueLabel: {
                            Image(systemName: "sun.max").accessibilityHidden(true)
                        } maximumValueLabel: {
                            Image(systemName: "moon").accessibilityHidden(true)
                        }
                    }
                    Toggle(l10n.t("柔化背景"), isOn: Binding(get: { wallpaper.settings.photoBlur },
                                                          set: { wallpaper.setPhotoBlur($0) }))
                    Button(l10n.t("移除照片"), role: .destructive) {
                        do {
                            try wallpaper.removePhoto()
                            error = nil
                        } catch {
                            self.error = l10n.t("无法移除背景照片。")
                        }
                    }
                    .disabled(wallpaper.isSavingPhoto)
                }
                if let error {
                    Text(error).font(.footnote).foregroundStyle(.red)
                }
            } header: {
                Text(l10n.t("自定义"))
            } footer: {
                Text(l10n.t("照片仅保存在这台设备上。压暗与柔化可以让气泡文字更清晰。"))
            }
        }
        .scrollContentBackground(.hidden)
        .background(Color(uiColor: .systemGroupedBackground))
        .navigationTitle(l10n.t("聊天背景"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if showsDoneButton {
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("完成")) { dismiss() }
                }
            }
        }
        .sensoryFeedback(.selection, trigger: wallpaper.settings.style)
        .onChange(of: pickedPhoto) { _, item in
            guard let item else { return }
            Task { await load(item) }
        }
        .accessibilityIdentifier("chat-wallpaper-picker")
    }

    private func tile(_ style: ChatWallpaperStyle) -> some View {
        let selected = wallpaper.settings.effectiveStyle == style
        return Button {
            withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.2)) { wallpaper.select(style) }
        } label: {
            VStack(spacing: 6) {
                ChatWallpaperPreview(settings: ChatWallpaperSettings(
                    style: style, photoDim: wallpaper.settings.photoDim,
                    photoBlur: wallpaper.settings.photoBlur, hasPhoto: wallpaper.settings.hasPhoto,
                    avatarStyle: wallpaper.settings.avatarStyle
                ), photo: wallpaper.photo, compact: true)
                .aspectRatio(0.56, contentMode: .fit)
                .clipShape(.rect(cornerRadius: 14, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .strokeBorder(selected ? Color.accentColor : Color.primary.opacity(0.12),
                                      lineWidth: selected ? 3 : 0.5)
                }
                .overlay(alignment: .bottomTrailing) {
                    if selected {
                        Image(systemName: "checkmark.circle.fill")
                            .symbolRenderingMode(.palette)
                            .foregroundStyle(.white, Color.accentColor)
                            .font(.title3)
                            .padding(6)
                            .transition(.scale.combined(with: .opacity))
                    }
                }
                Text(l10n.t(style.title))
                    .font(.caption)
                    .foregroundStyle(selected ? Color.accentColor : Color.primary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(l10n.t(style.title))
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("wallpaper-\(style.rawValue)")
    }

    private func load(_ item: PhotosPickerItem) async {
        error = nil
        defer { pickedPhoto = nil }
        do {
            guard let data = try await item.loadTransferable(type: Data.self) else {
                throw ChatWallpaperStore.Failure.unreadable
            }
            try await wallpaper.savePhoto(data)
        } catch {
            self.error = l10n.t("无法读取所选照片。")
        }
    }
}

/// 迷你聊天预览：背景 + 一来一回两条示例气泡（预设缩略图与顶部大预览共用）。
private struct ChatWallpaperPreview: View {
    let settings: ChatWallpaperSettings
    let photo: UIImage?
    var compact = false

    @Environment(AppLanguageStore.self) private var l10n
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    var body: some View {
        let floating = settings.usesFloatingBubbles && !reduceTransparency
        let showsTopPoster = !compact && settings.avatarStyle != .wechat
        ChatWallpaperView(settings: settings, photo: photo)
            .overlay {
                VStack(spacing: compact ? 5 : 10) {
                    if showsTopPoster {
                        VStack(spacing: 0) {
                            Circle()
                                .fill(Color.accentColor.opacity(0.24))
                                .frame(width: 44, height: 44)
                                .overlay {
                                    Text("TA")
                                        .font(.system(size: 16, weight: .semibold, design: .rounded))
                                        .foregroundStyle(Color.accentColor)
                                }
                            Text("Luma ›")
                                .font(.system(size: 11, weight: .semibold))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 3)
                                .background(.regularMaterial, in: Capsule())
                                .padding(.top, -7)
                        }
                        .padding(.bottom, 4)
                    }
                    Spacer(minLength: 0)
                    bubble(compact ? nil : l10n.t("今天过得怎么样？"), outgoing: false, floating: floating)
                    bubble(compact ? nil : l10n.t("还不错，想和你聊聊 ✨"), outgoing: true, floating: floating)
                    if !compact && !showsTopPoster {
                        bubble(l10n.t("好呀，我在听。"), outgoing: false, floating: floating)
                    }
                }
                .padding(compact ? 8 : 16)
            }
            .clipped()
    }

    @ViewBuilder
    private func bubble(_ text: String?, outgoing: Bool, floating: Bool) -> some View {
        let avatarMode = settings.avatarStyle
        let isWeChat = avatarMode == .wechat
        let showLeftAvatar = !outgoing && (isWeChat || avatarMode == .classic)
        let showRightAvatar = outgoing && isWeChat
        let avatarSize: CGFloat = compact ? 14 : 36
        let corner: CGFloat = isWeChat ? (compact ? 3 : 6) : avatarSize / 2
        HStack(alignment: isWeChat ? .top : .bottom, spacing: compact ? 4 : 8) {
            if outgoing { Spacer(minLength: 0) }
            if showLeftAvatar {
                RoundedRectangle(cornerRadius: corner, style: .continuous)
                    .fill(Color.accentColor.opacity(0.26))
                    .frame(width: avatarSize, height: avatarSize)
                    .overlay {
                        if !compact {
                            Text("TA")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(Color.accentColor)
                        }
                    }
            }
            Group {
                if let text {
                    Text(text)
                        .font(.subheadline)
                        .padding(.horizontal, 12)
                        .padding(.vertical, isWeChat ? 9 : 7)
                } else {
                    Color.clear.frame(width: outgoing ? 34 : 42, height: 12)
                }
            }
            .foregroundStyle(
                outgoing
                    ? (isWeChat ? MessageBubbleStyle.wechatOutgoingTextColor : Color.white)
                    : Color.primary
            )
            .background {
                if isWeChat {
                    RoundedRectangle(cornerRadius: compact ? 3 : 6, style: .continuous)
                        .fill(outgoing ? AnyShapeStyle(MessageBubbleStyle.wechatOutgoingColor)
                              : MessageBubbleStyle.wechatIncomingFill(floating: floating))
                } else {
                    Capsule().fill(outgoing ? AnyShapeStyle(MessageBubbleStyle.outgoingColor)
                                   : MessageBubbleStyle.incomingFill(floating: floating))
                }
            }
            if showRightAvatar {
                RoundedRectangle(cornerRadius: corner, style: .continuous)
                    .fill(Color.secondary.opacity(0.26))
                    .frame(width: avatarSize, height: avatarSize)
                    .overlay {
                        if !compact {
                            Text(l10n.t("我"))
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(.primary)
                        }
                    }
            }
            if !outgoing { Spacer(minLength: 0) }
        }
    }
}

/// 气泡配色：经典背景用「信息」App 原生灰（#E9E9EB / #262629），发送方使用 iMessage 经典蓝渐变；
/// 渐变 / 照片背景用高质感半透明毛玻璃白/深灰，让气泡从背景上自然浮起。
/// 微信风格使用微信经典浅绿/深绿发送气泡与纯白/深灰接收气泡。
enum MessageBubbleStyle {
    // All three backgrounds retain at least 4.5:1 contrast against white body text.
    static let outgoingColor = Color(uiColor: UIColor { traits in
        if traits.accessibilityContrast == .high {
            return UIColor(red: 0, green: 81.0 / 255, blue: 213.0 / 255, alpha: 1)
        }
        if traits.userInterfaceStyle == .dark {
            return UIColor(red: 10.0 / 255, green: 132.0 / 255, blue: 255.0 / 255, alpha: 1)
        }
        return UIColor(red: 0, green: 122.0 / 255, blue: 255.0 / 255, alpha: 1)
    })

    static let wechatOutgoingColor = Color(uiColor: UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 43.0 / 255, green: 158.0 / 255, blue: 75.0 / 255, alpha: 1)
            : UIColor(red: 149.0 / 255, green: 236.0 / 255, blue: 105.0 / 255, alpha: 1)
    })

    static let wechatOutgoingTextColor = Color(uiColor: UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor.white
            : UIColor(red: 17.0 / 255, green: 17.0 / 255, blue: 17.0 / 255, alpha: 1)
    })

    static func wechatIncomingFill(floating: Bool) -> AnyShapeStyle {
        return AnyShapeStyle(Color(uiColor: UIColor { traits in
            if traits.userInterfaceStyle == .dark {
                return UIColor(red: 44.0 / 255, green: 44.0 / 255, blue: 46.0 / 255, alpha: floating ? 0.94 : 1.0)
            }
            return UIColor(white: 1.0, alpha: floating ? 0.95 : 1.0)
        }))
    }

    static let outgoingTopColor = Color(uiColor: UIColor { traits in
        if traits.accessibilityContrast == .high {
            return UIColor(red: 0, green: 98.0 / 255, blue: 230.0 / 255, alpha: 1)
        }
        if traits.userInterfaceStyle == .dark {
            return UIColor(red: 36.0 / 255, green: 152.0 / 255, blue: 255.0 / 255, alpha: 1)
        }
        return UIColor(red: 26.0 / 255, green: 142.0 / 255, blue: 255.0 / 255, alpha: 1)
    })

    static var outgoingGradient: LinearGradient {
        LinearGradient(
            colors: [outgoingTopColor, outgoingColor],
            startPoint: .top,
            endPoint: .bottom
        )
    }

    static func incomingFill(floating: Bool) -> AnyShapeStyle {
        guard floating else {
            return AnyShapeStyle(Color(uiColor: UIColor { traits in
                traits.userInterfaceStyle == .dark
                    ? UIColor(red: 38.0 / 255, green: 38.0 / 255, blue: 41.0 / 255, alpha: 1)
                    : UIColor(red: 233.0 / 255, green: 233.0 / 255, blue: 235.0 / 255, alpha: 1)
            }))
        }
        return AnyShapeStyle(Color(uiColor: UIColor { traits in
            traits.userInterfaceStyle == .dark
                ? UIColor(white: 0.16, alpha: 0.90)
                : UIColor(white: 1.0, alpha: 0.92)
        }))
    }
}
