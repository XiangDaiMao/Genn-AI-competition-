import ActivityKit
import SwiftUI
import WidgetKit

// MARK: - Shared Dynamic Island Visual Components

private struct LiveWaveformBars: View {
    let heights: [Double]
    let tint: Color
    var barWidth: CGFloat = 3
    var maxHeight: CGFloat = 14
    var spacing: CGFloat = 2.5

    var body: some View {
        HStack(alignment: .center, spacing: spacing) {
            ForEach(Array(heights.enumerated()), id: \.offset) { _, ratio in
                Capsule(style: .continuous)
                    .fill(tint.gradient)
                    .frame(width: barWidth, height: max(3, maxHeight * CGFloat(ratio)))
            }
        }
        .accessibilityHidden(true)
    }
}

private struct PersonaIslandAvatar: View {
    let initial: String
    let tint: Color
    var size: CGFloat = 28
    var symbolOverlay: String? = nil

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            Circle()
                .fill(
                    LinearGradient(
                        colors: [tint.opacity(0.95), tint.opacity(0.45)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
                .frame(width: size, height: size)
                .overlay(
                    Circle()
                        .strokeBorder(Color.white.opacity(0.28), lineWidth: 1)
                )
                .overlay(
                    Text(initial)
                        .font(.system(size: size * 0.44, weight: .bold, design: .rounded))
                        .foregroundStyle(.white)
                )

            if let symbolOverlay {
                Circle()
                    .fill(Color.black.opacity(0.85))
                    .frame(width: size * 0.44, height: size * 0.44)
                    .overlay(
                        Image(systemName: symbolOverlay)
                            .font(.system(size: size * 0.24, weight: .bold))
                            .foregroundStyle(tint)
                    )
                    .offset(x: 2, y: 2)
            }
        }
        .accessibilityHidden(true)
    }
}

private extension VoiceCallLivePhase {
    var accentColor: Color {
        switch self {
        case .connecting:
            return Color(red: 0.25, green: 0.78, blue: 0.98)
        case .listening:
            return Color(red: 0.20, green: 0.86, blue: 0.48)
        case .recognizing:
            return Color(red: 0.36, green: 0.82, blue: 0.96)
        case .responding:
            return Color(red: 0.68, green: 0.52, blue: 1.00)
        case .speaking:
            return Color(red: 0.18, green: 0.72, blue: 1.00)
        case .muted, .paused:
            return Color.orange
        case .ended, .failed:
            return Color.red
        }
    }
}

private extension ChatGenerationPhase {
    var accentColor: Color {
        switch self {
        case .preparing:
            return .cyan
        case .generating:
            return Color(red: 0.45, green: 0.56, blue: 1.0)
        case .writing:
            return Color(red: 0.24, green: 0.84, blue: 0.62)
        case .ready:
            return .green
        case .stopped:
            return .orange
        case .failed, .stale:
            return .red
        }
    }
}

// MARK: - Chat Generation Live Activity

struct GennLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: ChatGenerationAttributes.self) { context in
            let phase = context.isStale ? ChatGenerationPhase.stale : context.state.phase
            let accent = phase.accentColor
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    ZStack {
                        Circle()
                            .fill(accent.opacity(0.20))
                            .frame(width: 34, height: 34)
                        Image(systemName: phase.symbol)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(accent)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Genn AI")
                            .font(.subheadline.weight(.semibold))
                        Text(phase.title(chinese: context.attributes.chinese))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                    VStack(alignment: .trailing, spacing: 2) {
                        if context.state.generatedCharacters > 0 {
                            Text(context.attributes.chinese
                                 ? "\(context.state.generatedCharacters) 字"
                                 : "\(context.state.generatedCharacters) chars")
                                .font(.caption.monospacedDigit().weight(.semibold))
                                .foregroundStyle(accent)
                        }
                        Text(context.state.startedAt, style: .timer)
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.trailing)
                    }
                }
                if phase == .generating || phase == .writing || phase == .preparing {
                    ProgressView()
                        .tint(accent)
                }
            }
            .padding(14)
            .widgetURL(context.attributes.url)
        } dynamicIsland: { context in
            let phase = context.isStale ? ChatGenerationPhase.stale : context.state.phase
            let title = phase.title(chinese: context.attributes.chinese)
            let accent = phase.accentColor
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    HStack(spacing: 8) {
                        ZStack {
                            Circle()
                                .fill(accent.opacity(0.24))
                                .frame(width: 28, height: 28)
                            Image(systemName: "sparkles")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundStyle(accent)
                        }
                        VStack(alignment: .leading, spacing: 1) {
                            Text("Genn AI")
                                .font(.caption.weight(.bold))
                            Text(phase.shortTitle(chinese: context.attributes.chinese))
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundStyle(accent)
                        }
                    }
                }
                DynamicIslandExpandedRegion(.trailing) {
                    VStack(alignment: .trailing, spacing: 2) {
                        if context.state.generatedCharacters > 0 {
                            Text(context.attributes.chinese
                                 ? "\(context.state.generatedCharacters) 字"
                                 : "\(context.state.generatedCharacters) ch")
                                .font(.caption.monospacedDigit().weight(.bold))
                                .foregroundStyle(accent)
                        } else {
                            Image(systemName: phase.symbol)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(accent)
                        }
                        Text(context.state.startedAt, style: .timer)
                            .font(.system(size: 10, weight: .medium, design: .monospaced))
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.trailing)
                    }
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text(title)
                                .font(.subheadline.weight(.semibold))
                            Spacer()
                            if context.state.generatedCharacters > 0 {
                                Text(context.attributes.chinese
                                     ? "已流式输出 \(context.state.generatedCharacters) 字"
                                     : "Streamed \(context.state.generatedCharacters) characters")
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                        if phase == .generating || phase == .writing || phase == .preparing {
                            ProgressView()
                                .tint(accent)
                        }
                    }
                    .padding(.top, 2)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            } compactLeading: {
                HStack(spacing: 4) {
                    Image(systemName: "sparkles")
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(accent)
                    Text("AI")
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(.primary)
                }
                .accessibilityHidden(true)
            } compactTrailing: {
                if context.state.generatedCharacters > 0,
                   phase == .writing || phase == .generating {
                    Text(context.attributes.chinese
                         ? "\(context.state.generatedCharacters)字"
                         : "\(context.state.generatedCharacters)")
                        .font(.caption2.monospacedDigit().weight(.semibold))
                        .foregroundStyle(accent)
                        .accessibilityLabel(title)
                } else {
                    Image(systemName: phase.symbol)
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(accent)
                        .accessibilityLabel(title)
                }
            } minimal: {
                Image(systemName: "sparkles")
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(accent)
                    .accessibilityLabel(title)
            }
            .widgetURL(context.attributes.url)
        }
    }
}

