import SwiftUI

/// 单条聊天消息气泡。
///
/// 用户消息靠右、助手消息靠左；正文经 `MarkdownRenderer` 解析后按块分发渲染。
/// 段落与标题必须保持为 SwiftUI `Text`，以确保 XCUITest 可通过
/// `app.staticTexts[...]` 命中开场白等纯文本内容。
/// `conversation-message` / `assistant-message` 由 `ChatScreen` 按「首条/用户」
/// 与「助手且非首条」规则在外层埋点，此处不重复设置。
struct MessageBubble: View {
    struct AvatarInfo {
        let symbol: String?
        let photo: ImageAttachment?
        let name: String
    }

    let message: ChatMessage
    let isUser: Bool
    let isGenerating: Bool
    /// 只有最后一条 assistant 消息显示「重新生成」入口（对齐 Android 仅末条可重生成）。
    let canRegenerate: Bool
    let endsGroup: Bool
    let floating: Bool
    let showProviderThinking: Bool
    let avatarStyle: ChatAvatarStyle
    let assistantAvatar: AvatarInfo?
    let userAvatar: AvatarInfo?

    var onCopy: @MainActor () -> Void
    var onRegenerate: @MainActor () -> Void
    var onDelete: @MainActor () -> Void
    var onEdit: (@MainActor () -> Void)?
    var onReaction: (@MainActor (Tapback) -> Void)?
    var onTapAssistantAvatar: (@MainActor () -> Void)?

    @Environment(AppLanguageStore.self) private var l10n
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @ScaledMetric(relativeTo: .body) private var emojiSize: CGFloat = 43

    init(
        message: ChatMessage,
        isUser: Bool,
        isGenerating: Bool = false,
        canRegenerate: Bool = true,
        endsGroup: Bool = true,
        floating: Bool = false,
        showProviderThinking: Bool = true,
        avatarStyle: ChatAvatarStyle = .compact,
        assistantAvatar: AvatarInfo? = nil,
        userAvatar: AvatarInfo? = nil,
        onCopy: @escaping @MainActor () -> Void = {},
        onRegenerate: @escaping @MainActor () -> Void = {},
        onDelete: @escaping @MainActor () -> Void = {},
        onEdit: (@MainActor () -> Void)? = nil,
        onReaction: (@MainActor (Tapback) -> Void)? = nil,
        onTapAssistantAvatar: (@MainActor () -> Void)? = nil
    ) {
        self.message = message
        self.isUser = isUser
        self.isGenerating = isGenerating
        self.canRegenerate = canRegenerate
        self.endsGroup = endsGroup
        self.floating = floating
        self.showProviderThinking = showProviderThinking
        self.avatarStyle = avatarStyle
        self.assistantAvatar = assistantAvatar
        self.userAvatar = userAvatar
        self.onCopy = onCopy
        self.onRegenerate = onRegenerate
        self.onDelete = onDelete
        self.onEdit = onEdit
        self.onReaction = onReaction
        self.onTapAssistantAvatar = onTapAssistantAvatar
    }

    private var isWeChat: Bool { avatarStyle == .wechat }

    private var showsIncomingAvatar: Bool {
        !isUser && assistantAvatar != nil && (avatarStyle == .wechat || avatarStyle == .classic)
    }

    private var showsOutgoingAvatar: Bool {
        isUser && userAvatar != nil && avatarStyle == .wechat
    }

    private var outgoingTextColor: Color {
        isWeChat ? MessageBubbleStyle.wechatOutgoingTextColor : .white
    }

