import SwiftUI
import UIKit

/// 消息里的照片：对齐「信息」App 的三种摆放。
///
/// * 1 张：独立的图片气泡，保持原图比例（最长边受限），圆角与文字气泡一致；
/// * 2–3 张：紧贴的拼贴网格；
/// * 4 张及以上：一摞「照片堆叠」，最上面一张端正，下面几张交替倾斜，右上角显示张数。
///
/// 任意形态轻点都会打开全屏相册，左右滑动浏览、可分享。
struct MessagePhotosView: View {
    let attachments: [ImageAttachment]
    /// 用户消息（靠右）为 true：堆叠的倾斜方向与对齐方式随之镜像。
    let trailing: Bool

    @Environment(AppLanguageStore.self) private var l10n
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var gallery: GalleryRequest?
    private let singleMax: CGFloat = 220
    private let stackSide: CGFloat = 176

    private struct GalleryRequest: Identifiable {
        let id = UUID()
        let index: Int
    }

    var body: some View {
        Group {
            switch PhotoStackLayout.mode(for: attachments.count) {
            case .none:
                EmptyView()
            case .single:
                SinglePhotoBubble(attachment: attachments[0], maxSide: singleMax) { gallery = .init(index: 0) }
            case .grid:
                grid
            case .stack:
                stack
            }
        }
        .fullScreenCover(item: $gallery) { request in
            PhotoGallery(attachments: attachments, initialIndex: request.index)
        }
    }

    // MARK: 网格（2–3 张）

    private var grid: some View {
        let side = (singleMax - 3) / 2
        let columns = [GridItem(.fixed(side), spacing: 3), GridItem(.fixed(side), spacing: 3)]
        return LazyVGrid(columns: columns, spacing: 3) {
            ForEach(Array(attachments.enumerated()), id: \.element.id) { index, item in
                Button { gallery = .init(index: index) } label: {
                    PhotoThumbnail(attachment: item, pixelSide: side)
                        .frame(width: side, height: side)
                        .clipped()
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(l10n.t("照片")) \(index + 1)/\(attachments.count)")
            }
        }
        .frame(width: singleMax, alignment: trailing ? .trailing : .leading)
        .clipShape(.rect(cornerRadius: 18, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("message-photo-grid")
    }

    // MARK: 堆叠（4 张及以上）

    private var stack: some View {
        let cards = PhotoStackLayout.cards(count: attachments.count, trailing: trailing)
        return Button { gallery = .init(index: 0) } label: {
            ZStack {
                ForEach(cards, id: \.index) { card in
                    PhotoThumbnail(attachment: attachments[card.index], pixelSide: stackSide)
                        .frame(width: stackSide, height: stackSide)
                        .clipShape(.rect(cornerRadius: 16, style: .continuous))
                        .overlay {
                            RoundedRectangle(cornerRadius: 16, style: .continuous)
                                .strokeBorder(.white.opacity(0.9), lineWidth: card.index == 0 ? 0 : 2)
                        }
                        .shadow(color: .black.opacity(card.index == 0 ? 0.18 : 0.10),
                                radius: card.index == 0 ? 6 : 3, y: 2)
                        .rotationEffect(.degrees(reduceMotion ? card.rotation * 0.5 : card.rotation))
                        .offset(x: card.offsetX, y: card.offsetY)
                }
            }
            .overlay(alignment: .topTrailing) {
                Label("\(attachments.count)", systemImage: "square.stack")
                    .font(.caption.weight(.semibold))
                    .labelStyle(.titleAndIcon)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .foregroundStyle(.white)
                    .background(.black.opacity(0.45), in: Capsule())
                    .padding(8)
                    .accessibilityHidden(true)
            }
            .padding(.vertical, 10)
            .padding(.horizontal, 8)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressScaleButtonStyle())
        .accessibilityLabel(String(format: l10n.t("%d 张照片"), attachments.count))
        .accessibilityHint(l10n.t("轻点浏览全部照片"))
        .accessibilityIdentifier("message-photo-stack")
    }
}

/// 单张照片气泡：按原图比例展示，长边不超过 `maxSide`。
private struct SinglePhotoBubble: View {
    let attachment: ImageAttachment
    let maxSide: CGFloat
    let onOpen: () -> Void

    @Environment(\.displayScale) private var displayScale
    @Environment(AppLanguageStore.self) private var l10n
    @State private var image: UIImage?
    @State private var failed = false

    var body: some View {
        Button(action: onOpen) {
            Group {
                if let image {
                    let size = fittedSize(for: image.size)
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: size.width, height: size.height)
                } else {
                    ZStack {
                        Color.gray.opacity(0.14)
                        if failed {
                            Image(systemName: "photo").font(.title2).foregroundStyle(.secondary)
                        } else {
                            ProgressView()
                        }
                    }
                    .frame(width: maxSide * 0.8, height: maxSide * 0.8)
                }
            }
            .clipShape(.rect(cornerRadius: 18, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
            }
        }
        .buttonStyle(PressScaleButtonStyle())
        .accessibilityLabel(l10n.t(failed ? "图片加载失败" : "照片"))
        .accessibilityHint(l10n.t("轻点查看大图"))
        .accessibilityIdentifier("message-photo")
        .task(id: attachment.filename) {
            let pixel = Int((maxSide * displayScale).rounded(.up))
            image = await AvatarThumbnailCache.image(for: attachment, pixelSize: pixel)
            failed = image == nil
        }
    }

    private func fittedSize(for size: CGSize) -> CGSize {
        guard size.width > 0, size.height > 0 else { return CGSize(width: maxSide, height: maxSide) }
        // 极端长图限制比例，避免一张截图占满整屏。
        let ratio = min(max(size.width / size.height, 0.5), 2.2)
        return ratio >= 1
            ? CGSize(width: maxSide, height: maxSide / ratio)
            : CGSize(width: maxSide * ratio, height: maxSide)
    }
}

/// 正方形缩略图（网格与堆叠用），复用角色头像的 ImageIO 缩略图缓存。
private struct PhotoThumbnail: View {
    let attachment: ImageAttachment
    let pixelSide: CGFloat

    @Environment(\.displayScale) private var displayScale
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Color.gray.opacity(0.14)
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            }
        }
        .task(id: attachment.filename) {
            image = await AvatarThumbnailCache.image(
                for: attachment, pixelSize: Int((pixelSide * displayScale).rounded(.up)))
        }
    }
}