// MARK: - Voice Call Live Activity & Dynamic Island

/// Companion transcript and call-HUD panel for AI Voice Calls.
struct VoiceCallLiveWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: VoiceCallLiveAttributes.self) { context in
            let phase = context.state.phase
            let accent = phase.accentColor
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    PersonaIslandAvatar(
                        initial: context.attributes.personaInitial,
                        tint: accent,
                        size: 38,
                        symbolOverlay: "phone.fill"
                    )
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 6) {
                            Text(context.attributes.personaName)
                                .font(.headline.weight(.bold))
                                .lineLimit(1)
                            HStack(spacing: 4) {
                                Circle()
                                    .fill(accent)
                                    .frame(width: 6, height: 6)
                                Text(phase.shortTitle(chinese: context.attributes.chinese))
                                    .font(.system(size: 11, weight: .semibold))
                                    .foregroundStyle(accent)
                            }
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2)
                            .background(accent.opacity(0.16), in: Capsule())
                        }
                        Text(phase.title(chinese: context.attributes.chinese))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                    VStack(alignment: .trailing, spacing: 4) {
                        LiveWaveformBars(heights: phase.waveformHeights, tint: accent, barWidth: 3, maxHeight: 14)
                        Text(context.state.startedAt, style: .timer)
                            .font(.caption.monospacedDigit().weight(.semibold))
                            .foregroundStyle(.primary)
                            .multilineTextAlignment(.trailing)
                    }
                }

                VStack(alignment: .leading, spacing: 7) {
                    if !context.state.lastUserUtterance.isEmpty {
                        HStack(alignment: .top, spacing: 7) {
                            Text(context.attributes.chinese ? "你" : "You")
                                .font(.system(size: 10, weight: .bold))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Color.secondary.opacity(0.18), in: Capsule())
                                .foregroundStyle(.secondary)
                            Text(context.state.lastUserUtterance)
                                .font(.footnote)
                                .lineLimit(2)
                        }
                    }
                    if !context.state.lastAssistantReply.isEmpty {
                        HStack(alignment: .top, spacing: 7) {
                            Text(context.attributes.personaInitial)
                                .font(.system(size: 10, weight: .bold))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(accent.opacity(0.22), in: Capsule())
                                .foregroundStyle(accent)
                            Text(context.state.lastAssistantReply)
                                .font(.footnote.weight(.medium))
                                .lineLimit(2)
                        }
                    } else if context.state.lastUserUtterance.isEmpty {
                        Text(context.attributes.chinese
                             ? "通话进行中"
                             : "Call in progress")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .padding(14)
            .widgetURL(context.attributes.url)
        } dynamicIsland: { context in
            let phase = context.state.phase
            let accent = phase.accentColor
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    HStack(spacing: 8) {
                        PersonaIslandAvatar(
                            initial: context.attributes.personaInitial,
                            tint: accent,
                            size: 32,
                            symbolOverlay: phase.symbol
                        )
                        VStack(alignment: .leading, spacing: 2) {
                            Text(context.attributes.personaName)
                                .font(.subheadline.weight(.bold))
                                .lineLimit(1)
                            HStack(spacing: 4) {
                                Circle()
                                    .fill(accent)
                                    .frame(width: 5, height: 5)
                                Text(phase.title(chinese: context.attributes.chinese))
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(accent)
                                    .lineLimit(1)
                            }
                        }
                    }
                }
                DynamicIslandExpandedRegion(.trailing) {
                    VStack(alignment: .trailing, spacing: 4) {
                        HStack(spacing: 5) {
                            LiveWaveformBars(
                                heights: phase.waveformHeights,
                                tint: accent,
                                barWidth: 2.6,
                                maxHeight: 13,
                                spacing: 2
                            )
                            Text(context.state.startedAt, style: .timer)
                                .font(.caption.monospacedDigit().weight(.bold))
                                .foregroundStyle(accent)
                                .multilineTextAlignment(.trailing)
                        }
                        Text(
                            context.state.turnCount > 0
                                ? (context.attributes.chinese ? "第 \(context.state.turnCount) 轮" : "Turn \(context.state.turnCount)")
                                : (context.attributes.chinese ? "通话中" : "In Call")
                        )
                        .font(.system(size: 9.5, weight: .medium))
                        .foregroundStyle(.secondary)
                    }
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 7) {
                        if context.state.lastUserUtterance.isEmpty && context.state.lastAssistantReply.isEmpty {
                            HStack(spacing: 8) {
                                Image(systemName: phase.symbol)
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(accent)
                                Text(context.attributes.chinese
                                     ? "正在通话，轻点返回通话界面"
                                     : "Call active — tap to return")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                            }
                        } else {
                            if !context.state.lastUserUtterance.isEmpty {
                                HStack(alignment: .firstTextBaseline, spacing: 6) {
                                    Text(context.attributes.chinese ? "你说" : "You")
                                        .font(.system(size: 10, weight: .bold))
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 1.5)
                                        .background(Color.white.opacity(0.14), in: Capsule())
                                        .foregroundStyle(.secondary)
                                    Text(context.state.lastUserUtterance)
                                        .font(.caption)
                                        .lineLimit(2)
                                }
                            }
                            if !context.state.lastAssistantReply.isEmpty {
                                HStack(alignment: .firstTextBaseline, spacing: 6) {
                                    Text(context.attributes.personaName)
                                        .font(.system(size: 10, weight: .bold))
                                        .lineLimit(1)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 1.5)
                                        .background(accent.opacity(0.24), in: Capsule())
                                        .foregroundStyle(accent)
                                    Text(context.state.lastAssistantReply)
                                        .font(.caption.weight(.medium))
                                        .lineLimit(2)
                                }
                            }
                        }

                        HStack(spacing: 6) {
                            Image(systemName: "waveform.badge.mic")
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundStyle(accent)
                            Text(context.attributes.chinese ? "轻点返回全屏通话" : "Tap to return to call")
                                .font(.system(size: 10, weight: .medium))
                                .foregroundStyle(.secondary)
                            Spacer(minLength: 0)
                            Text(phase.shortTitle(chinese: context.attributes.chinese))
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(accent)
                        }
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Color.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            } compactLeading: {
                HStack(spacing: 5) {
                    ZStack {
                        Circle()
                            .fill(accent.opacity(0.25))
                            .frame(width: 20, height: 20)
                        Image(systemName: "phone.fill")
                            .font(.system(size: 10, weight: .bold))
                            .foregroundStyle(accent)
                    }
                    Text(context.attributes.personaInitial)
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(.primary)
                }
                .accessibilityHidden(true)
            } compactTrailing: {
                HStack(spacing: 4) {
                    LiveWaveformBars(
                        heights: phase.waveformHeights,
                        tint: accent,
                        barWidth: 2,
                        maxHeight: 11,
                        spacing: 1.5
                    )
                    Text(context.state.startedAt, style: .timer)
                        .font(.caption2.monospacedDigit().weight(.semibold))
                        .foregroundStyle(accent)
                        .frame(maxWidth: 38, alignment: .trailing)
                }
                .accessibilityLabel(phase.title(chinese: context.attributes.chinese))
            } minimal: {
                ZStack {
                    Circle()
                        .fill(accent.opacity(0.24))
                        .frame(width: 22, height: 22)
                    Image(systemName: phase.symbol)
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(accent)
                }
                .accessibilityLabel(phase.title(chinese: context.attributes.chinese))
            }
            .widgetURL(context.attributes.url)
        }
    }
}

@main
struct GennActivityWidgets: WidgetBundle {
    var body: some Widget {
        GennLiveActivity()
        VoiceCallLiveWidget()
    }
}