    var body: some View {
        let avatarSize: CGFloat = isWeChat ? 44 : 42
        let trailingSpacer: CGFloat = (showsIncomingAvatar || showsOutgoingAvatar) ? 44 : 58
        HStack(alignment: isWeChat ? .top : .bottom, spacing: isWeChat ? 6 : 8) {
            if isUser {
                Spacer(minLength: trailingSpacer)
            } else if showsIncomingAvatar, let info = assistantAvatar {
                incomingAvatarView(info, size: avatarSize)
            }
            VStack(alignment: isUser ? .trailing : .leading, spacing: 3) {
                messageContent
                    .overlay(alignment: isUser ? .topLeading : .topTrailing) {
                        if let reaction = message.tapback.flatMap(Tapback.init(rawValue:)) {
                            reactionBadge(reaction)
                        }
                    }
                    .padding(.top, message.tapback == nil ? 0 : 14)
                if isUser, let privacy = message.localPrivacy {
                    privacyChip(privacy)
                }
                if let footer {
                    Text(footer)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 4)
                        .accessibilityIdentifier("message-status")
                }
            }
            .frame(maxWidth: sizeClass == .regular ? 460 : (isWeChat ? 268 : 276),
                   alignment: isUser ? .trailing : .leading)
            if showsOutgoingAvatar, let info = userAvatar {
                PersonaAvatarView(
                    symbol: info.symbol,
                    photo: info.photo,
                    size: avatarSize,
                    name: info.name,
                    cornerRadius: 7
                )
                .shadow(color: .black.opacity(0.06), radius: 2, y: 1)
            }
            if !isUser {
                Spacer(minLength: trailingSpacer)
            }
        }
        .padding(.horizontal, 12)
        .padding(.bottom, isWeChat ? 12 : (endsGroup ? 10 : 2))
    }

    @ViewBuilder
    private func incomingAvatarView(_ info: AvatarInfo, size: CGFloat) -> some View {
        let shouldDraw = isWeChat || endsGroup
        if shouldDraw {
            Button {
                onTapAssistantAvatar?()
            } label: {
                PersonaAvatarView(
                    symbol: info.symbol,
                    photo: info.photo,
                    size: size,
                    name: info.name,
                    cornerRadius: isWeChat ? 7 : nil
                )
                .shadow(color: .black.opacity(isWeChat ? 0.06 : 0.08), radius: 2.5, y: 1)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(info.name)
            .accessibilityHint(l10n.t("角色资料"))
        } else {
            Color.clear.frame(width: size, height: 1)
        }
    }

    private var messageContent: some View {
        let photos = message.attachments ?? []
        let hasText = photos.isEmpty || message.text != "[图片]"
        let hasThinking = !isUser && showProviderThinking && message.thinkingProvider != nil
            && !(message.thinking?.isEmpty ?? true)
        return VStack(alignment: isUser ? .trailing : .leading, spacing: 7) {
            if hasThinking, let provider = message.thinkingProvider,
               let thinking = message.thinking {
                ThinkingBlockView(title: provider.title, text: thinking)
                    .padding(.leading, 9)
            }
            if let location = message.locationCard {
                LocationBubbleCard(payload: location, isUser: isUser)
                    .contextMenu { actionMenu }
            } else if hasText || hasThinking || isGenerating {
                bubbleContent
            }
            if !photos.isEmpty {
                MessagePhotosView(attachments: photos, trailing: isUser)
                    .contextMenu { actionMenu }
            }
        }
    }

    @ViewBuilder
    private var bubbleContent: some View {
        if message.sparkCard == nil,
           message.attachments?.isEmpty != false, message.thinking?.isEmpty != false,
           !isGenerating, !message.failed, EmojiOnly.count(message.text) != nil {
            Text(message.text.filter { !$0.isWhitespace })
                .font(.system(size: emojiSize))
                .lineLimit(1)
                .contextMenu { actionMenu }
        } else {
            textBubble
        }
    }

    private var textBubble: some View {
        let bubbleShape = activeShape
        return VStack(alignment: .leading, spacing: 6) {
            if let spark = message.sparkCard {
                SparkBubbleHeader(payload: spark, isUser: isUser)
            }
            markdownContent
                .textSelection(.enabled)
            if isGenerating {
                generatingIndicator
            }
        }
        .padding(.leading, isWeChat ? (isUser ? 13 : 19) : (isUser ? 14 : 18))
        .padding(.trailing, isWeChat ? (isUser ? 19 : 13) : (isUser ? 18 : 14))
        .padding(.vertical, isWeChat ? 10 : 8.5)
        .frame(minHeight: isWeChat ? 44 : 0, alignment: .leading)
        .background(bubbleBackground, in: bubbleShape)
        .overlay {
            if isWeChat {
                if !isUser {
                    bubbleShape.stroke(
                        Color.black.opacity(colorScheme == .dark ? 0.20 : 0.05),
                        lineWidth: 0.5
                    )
                }
            } else if !isUser && floating && !reduceTransparency {
                bubbleShape.stroke(
                    Color.white.opacity(colorScheme == .dark ? 0.12 : 0.72),
                    lineWidth: 0.6
                )
            }
        }
        .shadow(
            color: Color.black.opacity(
                isWeChat
                    ? (colorScheme == .dark ? 0.14 : 0.03)
                    : (floating && !isUser ? (colorScheme == .dark ? 0.18 : 0.04) : 0)
            ),
            radius: isWeChat ? 3 : 6,
            y: isWeChat ? 1 : 2
        )
        .contentShape(.contextMenuPreview, bubbleShape)
        .contextMenu { actionMenu }
    }

    /// 用户消息下方的隐私标记：说明敏感信息没有出云，并区分「自动改道」与「本来就走本地」。
    private func privacyChip(_ note: LocalPrivacyNote) -> some View {
        let kinds = note.kinds.map { l10n.t($0.title) }
            .joined(separator: l10n.resolved == .en ? ", " : "、")
        let status = l10n.t(note.rerouted ? "已转本地" : "仅在本机")
        let text = kinds.isEmpty ? status : l10n.format("%@ · %@", kinds, status)
        return HStack(spacing: 4) {
            Image(systemName: "lock.shield.fill")
            Text(text)
        }
        .font(.system(size: 11, weight: .semibold))
        .foregroundStyle(Color.accentColor)
        .padding(.horizontal, 7)
        .padding(.vertical, 3)
        .background(Color.accentColor.opacity(0.12), in: Capsule())
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("message-privacy-local")
        .accessibilityLabel(l10n.format("敏感信息：%@；本条%@", kinds.isEmpty ? l10n.t("内容") : kinds, status))
    }

    private func reactionBadge(_ reaction: Tapback) -> some View {
        let badgeFill: AnyShapeStyle = reaction == .love
            ? AnyShapeStyle(Color(red: 1.0, green: 0.18, blue: 0.33))
            : (isUser ? AnyShapeStyle(.regularMaterial) : AnyShapeStyle(MessageBubbleStyle.outgoingGradient))
        return ZStack(alignment: isUser ? .bottomTrailing : .bottomLeading) {
            Circle()
                .fill(badgeFill)
                .frame(width: 26, height: 26)
                .overlay {
                    Image(systemName: reaction.symbol)
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(
                            reaction == .love
                                ? Color.white
                                : (isUser ? Color.accentColor : Color.white)
                        )
                }
                .overlay {
                    Circle().strokeBorder(
                        Color(uiColor: .systemBackground),
                        lineWidth: 2
                    )
                }
            Circle()
                .fill(badgeFill)
                .frame(width: 7, height: 7)
                .overlay {
                    Circle().strokeBorder(Color(uiColor: .systemBackground), lineWidth: 1.2)
                }
                .offset(x: isUser ? -1 : 1, y: 1)
        }
        .shadow(color: .black.opacity(0.12), radius: 3, y: 1)
        .offset(x: isUser ? -10 : 10, y: -13)
        .accessibilityLabel(l10n.t(reaction.title))
        .accessibilityIdentifier("message-reaction")
        .allowsHitTesting(false)
    }

    private var activeShape: AnyShape {
        if isWeChat {
            return AnyShape(WeChatBubbleShape(tailAtTrailingEdge: isUser))
        }
        return AnyShape(MessageBubbleShape(tailAtTrailingEdge: isUser, showsTail: endsGroup))
    }

    @ViewBuilder
    private func paragraph(_ text: String) -> some View {
        if isUser {
            Text(MarkdownRenderer.attributed(text)).foregroundStyle(outgoingTextColor)
        } else {
            let segments = RoleReply.parse(text)
            if segments.contains(where: { $0.kind != .plain }) {
                ForEach(Array(segments.enumerated()), id: \.offset) { _, segment in
                    let content = segment.text.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !content.isEmpty {
                        Text(MarkdownRenderer.attributed(content))
                            .font(segment.kind == .action ? .callout : .body)
                            .foregroundStyle(segment.kind == .action ? Color.secondary : Color.primary)
                    }
                }
            } else {
                Text(MarkdownRenderer.attributed(text)).font(.body)
            }
        }
    }

    private var markdownContent: some View {
        let blocks = MarkdownRenderer.parse(message.text)
        return VStack(alignment: .leading, spacing: 8) {
            ForEach(blocks, id: \.id) { block in
                switch block.kind {
                case .paragraph(let text):
                    paragraph(text)
                case .heading(let level, let text):
                    Text(MarkdownRenderer.attributed(text))
                        .font(level <= 1 ? .title3 : .headline)
                        .fontWeight(.semibold)
                        .foregroundStyle(isUser ? outgoingTextColor : Color.primary)
                case .code(let language, let code):
                    CodeBlockView(language: language, code: code)
                case .thinking:
                    EmptyView()
                case .list(let items):
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(items, id: \.self) { item in
                            Text(MarkdownRenderer.attributed(item))
                                .font(.body)
                                .foregroundStyle(isUser ? outgoingTextColor : Color.primary)
                        }
                    }
                }
            }
        }
    }

    private var generatingIndicator: some View {
        HStack(spacing: 6) {
            ProgressView()
                .controlSize(.small)
            Text(l10n.t("正在生成…"))
                .font(.caption)
                .foregroundStyle(isUser ? outgoingTextColor.opacity(0.8) : Color.secondary)
        }
    }

    private var footer: String? {
        if message.failed { return l10n.t("发送失败") }
        if message.stopped { return l10n.t("已停止生成") }
        if isUser && message.editedAt != nil { return l10n.t("已编辑") }
        return nil
    }

    private var bubbleBackground: AnyShapeStyle {
        if isWeChat {
            if isUser { return AnyShapeStyle(MessageBubbleStyle.wechatOutgoingColor) }
            if message.failed { return AnyShapeStyle(Color.red.opacity(0.13)) }
            return MessageBubbleStyle.wechatIncomingFill(floating: floating && !reduceTransparency)
        }
        if isUser { return AnyShapeStyle(MessageBubbleStyle.outgoingGradient) }
        if message.failed { return AnyShapeStyle(Color.red.opacity(0.13)) }
        return MessageBubbleStyle.incomingFill(floating: floating && !reduceTransparency)
    }

    private var actionMenu: some View {
        Group {
            if let onReaction {
                Menu {
                    ForEach(Tapback.allCases) { reaction in
                        Button {
                            LumaHaptics.selection()
                            onReaction(reaction)
                        } label: {
                            Label(l10n.t(reaction.title),
                                  systemImage: message.tapback == reaction.rawValue ? "checkmark" : reaction.symbol)
                        }
                        .accessibilityIdentifier("tapback-\(reaction.rawValue)")
                    }
                } label: {
                    Label(l10n.t("回应"), systemImage: "face.smiling")
                }
                .accessibilityIdentifier("message-reactions")
            }

            Button {
                onCopy()
            } label: {
                Label(l10n.t("复制"), systemImage: "doc.on.doc")
            }
            .accessibilityIdentifier("copy-message")

            if isUser, let onEdit {
                Button { onEdit() } label: {
                    Label(l10n.t("编辑"), systemImage: "pencil")
                }
                .accessibilityIdentifier("edit-message")
            }

            if canRegenerate {
                Button {
                    onRegenerate()
                } label: {
                    Label(l10n.t("重新生成"), systemImage: "arrow.clockwise")
                }
                .accessibilityIdentifier("regenerate-message")
            }

            Button(role: .destructive) {
                onDelete()
            } label: {
                Label(l10n.t("删除"), systemImage: "trash")
            }
            .accessibilityIdentifier("delete-message")
        }
    }
}

