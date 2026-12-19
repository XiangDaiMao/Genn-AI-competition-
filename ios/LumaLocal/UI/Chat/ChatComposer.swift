import SwiftUI
import UIKit

struct ChatComposer: View {
    @Binding var draft: String
    @Binding var attachments: [ImageAttachment]
    @Environment(AppLanguageStore.self) private var l10n
    @FocusState private var draftFocused: Bool
    @State private var importingAttachments = false

    let isGenerating: Bool
    let sendLabel: String
    let quickReplies: [String]
    let quickRepliesLoading: Bool
    let quickRepliesEnabled: Bool
    var canManualReplyAssist: Bool = false
    var canRefreshQuickReplies: Bool = false
    var sparkEnabled: Bool = false
    let footer: String?
    let onSend: @MainActor () -> Void
    let onStop: @MainActor () -> Void
    let onQuickReply: @MainActor (String) -> Void
    var onRefreshQuickReplies: (@MainActor () -> Void)? = nil
    var onDismissQuickReplies: (@MainActor () -> Void)? = nil
    var onRequestReplyAssist: (@MainActor () -> Void)? = nil
    var onOpenLocation: (@MainActor () -> Void)? = nil
    var onOpenThoughtLink: (@MainActor () -> Void)? = nil
    var onOpenSpark: (@MainActor () -> Void)? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if canShowQuickReplies && quickRepliesLoading {
                Text(l10n.t("正在准备快捷回复…"))
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .accessibilityIdentifier("quick-replies-loading")
            }
            if canShowQuickReplies && !quickReplies.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 7) {
                        ForEach(Array(quickReplies.enumerated()), id: \.offset) { index, reply in
                            Button {
                                onQuickReply(reply)
                            } label: {
                                Text(reply)
                                    .font(.system(size: 13.5, weight: .medium))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                    .modifier(ChatControlSurface(interactive: true))
                            }
                            .buttonStyle(.plain)
                            .disabled(!quickRepliesEnabled)
                            .accessibilityIdentifier("quick-reply-\(index)")
                        }
                        if let onRefreshQuickReplies, canRefreshQuickReplies {
                            Button {
                                onRefreshQuickReplies()
                            } label: {
                                HStack(spacing: 4) {
                                    Image(systemName: "arrow.clockwise")
                                    Text(l10n.t("换一组"))
                                }
                                .font(.system(size: 12.5, weight: .medium))
                                .foregroundStyle(Color.accentColor)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 7)
                                .modifier(ChatControlSurface(interactive: true))
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("quick-replies-refresh")
                        }
                        if let onDismissQuickReplies {
                            Button {
                                onDismissQuickReplies()
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.system(size: 11, weight: .bold))
                                    .foregroundStyle(.secondary)
                                    .frame(width: 28, height: 28)
                                    .modifier(ChatControlSurface(interactive: true))
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(l10n.t("收起建议"))
                            .accessibilityIdentifier("quick-replies-dismiss")
                        }
                    }
                }
            } else if canShowQuickReplies && !quickRepliesLoading && canManualReplyAssist, let onRequestReplyAssist {
                Button {
                    onRequestReplyAssist()
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "sparkles")
                        Text(l10n.t("帮助我回复"))
                    }
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 11)
                    .padding(.vertical, 6)
                    .modifier(ChatControlSurface(interactive: true))
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("reply-assist-trigger")
            }

            if !attachments.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(attachments) { attachment in
                            ImageAttachmentView(attachment: attachment)
                                .accessibilityIdentifier("attachment-\(attachment.id.uuidString)")
                        }
                    }
                }
                .frame(maxHeight: 72)

                Button(l10n.t("清除附件")) {
                    attachments.removeAll()
                }
                .font(.caption)
                .disabled(importingAttachments)
                .accessibilityIdentifier("clear-attachments")
            }

            HStack(alignment: .bottom, spacing: 8) {
                AttachmentPicker(attachments: $attachments, isImporting: $importingAttachments) {
                    Button(l10n.t("粘贴图片"), systemImage: "doc.on.clipboard") { pasteImage() }
                        .accessibilityIdentifier("paste-attachment")
                    if Edition.locationCardEnabled, let onOpenLocation {
                        Button(l10n.t("位置"), systemImage: "mappin.and.ellipse") { onOpenLocation() }
                            .accessibilityIdentifier("composer-location")
                    }
                    if Edition.thoughtLinkEnabled, let onOpenThoughtLink {
                        Button(l10n.t("思维连接"), systemImage: "brain.head.profile") { onOpenThoughtLink() }
                            .accessibilityIdentifier("composer-thought-link")
                    }
                    if Edition.sparkEnabled, sparkEnabled, let onOpenSpark {
                        Button(l10n.t("续火花"), systemImage: "flame") { onOpenSpark() }
                            .accessibilityIdentifier("composer-spark")
                    }
                }
                .accessibilityIdentifier("composer-plus")

                HStack(alignment: .bottom, spacing: 4) {
                    TextField(
                        l10n.t("输入消息"),
                        text: $draft,
                        prompt: Text(l10n.t("输入消息")).foregroundColor(Color(uiColor: .placeholderText)),
                        axis: .vertical
                    )
                        .accessibilityIdentifier("message-draft")
                        .focused($draftFocused)
                        .font(.body)
                        .lineLimit(1...6)
                        .padding(.leading, 14)
                        .padding(.trailing, 4)
                        .padding(.vertical, 8)
                        .frame(minHeight: 38)

                    if isGenerating || !trimmedDraft.isEmpty || !attachments.isEmpty {
                        Button {
                            if isGenerating {
                                LumaHaptics.impact(.rigid)
                                onStop()
                                draftFocused = false
                            } else {
                                LumaHaptics.impact(.medium)
                                onSend()
                            }
                        } label: {
                            Image(systemName: isGenerating ? "stop.fill" : "arrow.up")
                                .font(.system(size: 14, weight: .bold))
                                .foregroundStyle(isGenerating ? Color(uiColor: .systemBackground) : .white)
                                .frame(width: 29, height: 29)
                                .background(
                                    isGenerating
                                        ? AnyShapeStyle(Color(uiColor: .label))
                                        : AnyShapeStyle(MessageBubbleStyle.outgoingGradient),
                                    in: Circle()
                                )
                                .padding(.trailing, 5)
                                .padding(.bottom, 4.5)
                                .contentShape(Rectangle())
                        }
                        .accessibilityLabel(isGenerating ? l10n.t("停止生成") : sendLabel)
                        .accessibilityIdentifier(isGenerating ? "composer-stop" : "composer-send")
                        .buttonStyle(.plain)
                        .disabled(importingAttachments && !isGenerating)
                    }
                }
                .modifier(ChatControlSurface())
            }

            // 模式页脚（对齐 Android：仅 stopping / 云端时显示，本地正常态不占位）。
            if let footer {
                Text(footer)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .accessibilityIdentifier("composer-footer")
            }
        }
    }

    /// Draft text without surrounding whitespace, used for the send-button state.
    private var trimmedDraft: String {
        draft.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var canShowQuickReplies: Bool {
        !isGenerating && trimmedDraft.isEmpty && attachments.isEmpty
    }

    /// 从系统剪贴板读取图片（用户显式点击 → 系统粘贴授权由 iOS 处理）。
    @MainActor
    private func pasteImage() {
        guard let image = UIPasteboard.general.image,
              let data = image.pngData() ?? image.jpegData(compressionQuality: 0.9) else { return }
        Task { @MainActor in
            await appendPastedImage(data, filename: "pasted-image.png")
        }
    }

    @MainActor
    private func appendPastedImage(_ data: Data, filename: String) async {
        do {
            let attachment = try await AttachmentStore.shared.save(
                imageData: data,
                suggestedName: filename
            )
            attachments.append(attachment)
        } catch {
            // Silently ignore storage failures; the composer stays usable.
        }
    }
}

struct ChatControlSurface: ViewModifier {
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    var interactive = false

    func body(content: Content) -> some View {
        if reduceTransparency {
            content
                .background(Color(uiColor: .systemBackground), in: Capsule())
                .overlay { outline }
        } else if #available(iOS 26.0, *) {
            content.glassEffect(.regular.interactive(interactive), in: .capsule)
        } else {
            content
                .background(.regularMaterial, in: Capsule())
                .overlay { outline }
        }
    }

    private var outline: some View {
        Capsule().strokeBorder(Color(uiColor: .separator), lineWidth: 0.5)
            .allowsHitTesting(false)
    }
}
