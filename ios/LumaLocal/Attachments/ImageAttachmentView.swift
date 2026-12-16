import Foundation
import SwiftUI
import UIKit

/// 图片附件缩略图。
///
/// 附件数据由 `AttachmentStore` 写入磁盘，本视图只按文件名异步读取，
/// 加载失败时展示占位符，避免把 `UIImage` 直接塞进数据模型。
struct ImageAttachmentView: View {
    let attachment: ImageAttachment
    let size: CGFloat
    let opensPreview: Bool

    @State private var thumbnail: UIImage?
    @State private var loadedFilename: String?
    @State private var isLoadingFailed: Bool = false
    @State private var showingPreview = false

    init(attachment: ImageAttachment, size: CGFloat = 72, opensPreview: Bool = true) {
        self.attachment = attachment
        self.size = size
        self.opensPreview = opensPreview
    }

    var body: some View {
        Group {
            if let thumbnail, loadedFilename == attachment.filename, opensPreview {
                Button {
                    showingPreview = true
                } label: {
                    image(thumbnail)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("预览图片")
            } else if let thumbnail, loadedFilename == attachment.filename {
                image(thumbnail)
            } else if isLoadingFailed {
                placeholder
            } else {
                ZStack {
                    Color.gray.opacity(0.12)
                    ProgressView()
                        .controlSize(.small)
                }
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .stroke(Color.gray.opacity(0.25), lineWidth: 0.5)
        }
        .id(attachment.filename)
        .task(id: attachment.filename) {
            await loadThumbnail()
        }
        .sheet(isPresented: $showingPreview) {
            if let thumbnail, loadedFilename == attachment.filename {
                NavigationStack {
                    Image(uiImage: thumbnail)
                        .resizable()
                        .scaledToFit()
                        .padding()
                        .navigationTitle("图片预览")
                        .navigationBarTitleDisplayMode(.inline)
                        .toolbar {
                            Button("完成") { showingPreview = false }
                        }
                }
            }
        }
    }

    private func image(_ thumbnail: UIImage) -> some View {
        Image(uiImage: thumbnail)
            .resizable()
            .scaledToFill()
            .frame(width: size, height: size)
            .clipped()
    }

    private var placeholder: some View {
        ZStack {
            Color.gray.opacity(0.12)
            Image(systemName: "photo")
                .font(.title3)
                .foregroundStyle(.secondary)
        }
        .accessibilityLabel("图片加载失败")
    }

    /// 在后台读取磁盘数据，回到主线程构造 `UIImage` 并更新状态。
    @MainActor
    private func loadThumbnail() async {
        let requestedFilename = attachment.filename
        loadedFilename = nil
        thumbnail = nil
        isLoadingFailed = false
        let url = AttachmentStore.shared.fileURL(filename: requestedFilename)
        let data: Data? = await Task.detached(priority: .userInitiated) {
            try? Data(contentsOf: url)
        }.value
        guard !Task.isCancelled, requestedFilename == attachment.filename else { return }
        guard let data, let image = UIImage(data: data) else {
            isLoadingFailed = true
            return
        }
        thumbnail = image
        loadedFilename = requestedFilename
    }
}