struct MessageBubbleShape: Shape {
    let tailAtTrailingEdge: Bool
    let showsTail: Bool

    var layoutDirectionBehavior: LayoutDirectionBehavior { .mirrors }

    func path(in rect: CGRect) -> Path {
        // Reserve identical 4pt tail margin for all bubbles so consecutive grouped bubbles align flush on both edges.
        let tailInset: CGFloat = 4
        let bodyRect = CGRect(
            x: rect.minX,
            y: rect.minY,
            width: max(0, rect.width - tailInset),
            height: rect.height
        )
        let radius = min(18, bodyRect.width / 2, bodyRect.height / 2)
        let path: Path
        if !showsTail || radius < 8 {
            path = RoundedRectangle(cornerRadius: radius, style: .continuous).path(in: bodyRect)
        } else {
            let left = bodyRect.minX
            let right = bodyRect.maxX
            let top = bodyRect.minY
            let bottom = bodyRect.maxY
            let tipX = rect.maxX
            path = Path { p in
                p.move(to: CGPoint(x: left + radius, y: top))
                p.addLine(to: CGPoint(x: right - radius, y: top))
                p.addQuadCurve(to: CGPoint(x: right, y: top + radius),
                               control: CGPoint(x: right, y: top))
                p.addLine(to: CGPoint(x: right, y: bottom - 11))
                // Authentic iMessage bottom-corner tail curving out to tipX at bottom
                p.addQuadCurve(to: CGPoint(x: tipX, y: bottom),
                               control: CGPoint(x: right, y: bottom - 2))
                p.addQuadCurve(to: CGPoint(x: right - 10, y: bottom),
                               control: CGPoint(x: right - 2, y: bottom + 1))
                p.addLine(to: CGPoint(x: left + radius, y: bottom))
                p.addQuadCurve(to: CGPoint(x: left, y: bottom - radius),
                               control: CGPoint(x: left, y: bottom))
                p.addLine(to: CGPoint(x: left, y: top + radius))
                p.addQuadCurve(to: CGPoint(x: left + radius, y: top),
                               control: CGPoint(x: left, y: top))
                p.closeSubpath()
            }
        }
        return tailAtTrailingEdge ? path : path.applying(
            CGAffineTransform(a: -1, b: 0, c: 0, d: 1, tx: rect.minX + rect.maxX, ty: 0)
        )
    }
}

