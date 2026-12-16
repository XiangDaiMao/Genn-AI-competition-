import SwiftUI
import Foundation
import PhotosUI
import ImageIO
import UIKit

/// 朋友圈发布框：文字 + 可选图片。
///
/// 发布统一走 `MomentsStore.publish(text:authorPersonaID:identityID:image:)`，
/// 由 store 落盘；`MomentsScreen` 通过 `@Observable` 立即刷新列表。
/// 图片用 PhotosUI 原生选择，经 `AttachmentStore` 落盘后只传 `ImageAttachment` 模型，
/// 不引用 E2b 的 `AttachmentPicker`，避免跨模块绑定类型耦合。
struct MomentComposer: View {
    let moments: MomentsStore
    let store: ChatStore
    let onPublished: @MainActor () -> Void
    let onCancel: @MainActor () -> Void
    @Environment(AppLanguageStore.self) private var l10n

    @State var draft: String
    @State var selectedItems: [PhotosPickerItem] = []
    @State private var imagePreviews: [UIImage] = []
    @State private var isPublishing = false
    @State private var locationName = ""
    @State private var isEditingLocation = false
    @State private var mentionedIDs = Set<Persona.ID>()
    @State private var allowedIDs = Set<Persona.ID>()
    @State private var visibility: MomentVisibility = .everyone
    @State private var showingMentions = false
    @State private var showingAllowed = false
    @State private var showingAudience = false

    private var canPost: Bool {
        !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !selectedItems.isEmpty
    }

    private var visibilityLabel: String {
        switch visibility {
        case .everyone: "公开"
        case .onlyMe: "仅自己可见"
        case .selected: "部分角色（\(allowedIDs.count)）"
        }
    }

    init(moments: MomentsStore, store: ChatStore, onPublished: @escaping @MainActor () -> Void,
         onCancel: @escaping @MainActor () -> Void) {
        self.moments = moments
        self.store = store
        self.onPublished = onPublished
        self.onCancel = onCancel
        _draft = State(initialValue: "")
    }

