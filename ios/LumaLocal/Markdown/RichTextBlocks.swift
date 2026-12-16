import SwiftUI
import UIKit

/// Renders a fenced code block with a monospaced font, horizontal scrolling and
/// a copy button. Long lines scroll horizontally instead of being truncated.
struct CodeBlockView: View {
    let language: String?
    let code: String

    init(language: String?, code: String) {
        self.language = language
        self.code = code
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Text(language ?? "代码")
                    .font(.caption.monospaced())
                    .foregroundStyle(.secondary)
                Spacer(minLength: 8)
                Button {
                    UIPasteboard.general.string = code
                } label: {
                    Label("复制代码", systemImage: "doc.on.doc")
                        .font(.caption)
                }
                .buttonStyle(.borderless)
                .accessibilityIdentifier("copy-code")
            }

            ScrollView(.horizontal, showsIndicators: true) {
                Text(code)
                    .font(.system(.footnote, design: .monospaced))
                    .textSelection(.enabled)
                    .fixedSize(horizontal: true, vertical: false)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .padding(12)
        .background(Color.secondary.opacity(0.12),
                    in: RoundedRectangle(cornerRadius: 12))
        .accessibilityIdentifier("code-block")
    }
}

/// Provider-supplied reasoning, presented in the same lightweight, expandable style
/// as mainstream AI chat apps. Never synthesizes reasoning that the model did not send.
struct ThinkingBlockView: View {
    let title: String
    let text: String

    @State private var expanded = false
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button {
                withAnimation(.easeInOut(duration: 0.18)) { expanded.toggle() }
            } label: {
                HStack(spacing: 7) {
                    Image(systemName: "brain.head.profile")
                        .font(.footnote)
                    Text(l10n.t(title))
                        .font(.footnote.weight(.medium))
                    Image(systemName: "chevron.down")
                        .font(.caption2.weight(.semibold))
                        .rotationEffect(.degrees(expanded ? 180 : 0))
                    Spacer(minLength: 0)
                }
                .foregroundStyle(.secondary)
                .frame(minHeight: 36, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(l10n.t(title))
            .accessibilityValue(expanded ? l10n.t("已展开") : l10n.t("已收起"))
            .accessibilityIdentifier("thinking-toggle")

            if expanded {
                Text(text)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .lineSpacing(3)
                    .textSelection(.enabled)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.leading, 12)
                    .overlay(alignment: .leading) {
                        RoundedRectangle(cornerRadius: 1)
                            .fill(Color.secondary.opacity(0.26))
                            .frame(width: 2)
                    }
                    .accessibilityIdentifier("thinking-content")
            }
        }
        .accessibilityElement(children: .contain)
    }
}