/// 微信经典尖角聊天气泡：小圆角矩形 + 顶部对准 44pt 方头像中心的侧边小三角。
struct WeChatBubbleShape: Shape {
    let tailAtTrailingEdge: Bool

    var layoutDirectionBehavior: LayoutDirectionBehavior { .mirrors }

    func path(in rect: CGRect) -> Path {
        let tailWidth: CGFloat = 6
        let bodyRect = CGRect(
            x: rect.minX,
            y: rect.minY,
            width: max(0, rect.width - tailWidth),
            height: rect.height
        )
        let radius = min(6, bodyRect.width / 2, bodyRect.height / 2)
        let left = bodyRect.minX
        let right = bodyRect.maxX
        let top = bodyRect.minY
        let bottom = bodyRect.maxY
        let tipX = rect.maxX
        let arrowCenterY = min(max(top + 22, top + radius + 6), max(top + radius + 6, bottom - radius - 6))
        let arrowHalf: CGFloat = 5.5

        let path = Path { p in
            p.move(to: CGPoint(x: left + radius, y: top))
            p.addLine(to: CGPoint(x: right - radius, y: top))
            p.addQuadCurve(to: CGPoint(x: right, y: top + radius),
                           control: CGPoint(x: right, y: top))
            if bodyRect.height >= radius * 2 + 12 {
                p.addLine(to: CGPoint(x: right, y: arrowCenterY - arrowHalf))
                p.addLine(to: CGPoint(x: tipX, y: arrowCenterY))
                p.addLine(to: CGPoint(x: right, y: arrowCenterY + arrowHalf))
            }
            p.addLine(to: CGPoint(x: right, y: bottom - radius))
            p.addQuadCurve(to: CGPoint(x: right - radius, y: bottom),
                           control: CGPoint(x: right, y: bottom))
            p.addLine(to: CGPoint(x: left + radius, y: bottom))
            p.addQuadCurve(to: CGPoint(x: left, y: bottom - radius),
                           control: CGPoint(x: left, y: bottom))
            p.addLine(to: CGPoint(x: left, y: top + radius))
            p.addQuadCurve(to: CGPoint(x: left + radius, y: top),
                           control: CGPoint(x: left, y: top))
            p.closeSubpath()
        }
        return tailAtTrailingEdge ? path : path.applying(
            CGAffineTransform(a: -1, b: 0, c: 0, d: 1, tx: rect.minX + rect.maxX, ty: 0)
        )
    }
}