/// 全屏相册：分页浏览 + 张数指示 + 分享。
private struct PhotoGallery: View {
    let attachments: [ImageAttachment]
    @State var selection: Int
    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(attachments: [ImageAttachment], initialIndex: Int) {
        self.attachments = attachments
        _selection = State(initialValue: min(max(initialIndex, 0), max(attachments.count - 1, 0)))
    }

    var body: some View {
        NavigationStack {
            TabView(selection: $selection) {
                ForEach(Array(attachments.enumerated()), id: \.element.id) { index, item in
                    GalleryPage(attachment: item).tag(index)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .background(Color.black.ignoresSafeArea())
            .navigationTitle(attachments.count > 1 ? "\(selection + 1) / \(attachments.count)" : l10n.t("照片"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.visible, for: .navigationBar, .bottomBar)
            .toolbarColorScheme(.dark, for: .navigationBar, .bottomBar)
            .toolbar(attachments.count > 1 ? .visible : .hidden, for: .bottomBar)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("完成")) { dismiss() }
                }
                ToolbarItem(placement: .topBarLeading) {
                    let url = AttachmentStore.shared.fileURL(filename: attachments[selection].filename)
                    ShareLink(item: url) { Label(l10n.t("分享"), systemImage: "square.and.arrow.up") }
                }
                if attachments.count > 1 {
                    ToolbarItemGroup(placement: .bottomBar) {
                        pageButton(l10n.t("上一张"), symbol: "chevron.backward", offset: -1,
                                   id: "photo-gallery-previous")
                        Spacer()
                        pageButton(l10n.t("下一张"), symbol: "chevron.forward", offset: 1,
                                   id: "photo-gallery-next")
                    }
                }
            }
        }
        .accessibilityIdentifier("message-photo-gallery")
    }

    private func pageButton(_ title: String, symbol: String, offset: Int, id: String) -> some View {
        let destination = selection + offset
        let canNavigate = attachments.indices.contains(destination)
        return Button {
            guard canNavigate else { return }
            withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.22)) {
                selection = destination
            }
        } label: {
            Image(systemName: symbol)
                .font(.body.weight(.semibold))
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(Rectangle())
        }
        .accessibilityLabel(title)
        .accessibilityIdentifier(id)
        .disabled(!canNavigate)
    }
}

private struct GalleryPage: View {
    let attachment: ImageAttachment
    @State private var image: UIImage?
    @State private var loaded = false
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        ZStack {
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                    .accessibilityLabel(l10n.t("照片"))
            } else if loaded {
                Label(l10n.t("图片加载失败"), systemImage: "photo")
                    .foregroundStyle(.white)
            } else {
                ProgressView().tint(.white)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .task(id: attachment.filename) {
            image = await AvatarThumbnailCache.image(for: attachment, pixelSize: 2400)
            loaded = true
        }
    }
}

/// 轻按缩放反馈（「信息」App 照片 / 气泡的按压手感）；减少动态效果时不缩放。
struct PressScaleButtonStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.97 : 1)
            .animation(.spring(response: 0.25, dampingFraction: 0.7), value: configuration.isPressed)
    }
}