    var body: some View {
        // Capture the actor-isolated selection count before PhotosPicker's label builder.
        let photoSelectionLabel = selectedItems.isEmpty
            ? "添加图片" : "\(selectedItems.count)/3 张图片"
        return VStack(alignment: .leading, spacing: 0) {
            ZStack(alignment: .topLeading) {
                if draft.isEmpty {
                    Text("这一刻的想法…")
                        .foregroundStyle(.tertiary)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 8)
                        .allowsHitTesting(false)
                }
                TextEditor(text: $draft)
                    .font(.body)
                    .scrollContentBackground(.hidden)
                    .frame(minHeight: 210, maxHeight: 270)
                    .accessibilityIdentifier("moment-text")
            }
            .padding(.horizontal, 18)
            .padding(.top, 16)
            ScrollView(.horizontal) {
                HStack(spacing: 10) {
                    ForEach(imagePreviews.indices, id: \.self) { index in
                        Image(uiImage: imagePreviews[index])
                            .resizable()
                            .scaledToFill()
                            .frame(width: 112, height: 112)
                            .clipped()
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                            .accessibilityLabel("已选择的图片 \(index + 1)")
                    }
                    PhotosPicker(selection: $selectedItems, maxSelectionCount: 3,
                             selectionBehavior: .ordered, matching: .images) {
                    VStack(spacing: 8) {
                        Image(systemName: "plus").font(.title2)
                        Text(photoSelectionLabel)
                            .font(.caption)
                    }
                    .foregroundStyle(.secondary)
                    .frame(width: 112, height: 112)
                    .background(Color(uiColor: .secondarySystemBackground),
                                in: RoundedRectangle(cornerRadius: 12))
                }
                .accessibilityIdentifier("moment-photos")
                    if !selectedItems.isEmpty {
                        Button("清除照片", systemImage: "xmark.circle") {
                            selectedItems.removeAll()
                            imagePreviews = []
                        }
                        .font(.subheadline)
                    }
                }
                .padding(.vertical, 2)
            }
            .scrollIndicators(.hidden)
            .padding(.horizontal, 20)
            .padding(.bottom, 20)
            Divider()
            settingRow("所在位置", icon: "mappin.and.ellipse",
                       value: locationName.isEmpty ? nil : locationName) {
                isEditingLocation = true
            }
            Divider()
            settingRow("提醒谁看", icon: "at",
                       value: mentionedIDs.isEmpty ? nil : "\(mentionedIDs.count) 个角色") {
                showingMentions = true
            }
            Divider()
            settingRow("谁可以看", icon: "person.crop.circle",
                       value: visibilityLabel) { showingAudience = true }
            Divider()
            Spacer(minLength: 0)
        }
        .background(Color(uiColor: .systemBackground))
        .disabled(isPublishing)
        .interactiveDismissDisabled(isPublishing)
        .task(id: selectedItems) {
            // ImageIO downsizes images before UIImage creation. Keep only
            // 224-pixel previews, not full-resolution photos, in view state.
            var previews: [UIImage] = []
            for item in selectedItems {
                guard !Task.isCancelled else { return }
                guard let bytes = try? await item.loadTransferable(type: Data.self),
                      let source = CGImageSourceCreateWithData(bytes as CFData, nil) else { continue }
                let options = [
                    kCGImageSourceCreateThumbnailFromImageAlways: true,
                    kCGImageSourceCreateThumbnailWithTransform: true,
                    kCGImageSourceThumbnailMaxPixelSize: 224
                ] as CFDictionary
                if let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, options) {
                    previews.append(UIImage(cgImage: cgImage))
                }
            }
            if !Task.isCancelled { imagePreviews = previews }
        }
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button(l10n.t("取消"), action: onCancel).disabled(isPublishing)
            }
            ToolbarItem(placement: .confirmationAction) {
                if isPublishing {
                    ProgressView()
                } else {
                    Button("发表") { publish() }
                        .buttonStyle(.borderedProminent)
                        .disabled(!canPost || (visibility == .selected && allowedIDs.isEmpty))
                        .accessibilityIdentifier("moments-publish")
                }
            }
        }
        .alert("所在位置", isPresented: $isEditingLocation) {
            TextField("输入位置名称（可留空）", text: $locationName)
            Button("确定") {}
            Button("取消", role: .cancel) {}
        } message: {
            Text("位置只作为本机动态信息保存，不读取 GPS。")
        }
        .confirmationDialog("谁可以看", isPresented: $showingAudience, titleVisibility: .visible) {
            Button("公开") { visibility = .everyone }
            Button("仅自己可见") { visibility = .onlyMe }
            Button("部分角色可见") {
                visibility = .selected
                showingAllowed = true
            }
        }
        .sheet(isPresented: $showingMentions) {
            selectionSheet("提醒谁看", selection: $mentionedIDs) {
                showingMentions = false
            }
        }
        .sheet(isPresented: $showingAllowed) {
            selectionSheet("选择可以查看的角色", selection: $allowedIDs) {
                showingAllowed = false
            }
        }
        .alert(l10n.t("朋友圈"), isPresented: Binding(
            get: { moments.error != nil }, set: { if !$0 { moments.error = nil } }
        )) {
            Button(l10n.t("好"), role: .cancel) { moments.error = nil }
        } message: {
            Text(l10n.t(moments.error ?? ""))
        }
    }

    private func settingRow(_ title: String, icon: String, value: String?,
                            action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: icon).font(.title3).frame(width: 26)
                Text(title)
                Spacer()
                if let value {
                    Text(value).foregroundStyle(.secondary).lineLimit(1)
                }
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
            .foregroundStyle(.primary)
            .frame(minHeight: 55)
            .padding(.horizontal, 20)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func selectionSheet(_ title: String, selection: Binding<Set<Persona.ID>>,
                                done: @escaping () -> Void) -> some View {
        NavigationStack {
            List {
                ForEach(store.visiblePersonas) { persona in
                    Button {
                        var selected = selection.wrappedValue
                        if selected.contains(persona.id) { selected.remove(persona.id) }
                        else { selected.insert(persona.id) }
                        selection.wrappedValue = selected
                    } label: {
                        HStack {
                            Text(persona.name)
                            Spacer()
                            if selection.wrappedValue.contains(persona.id) {
                                Image(systemName: "checkmark.circle.fill").foregroundStyle(.tint)
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .foregroundStyle(.primary)
                }
            }
            .navigationTitle(title)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成", action: done)
                }
            }
        }
    }

    /// 无图片时同步发布（列表立即出现新动态）；有图片时先落盘附件再发布。
    /// `Task` 继承当前视图的 MainActor 隔离，`await` 之后仍在主线程更新 `@State`
    /// 并调用 `@MainActor` 的 `MomentsStore.publish`。
    private func publish() {
        let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        let identityID = store.activeIdentityID
        let items = selectedItems
        let location = String(locationName.trimmingCharacters(in: .whitespacesAndNewlines).prefix(120))
        let mentions = Array(mentionedIDs)
        let viewers = Array(allowedIDs)
        let audience = visibility
        guard !items.isEmpty else {
            if moments.publish(text: text, authorPersonaID: nil, identityID: identityID,
                               image: nil, location: location, mentionedRoles: mentions,
                               visibility: audience, visibleRoles: viewers) {
                _ = moments.applyAutoRoleLikesOnLatestMoment(identityID: identityID, using: store)
                draft = ""
                onPublished()
            }
            return
        }
        isPublishing = true
        Task {
            defer { isPublishing = false }
            var attachments: [ImageAttachment] = []
            for item in items {
                guard store.activeIdentityID == identityID,
                      let data = try? await item.loadTransferable(type: Data.self),
                      let attachment = try? await AttachmentStore.shared.save(
                        imageData: data, suggestedName: "moment.jpg"
                      ) else { break }
                attachments.append(attachment)
            }
            if store.activeIdentityID == identityID && attachments.count != items.count {
                moments.error = "无法读取所选图片，请重新选择。"
            }
            if store.activeIdentityID == identityID, attachments.count == items.count,
               moments.publish(text: text, authorPersonaID: nil, identityID: identityID,
                               images: attachments, location: location, mentionedRoles: mentions,
                               visibility: audience, visibleRoles: viewers) {
                _ = moments.applyAutoRoleLikesOnLatestMoment(identityID: identityID, using: store)
                draft = ""
                selectedItems.removeAll()
                onPublished()
            } else {
                for attachment in attachments { await AttachmentStore.shared.remove(attachment) }
            }
        }
    }
}
