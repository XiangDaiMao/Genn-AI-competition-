import Foundation
import SwiftUI
import PhotosUI
import UniformTypeIdentifiers

struct AttachmentPicker<Actions: View>: View {
    @Binding var attachments: [ImageAttachment]
    @Binding var isImporting: Bool
    @ViewBuilder let actions: () -> Actions

    @Environment(AppLanguageStore.self) private var l10n
    @State private var selectedPhotoItems: [PhotosPickerItem] = []
    @State private var isShowingPhotoPicker = false
    @State private var isShowingFileImporter = false
    @State private var errorMessage: String?
    @State private var isShowingError = false

    var body: some View {
        Menu {
            Button(l10n.t("从相册选择"), systemImage: "photo.on.rectangle") { isShowingPhotoPicker = true }
            Button(l10n.t("从文件导入"), systemImage: "folder") { isShowingFileImporter = true }
            Divider()
            actions()
        } label: {
            Group {
                if isImporting {
                    ProgressView().controlSize(.small)
                } else {
                    Image(systemName: "plus")
                        .font(.system(size: 18, weight: .medium))
                        .foregroundStyle(Color(uiColor: .secondaryLabel))
                }
            }
                .frame(width: 36, height: 36)
                .modifier(ChatControlSurface(interactive: true))
                .frame(width: 40, height: 40)
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(isImporting)
        .accessibilityLabel(l10n.t("添加附件"))
        .photosPicker(
            isPresented: $isShowingPhotoPicker, selection: $selectedPhotoItems,
            selectionBehavior: .ordered, matching: .images
        )
        .onChange(of: selectedPhotoItems) { _, items in
            guard !items.isEmpty else { return }
            Task { @MainActor in
                isImporting = true
                defer {
                    selectedPhotoItems = []
                    isImporting = false
                }
                for item in items {
                    do {
                        guard let data = try await item.loadTransferable(type: Data.self) else {
                            errorMessage = l10n.t("无法读取所选照片。")
                            isShowingError = true
                            continue
                        }
                        await save(data: data, suggestedName: "photo-\(UUID().uuidString).jpg")
                    } catch {
                        present(error: error)
                    }
                }
            }
        }
        .fileImporter(
            isPresented: $isShowingFileImporter,
            allowedContentTypes: [.image],
            allowsMultipleSelection: true
        ) { result in
            Task { @MainActor in
                switch result {
                case .success(let urls):
                    isImporting = true
                    defer { isImporting = false }
                    for url in urls { await importFile(at: url) }
                case .failure(let error):
                    present(error: error)
                }
            }
        }
        .alert("无法添加附件", isPresented: $isShowingError) {
            Button("好", role: .cancel) { }
        } message: {
            Text(errorMessage ?? "请重试")
        }
    }

    @MainActor
    private func importFile(at url: URL) async {
        let didStartAccessing = url.startAccessingSecurityScopedResource()
        defer {
            if didStartAccessing {
                url.stopAccessingSecurityScopedResource()
            }
        }
        let data: Data? = await Task.detached(priority: .userInitiated) {
            try? Data(contentsOf: url)
        }.value
        guard let data else {
            errorMessage = "无法读取所选文件"
            isShowingError = true
            return
        }
        await save(data: data, suggestedName: url.lastPathComponent)
    }

    @MainActor
    private func save(data: Data, suggestedName: String) async {
        do {
            let saved = try await AttachmentStore.shared.save(
                imageData: data,
                suggestedName: suggestedName
            )
            attachments.append(saved)
        } catch {
            present(error: error)
        }
    }

    @MainActor
    private func present(error: Error) {
        errorMessage = error.localizedDescription
        isShowingError = true
    }
}