struct LocationBubbleCard: View {
    let payload: LocationCardPayload
    var isUser: Bool = true
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack(alignment: .topTrailing) {
                Canvas { context, size in
                    let gridStep: CGFloat = 18
                    var gridPath = Path()
                    var x: CGFloat = 0
                    while x <= size.width {
                        gridPath.move(to: CGPoint(x: x, y: 0))
                        gridPath.addLine(to: CGPoint(x: x, y: size.height))
                        x += gridStep
                    }
                    var y: CGFloat = 0
                    while y <= size.height {
                        gridPath.move(to: CGPoint(x: 0, y: y))
                        gridPath.addLine(to: CGPoint(x: size.width, y: y))
                        y += gridStep
                    }
                    context.stroke(gridPath, with: .color(.white.opacity(0.08)), lineWidth: 0.7)

                    var roadPath = Path()
                    roadPath.move(to: CGPoint(x: 0, y: size.height * 0.65))
                    roadPath.addCurve(
                        to: CGPoint(x: size.width, y: size.height * 0.32),
                        control1: CGPoint(x: size.width * 0.35, y: size.height * 0.18),
                        control2: CGPoint(x: size.width * 0.68, y: size.height * 0.85)
                    )
                    context.stroke(roadPath, with: .color(.cyan.opacity(0.32)), lineWidth: 2.2)
                }
                .frame(height: 82)
                .background(
                    LinearGradient(
                        colors: [Color(red: 0.10, green: 0.13, blue: 0.20),
                                 Color(red: 0.06, green: 0.08, blue: 0.13)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
                .overlay {
                    Image(systemName: "mappin.circle.fill")
                        .font(.system(size: 28))
                        .foregroundStyle(Color.cyan, Color.white)
                        .shadow(color: .cyan.opacity(0.55), radius: 8)
                }

                if let world = payload.worldTitle, !world.isEmpty {
                    Text(world)
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(.black.opacity(0.55), in: Capsule())
                        .padding(8)
                }
            }

            VStack(alignment: .leading, spacing: 4) {
                Text(payload.name)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                if let note = payload.note, !note.isEmpty {
                    Text(note)
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.82))
                        .fixedSize(horizontal: false, vertical: true)
                }
                Text(l10n.t("自定义位置 · 不提供真实经纬度"))
                    .font(.caption2)
                    .foregroundStyle(.white.opacity(0.55))
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(red: 0.11, green: 0.13, blue: 0.18))
        }
        .frame(width: 244)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(.white.opacity(0.14), lineWidth: 0.8)
        }
        .accessibilityIdentifier(isUser ? "location-card-outgoing" : "location-card-incoming")
    }
}

private struct SparkBubbleHeader: View {
    let payload: SparkCardPayload
    let isUser: Bool
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 5) {
                Text(payload.emoji)
                Text(payload.title)
                    .font(.caption.weight(.semibold))
                Spacer(minLength: 4)
                Text(l10n.format("连续 %d 天", payload.streakDays))
                    .font(.caption2.weight(.semibold))
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(isUser ? Color.white.opacity(0.20) : Color.orange.opacity(0.18), in: Capsule())
            }
            .foregroundStyle(isUser ? Color.white : Color.orange)

            if payload.isReplyCard != true, let thought = payload.thoughtPrompt, !thought.isEmpty {
                Text(l10n.format("念头：%@", thought))
                    .font(.caption2)
                    .foregroundStyle(isUser ? Color.white.opacity(0.85) : Color.secondary)
            }
        }
        .padding(.bottom, 2)
        .accessibilityIdentifier(payload.isReplyCard == true ? "spark-reply-header" : "spark-user-header")
    }
}
