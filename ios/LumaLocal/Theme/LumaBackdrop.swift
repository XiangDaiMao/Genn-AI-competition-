import SwiftUI

/// Shared background based on the Android LumaBackdrop palette.
struct LumaBackdrop: View {
    struct Palette {
        let baseTop: UInt32
        let baseBottom: UInt32
        let glows: [UInt32]
        let glowOpacity: [Double]

        static func luma(dark: Bool) -> Palette {
            dark
                ? Palette(baseTop: 0x05060A, baseBottom: 0x0B0D13,
                          glows: [0x6A47FF, 0x12A0C8, 0x2C63FF], glowOpacity: [0.24, 0.28, 0.36])
                : Palette(baseTop: 0xF7F8FC, baseBottom: 0xEAEDF6,
                          glows: [0xA9A0FF, 0x6FD5F2, 0x5B8CFF], glowOpacity: [0.20, 0.24, 0.30])
        }
    }

    var palette: Palette?

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let palette = palette ?? .luma(dark: colorScheme == .dark)
        Canvas { context, size in
            let bounds = Path(CGRect(origin: .zero, size: size))
            context.fill(bounds, with: .linearGradient(
                Gradient(colors: [color(palette.baseTop), color(palette.baseBottom)]),
                startPoint: .zero, endPoint: CGPoint(x: 0, y: size.height)
            ))

            func glow(_ tint: Color, opacity: Double, x: CGFloat, y: CGFloat, radius: CGFloat) {
                let gradient = Gradient(stops: [
                    .init(color: tint.opacity(opacity), location: 0),
                    .init(color: tint.opacity(opacity * 0.55), location: 0.62),
                    .init(color: tint.opacity(0), location: 1)
                ])
                // 与 Android 一致以宽度为半径基准；横屏 / iPad 取短边，光晕不会被放大成一片。
                let base = min(size.width, size.height)
                context.fill(bounds, with: .radialGradient(
                    gradient, center: CGPoint(x: x * size.width, y: y * size.height),
                    startRadius: 0, endRadius: radius * base
                ))
            }

            let anchors: [(CGFloat, CGFloat, CGFloat)] = [(0.28, 0.96, 0.90), (1, 0.58, 0.86), (0.16, 0.16, 0.92)]
            for (index, anchor) in anchors.enumerated() where index < palette.glows.count {
                glow(color(palette.glows[index]), opacity: palette.glowOpacity[index],
                     x: anchor.0, y: anchor.1, radius: anchor.2)
            }
        }
        .ignoresSafeArea(.container)
        .accessibilityHidden(true)
    }

    private func color(_ rgb: UInt32) -> Color {
        Color(red: Double((rgb >> 16) & 0xff) / 255,
              green: Double((rgb >> 8) & 0xff) / 255,
              blue: Double(rgb & 0xff) / 255)
    }
}

#if os(iOS)
struct LumaListSurface: View {
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        Color(uiColor: .secondarySystemGroupedBackground)
            .opacity(colorScheme == .dark ? 0.73 : 0.8)
    }
}

extension View {
    func lumaListBackdrop() -> some View {
        scrollContentBackground(.hidden)
            .background { LumaBackdrop() }
    }
}
#endif
