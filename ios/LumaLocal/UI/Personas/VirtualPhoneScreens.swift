import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

// MARK: - 角色手机桌面配色（纯视觉取色，不在界面暴露任何设计体系术语）

private enum VirtualPhoneWallpaperStyle: Int, CaseIterable, Identifiable {
    case horizonBlue = 0   // 晴空深海（还原原生桌面质感）
    case mistySage = 1     // 浅苔薄雾
    case warmSand = 2      // 暖砂暮色
    case twilightSlate = 3 // 暮云淡紫

    var id: Int { rawValue }

    var swatchColor: Color {
        switch self {
        case .horizonBlue: Color(red: 0.67, green: 0.77, blue: 0.96)
        case .mistySage: Color(red: 0.70, green: 0.85, blue: 0.76)
        case .warmSand: Color(red: 0.93, green: 0.78, blue: 0.68)
        case .twilightSlate: Color(red: 0.78, green: 0.74, blue: 0.93)
        }
    }

    var upperWash: Color {
        switch self {
        case .horizonBlue: Color(red: 0.86, green: 0.89, blue: 0.96)
        case .mistySage: Color(red: 0.85, green: 0.92, blue: 0.88)
        case .warmSand: Color(red: 0.95, green: 0.89, blue: 0.84)
        case .twilightSlate: Color(red: 0.89, green: 0.87, blue: 0.95)
        }
    }

    var midWave: Color {
        switch self {
        case .horizonBlue: Color(red: 0.58, green: 0.69, blue: 0.91)
        case .mistySage: Color(red: 0.56, green: 0.73, blue: 0.65)
        case .warmSand: Color(red: 0.82, green: 0.64, blue: 0.55)
        case .twilightSlate: Color(red: 0.66, green: 0.61, blue: 0.84)
        }
    }

    var deepBase: Color {
        switch self {
        case .horizonBlue: Color(red: 0.05, green: 0.06, blue: 0.11)
        case .mistySage: Color(red: 0.06, green: 0.10, blue: 0.09)
        case .warmSand: Color(red: 0.11, green: 0.08, blue: 0.08)
        case .twilightSlate: Color(red: 0.08, green: 0.07, blue: 0.13)
        }
    }

    var activeTileFill: Color {
        switch self {
        case .horizonBlue: Color(red: 0.83, green: 0.89, blue: 0.99)
        case .mistySage: Color(red: 0.80, green: 0.92, blue: 0.84)
        case .warmSand: Color(red: 0.98, green: 0.86, blue: 0.79)
        case .twilightSlate: Color(red: 0.89, green: 0.85, blue: 0.99)
        }
    }

    var activeTileInk: Color {
        switch self {
        case .horizonBlue: Color(red: 0.03, green: 0.12, blue: 0.29)
        case .mistySage: Color(red: 0.05, green: 0.22, blue: 0.14)
        case .warmSand: Color(red: 0.28, green: 0.11, blue: 0.06)
        case .twilightSlate: Color(red: 0.16, green: 0.10, blue: 0.32)
        }
    }

    var widgetSurface: Color {
        switch self {
        case .horizonBlue: Color(red: 0.91, green: 0.94, blue: 0.99)
        case .mistySage: Color(red: 0.89, green: 0.95, blue: 0.91)
        case .warmSand: Color(red: 0.97, green: 0.92, blue: 0.88)
        case .twilightSlate: Color(red: 0.93, green: 0.91, blue: 0.98)
        }
    }
}

/// 嵌入式虚拟手机内关闭当前应用（回到虚拟手机桌面，不退出整台虚拟手机）的环境回调。
private struct VirtualPhoneCloseAppKey: EnvironmentKey {
    static let defaultValue: (@MainActor @Sendable () -> Void)? = nil
}

private extension EnvironmentValues {
    var virtualPhoneCloseApp: (@MainActor @Sendable () -> Void)? {
        get { self[VirtualPhoneCloseAppKey.self] }
        set { self[VirtualPhoneCloseAppKey.self] = newValue }
    }
}

#if canImport(UIKit)
/// 在虚拟手机机身内隔离出一个独立的 UIKit 容器，让内部 NavigationStack / Toolbar / 列表
/// 严格运行在虚拟手机屏幕边框内，既不与外部真机 NavigationStack 冲突，也不附加真机刘海安全区留白。
private struct VirtualPhoneIsolatedContainer<Content: View>: UIViewControllerRepresentable {
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    func makeUIViewController(context: Context) -> UIHostingController<Content> {
        let controller = UIHostingController(rootView: content)
        controller.view.backgroundColor = .clear
        controller.view.clipsToBounds = true
        controller.safeAreaRegions = .keyboard
        return controller
    }

    func updateUIViewController(_ uiViewController: UIHostingController<Content>, context: Context) {
        uiViewController.rootView = content
    }
}
#endif

/// 虚拟手机系统造型：原生安卓 或 iOS（iPhone）
private enum VirtualPhoneOSStyle: String, CaseIterable, Identifiable {
    case android
    case ios

    var id: String { rawValue }

    var label: String {
        switch self {
        case .android: "安卓"
        case .ios: "iPhone"
        }
    }
}

/// 拟真桌面图标按压回弹手势样式
private struct VirtualPhoneIconPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.88 : 1.0)
            .opacity(configuration.isPressed ? 0.86 : 1.0)
            .animation(.spring(response: 0.24, dampingFraction: 0.65), value: configuration.isPressed)
    }
}

struct VirtualPhoneDesktopScreen: View {
    let store: ChatStore
    let persona: Persona
    let identity: Identity
    var onOpenGroupChats: (() -> Void)? = nil

    @Environment(AppLanguageStore.self) private var l10n
    @Environment(\.locale) private var locale
    @Environment(\.dismiss) private var dismiss
    @State private var selectedApp: VirtualApp?
    @State private var showingQuickSettings = false
    @State private var showingAppDrawer = false
    @State private var dndEnabled = false
    @State private var wifiEnabled = true
    @State private var bluetoothEnabled = true
    @State private var airplaneEnabled = false
    @State private var rotationLocked = false
    @State private var virtualBrightness: Double = 0.88
    @State private var virtualVolume: Double = 0.68
    @State private var islandPopped = false
    @State private var drawerQuery = ""
    @State private var appSwipeUpOffset: CGFloat = 0
    @AppStorage("lumaVirtualPhoneWallpaperStyle") private var styleRaw: Int = -1
    @AppStorage("lumaVirtualPhoneOSStyle") private var osStyleRaw: String = VirtualPhoneOSStyle.android.rawValue

    private var osStyle: VirtualPhoneOSStyle {
        VirtualPhoneOSStyle(rawValue: osStyleRaw) ?? .android
    }

    private func setOSStyle(_ next: VirtualPhoneOSStyle) {
        withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
            osStyleRaw = next.rawValue
            showingQuickSettings = false
            showingAppDrawer = false
        }
    }

    enum VirtualApp: String, Identifiable {
        case sms, listings, memos, diary, health, agents, groups, ai, wishlist
        var id: String { rawValue }

        var title: String {
            switch self {
            case .sms: "短信"
            case .listings: "二手"
            case .memos: "备忘录"
            case .diary: "日记"
            case .health: "心率"
            case .agents: "小工具"
            case .groups: "群聊"
            case .ai: "搜索"
            case .wishlist: "心愿单"
            }
        }
    }

    private struct AppShortcut: Identifiable {
        let id: String
        let title: String
        let symbol: String
        let iconTint: Color
        let circleBg: Color
        let iosBgTop: Color
        let iosBgBottom: Color
        let iosIconInk: Color
        let badgeCount: Int
        let identifier: String
        let action: () -> Void
    }

    private var currentPersona: Persona {
        store.visiblePersonas.first { $0.id == persona.id } ?? persona
    }

    private var box: VirtualPhoneBox {
        store.virtualPhoneBox(for: currentPersona.id, identityID: identity.id)
    }

    private var wallpaper: VirtualPhoneWallpaperStyle {
        if let chosen = VirtualPhoneWallpaperStyle(rawValue: styleRaw) {
            return chosen
        }
        let idx = abs(currentPersona.name.hashValue) % VirtualPhoneWallpaperStyle.allCases.count
        return VirtualPhoneWallpaperStyle(rawValue: idx) ?? .horizonBlue
    }

    private func buildShortcuts(world: StoryWorld?, worldSmsCount: Int) -> (desktop: [AppShortcut], dock: [AppShortcut]) {
        let latestHeartCount = (box.heartSamples ?? []).isEmpty ? 0 : 0
        let unfulfilledWishes = (box.wishes ?? []).filter { !$0.isFulfilled }.count

        let dock: [AppShortcut] = [
            AppShortcut(
                id: "sms",
                title: l10n.t("短信"),
                symbol: "message.fill",
                iconTint: Color(red: 0.14, green: 0.45, blue: 0.92),
                circleBg: .white,
                iosBgTop: Color(red: 0.36, green: 0.90, blue: 0.46),
                iosBgBottom: Color(red: 0.14, green: 0.74, blue: 0.30),
                iosIconInk: .white,
                badgeCount: worldSmsCount,
                identifier: "vphone-app-sms"
            ) { launch(.sms) },
            AppShortcut(
                id: "diary",
                title: l10n.t("日记"),
                symbol: "book.closed.fill",
                iconTint: Color(red: 0.36, green: 0.34, blue: 0.84),
                circleBg: .white,
                iosBgTop: Color(red: 0.46, green: 0.45, blue: 0.96),
                iosBgBottom: Color(red: 0.31, green: 0.28, blue: 0.82),
                iosIconInk: .white,
                badgeCount: (box.diary ?? []).count,
                identifier: "vphone-app-diary"
            ) { launch(.diary) },
            AppShortcut(
                id: "memos",
                title: l10n.t("备忘录"),
                symbol: "note.text",
                iconTint: Color(red: 0.86, green: 0.58, blue: 0.08),
                circleBg: .white,
                iosBgTop: Color(red: 1.00, green: 0.82, blue: 0.22),
                iosBgBottom: Color(red: 0.96, green: 0.68, blue: 0.09),
                iosIconInk: .white,
                badgeCount: box.memos.count,
                identifier: "vphone-app-memos"
            ) { launch(.memos) },
            AppShortcut(
                id: "ai",
                title: l10n.t("搜索"),
                symbol: "sparkles",
                iconTint: Color(red: 0.11, green: 0.56, blue: 0.58),
                circleBg: .white,
                iosBgTop: Color(red: 0.22, green: 0.68, blue: 1.00),
                iosBgBottom: Color(red: 0.04, green: 0.48, blue: 0.96),
                iosIconInk: .white,
                badgeCount: 0,
                identifier: "vphone-app-ai"
            ) { launch(.ai) },
        ]

        let desktop: [AppShortcut] = [
            AppShortcut(
                id: "listings",
                title: l10n.t("二手"),
                symbol: "bag.fill",
                iconTint: Color(red: 0.90, green: 0.44, blue: 0.15),
                circleBg: .white,
                iosBgTop: Color(red: 1.00, green: 0.58, blue: 0.28),
                iosBgBottom: Color(red: 0.94, green: 0.36, blue: 0.14),
                iosIconInk: .white,
                badgeCount: box.listings.count,
                identifier: "vphone-app-listings"
            ) { launch(.listings) },
            AppShortcut(
                id: "health",
                title: l10n.t("心率"),
                symbol: "heart.fill",
                iconTint: Color(red: 0.88, green: 0.24, blue: 0.36),
                circleBg: .white,
                iosBgTop: .white,
                iosBgBottom: Color(red: 0.96, green: 0.96, blue: 0.98),
                iosIconInk: Color(red: 0.98, green: 0.18, blue: 0.34),
                badgeCount: latestHeartCount,
                identifier: "vphone-app-health"
            ) { launch(.health) },
            AppShortcut(
                id: "wishlist",
                title: l10n.t("心愿单"),
                symbol: "star.fill",
                iconTint: Color(red: 0.18, green: 0.64, blue: 0.42),
                circleBg: .white,
                iosBgTop: Color(red: 0.78, green: 0.44, blue: 0.96),
                iosBgBottom: Color(red: 0.58, green: 0.26, blue: 0.86),
                iosIconInk: .white,
                badgeCount: unfulfilledWishes,
                identifier: "vphone-app-wishlist"
            ) { launch(.wishlist) },
            AppShortcut(
                id: "agents",
                title: l10n.t("小工具"),
                symbol: "square.grid.2x2.fill",
                iconTint: Color(red: 0.48, green: 0.34, blue: 0.82),
                circleBg: .white,
                iosBgTop: Color(red: 0.32, green: 0.78, blue: 0.96),
                iosBgBottom: Color(red: 0.16, green: 0.56, blue: 0.86),
                iosIconInk: .white,
                badgeCount: (box.agentRecords ?? []).count,
                identifier: "vphone-app-agents"
            ) { launch(.agents) },
            AppShortcut(
                id: "groups",
                title: l10n.t("群聊"),
                symbol: "person.2.fill",
                iconTint: Color(red: 0.16, green: 0.50, blue: 0.88),
                circleBg: .white,
                iosBgTop: Color(red: 0.24, green: 0.62, blue: 1.00),
                iosBgBottom: Color(red: 0.10, green: 0.42, blue: 0.92),
                iosIconInk: .white,
                badgeCount: 0,
                identifier: "vphone-app-group-info"
            ) {
                if let onOpenGroupChats { onOpenGroupChats() }
                else { launch(.groups) }
            },
        ]

        return (desktop, dock)
    }

    private func launch(_ app: VirtualApp) {
        withAnimation(.spring(response: 0.34, dampingFraction: 0.85)) {
            showingAppDrawer = false
            showingQuickSettings = false
            appSwipeUpOffset = 0
            selectedApp = app
        }
    }

    private func closeRunningApp() {
        withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
            appSwipeUpOffset = 0
            selectedApp = nil
        }
    }

    var body: some View {
        let world = store.world(for: currentPersona)
        let worldSmsCount: Int = {
            guard let world else { return 0 }
            return box.smsThreads.filter { $0.worldID == world.id }.count
        }()
        let shortcuts = buildShortcuts(world: world, worldSmsCount: worldSmsCount)
        let allApps = shortcuts.dock + shortcuts.desktop
        let style = wallpaper
        let isIOS = osStyle == .ios

        GeometryReader { geo in
            let frameHeight = max(620, geo.size.height - 16)
            let cornerRadius: CGFloat = isIOS ? 48 : 42
            ZStack {
                Color(red: 0.05, green: 0.05, blue: 0.07).ignoresSafeArea()

                // 真实手机机身与完整屏幕（应用、控制中心、搜索抽屉全部在机身屏幕内部运行）
                ZStack {
                    // 1. 壁纸层（安卓柔云壁纸 vs iOS 景深丝绸渐变壁纸）
                    if isIOS {
                        iOSDepthWallpaper(style: style)
                    } else {
                        phoneWallpaper(style: style)
                    }

                    // 2. 主屏幕桌面层
                    Group {
                        if isIOS {
                            iOSHomeDesktop(
                                style: style,
                                world: world,
                                worldSmsCount: worldSmsCount,
                                shortcuts: shortcuts
                            )
                        } else {
                            androidHomeDesktop(
                                style: style,
                                world: world,
                                worldSmsCount: worldSmsCount,
                                shortcuts: shortcuts
                            )
                        }
                    }
                    .scaleEffect((showingQuickSettings || showingAppDrawer || selectedApp != nil) ? 0.93 : 1.0)
                    .opacity(selectedApp != nil ? 0.35 : 1.0)
                    .animation(.spring(response: 0.34, dampingFraction: 0.86), value: showingQuickSettings)
                    .animation(.spring(response: 0.34, dampingFraction: 0.86), value: showingAppDrawer)
                    .animation(.spring(response: 0.34, dampingFraction: 0.86), value: selectedApp)

                    // 3. 机身内运行的应用窗口（不再弹外部全屏页！内置顶栏状态条 + 底部手势上滑回桌面）
                    if let app = selectedApp {
                        embeddedAppContainer(app: app, isIOS: isIOS)
                            .transition(
                                .asymmetric(
                                    insertion: .scale(scale: 0.84).combined(with: .opacity),
                                    removal: .scale(scale: 0.86).combined(with: .opacity)
                                )
                            )
                            .zIndex(15)
                    }

                    // 4. 下拉控制中心 / 快捷通知栏
                    if showingQuickSettings {
                        if isIOS {
                            iOSControlCenterOverlay(style: style, world: world, worldSmsCount: worldSmsCount)
                                .transition(.move(edge: .top).combined(with: .opacity))
                                .zIndex(25)
                        } else {
                            quickSettingsShade(style: style, worldSmsCount: worldSmsCount)
                                .transition(.move(edge: .top).combined(with: .opacity))
                                .zIndex(25)
                        }
                    }

                    // 5. 上滑应用抽屉 / iOS Spotlight 资源库
                    if showingAppDrawer {
                        if isIOS {
                            iOSSpotlightOverlay(allApps: allApps)
                                .transition(.move(edge: .bottom).combined(with: .opacity))
                                .zIndex(30)
                        } else {
                            appDrawerOverlay(allApps: allApps)
                                .transition(.move(edge: .bottom).combined(with: .opacity))
                                .zIndex(30)
                        }
                    }

                    // 6. 虚拟屏幕亮度暗层（iOS 控制中心拖动亮度条实时生效）
                    Color.black
                        .opacity(max(0, (1.0 - virtualBrightness) * 0.55))
                        .allowsHitTesting(false)
                        .zIndex(40)
                }
                .frame(maxWidth: 430)
                .frame(height: frameHeight)
                .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                        .strokeBorder(
                            isIOS ? Color.white.opacity(0.28) : Color.white.opacity(0.18),
                            lineWidth: isIOS ? 2.4 : 2.0
                        )
                )
                .shadow(color: .black.opacity(0.48), radius: 24, y: 10)
                .gesture(
                    DragGesture(minimumDistance: 24)
                        .onEnded { value in
                            guard selectedApp == nil else { return }
                            let dy = value.translation.height
                            if dy > 56 && !showingAppDrawer {
                                withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                                    showingQuickSettings = true
                                }
                            } else if dy < -56 && showingQuickSettings {
                                withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) {
                                    showingQuickSettings = false
                                }
                            } else if dy < -56 && !showingQuickSettings {
                                withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                                    showingAppDrawer = true
                                }
                            } else if dy > 56 && showingAppDrawer {
                                withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) {
                                    showingAppDrawer = false
                                }
                            }
                        }
                )
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
            }
        }
        .navigationTitle(l10n.format("%@ 的手机", currentPersona.name))
        .navigationBarTitleDisplayMode(.inline)
        .toolbarColorScheme(.dark, for: .navigationBar)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("关闭") { dismiss() }
                    .accessibilityIdentifier("vphone-close")
            }
            ToolbarItem(placement: .primaryAction) {
                HStack(spacing: 8) {
                    // 一键切换手机造型：安卓 / iPhone
                    Button {
                        setOSStyle(osStyle == .android ? .ios : .android)
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: osStyle == .ios ? "iphone" : "smartphone")
                                .font(.system(size: 12, weight: .semibold))
                            Text(osStyle.label)
                                .font(.system(size: 12, weight: .semibold))
                        }
                        .padding(.horizontal, 9)
                        .padding(.vertical, 5)
                        .background(Color.white.opacity(0.14), in: Capsule())
                    }
                    .accessibilityLabel("切换手机造型")
                    .accessibilityIdentifier("vphone-os-switch")

                    Button {
                        withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                            showingQuickSettings.toggle()
                        }
                    } label: {
                        Image(systemName: "slider.horizontal.3")
                    }
                    .accessibilityLabel("快捷面板")
                }
            }
        }
        .accessibilityIdentifier("vphone-desktop")
    }

    // MARK: - 机身内嵌应用容器（不再弹外部页面，支持顶部状态栏常驻 + 底部横条上滑/轻点回桌面）

    private func embeddedAppContainer(app: VirtualApp, isIOS: Bool) -> some View {
        let dragProgress = min(1.0, max(0.0, -appSwipeUpOffset / 160.0))
        return VStack(spacing: 0) {
            // 常驻虚拟手机顶部状态栏（保持在手机屏幕内部的沉浸感）
            Group {
                if isIOS {
                    iOSDynamicIslandStatusBar(darkText: true)
                } else {
                    androidInAppStatusBar
                }
            }
            .contentShape(Rectangle())
            .onTapGesture {
                withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                    showingQuickSettings = true
                }
            }

            // 应用本体：通过独立 UIKit 容器在机身内运行完整 NavigationStack，不溢出外部界面
            VirtualPhoneIsolatedContainer {
                NavigationStack {
                    Group {
                        switch app {
                        case .sms:
                            VirtualPhoneSmsView(store: store, persona: currentPersona, identity: identity)
                        case .listings:
                            VirtualPhoneListingsView(store: store, persona: currentPersona, identity: identity)
                        case .memos:
                            VirtualPhoneMemosView(store: store, persona: currentPersona, identity: identity)
                        case .diary:
                            VirtualDiaryScreen(store: store, persona: currentPersona, identity: identity)
                        case .health:
                            VirtualHeartScreen(store: store, persona: currentPersona, identity: identity)
                        case .agents:
                            VirtualAgentsScreen(store: store, persona: currentPersona, identity: identity)
                        case .groups:
                            VirtualPhoneGroupsScreen(store: store, persona: currentPersona)
                        case .ai:
                            VirtualPhoneAIScreen(store: store, persona: currentPersona, identity: identity)
                        case .wishlist:
                            VirtualPhoneWishlistScreen(store: store, persona: currentPersona, identity: identity)
                        }
                    }
                    .navigationBarTitleDisplayMode(.inline)
                    .environment(\.virtualPhoneCloseApp, { closeRunningApp() })
                }
                .environment(l10n)
                .environment(\.locale, locale)
            }
            .id(app)
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            // 底部系统手势条（上滑或轻点丝滑缩放退回虚拟桌面）
            VStack(spacing: 0) {
                Capsule()
                    .fill(Color.primary.opacity(0.32))
                    .frame(width: 118, height: 4.5)
                    .padding(.vertical, 9)
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
            }
            .background(Color(uiColor: .systemBackground))
            .onTapGesture { closeRunningApp() }
            .gesture(
                DragGesture(minimumDistance: 8)
                    .onChanged { value in
                        if value.translation.height < 0 {
                            appSwipeUpOffset = value.translation.height * 0.65
                        }
                    }
                    .onEnded { value in
                        if value.translation.height < -44 {
                            closeRunningApp()
                        } else {
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
                                appSwipeUpOffset = 0
                            }
                        }
                    }
            )
            .accessibilityLabel("返回虚拟手机桌面")
            .accessibilityIdentifier("vphone-home-indicator")
        }
        .background(Color(uiColor: .systemBackground))
        .clipShape(RoundedRectangle(cornerRadius: isIOS ? 46 : 40, style: .continuous))
        .scaleEffect(1.0 - dragProgress * 0.14)
        .offset(y: appSwipeUpOffset * 0.45)
    }

    private var formattedClock: String {
        Date.now.formatted(.dateTime.hour().minute())
    }

    private var androidInAppStatusBar: some View {
        HStack {
            Text(formattedClock)
                .font(.system(size: 12.5, weight: .semibold).monospacedDigit())
                .foregroundStyle(.primary)
            Spacer()
            Circle()
                .fill(Color.black)
                .frame(width: 11, height: 11)
            Spacer()
            HStack(spacing: 5) {
                if wifiEnabled {
                    Image(systemName: "wifi").font(.system(size: 11, weight: .semibold))
                }
                Image(systemName: "battery.75percent").font(.system(size: 12.5, weight: .semibold))
            }
            .foregroundStyle(.primary)
        }
        .padding(.horizontal, 22)
        .padding(.top, 10)
        .padding(.bottom, 6)
        .background(Color(uiColor: .systemBackground))
    }

    // MARK: - 安卓原生主屏幕桌面

    private func androidHomeDesktop(
        style: VirtualPhoneWallpaperStyle,
        world: StoryWorld?,
        worldSmsCount: Int,
        shortcuts: (desktop: [AppShortcut], dock: [AppShortcut])
    ) -> some View {
        VStack(spacing: 0) {
            statusBar
                .contentShape(Rectangle())
                .onTapGesture {
                    withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                        showingQuickSettings = true
                    }
                }

            atAGlanceHeader(world: world)
                .padding(.top, 18)
                .padding(.horizontal, 24)

            floatingQuietWidget(style: style, worldSmsCount: worldSmsCount)
                .padding(.top, 16)
                .padding(.horizontal, 20)

            Spacer(minLength: 24)

            LazyVGrid(
                columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 4),
                spacing: 16
            ) {
                ForEach(shortcuts.desktop) { item in
                    circularDesktopIcon(item: item, showTitle: true)
                }
            }
            .padding(.horizontal, 18)
            .padding(.bottom, 22)

            HStack(spacing: 0) {
                ForEach(shortcuts.dock) { item in
                    circularDesktopIcon(item: item, showTitle: false)
                        .frame(maxWidth: .infinity)
                }
            }
            .padding(.horizontal, 18)
            .padding(.bottom, 18)

            searchPillBar(style: style)
                .padding(.horizontal, 18)
                .padding(.bottom, 14)

            Button {
                withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                    showingAppDrawer = true
                }
            } label: {
                Capsule()
                    .fill(Color.white.opacity(0.75))
                    .frame(width: 110, height: 4)
                    .padding(.vertical, 6)
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.bottom, 6)
        }
    }

    // MARK: - iOS / iPhone 造型主屏幕（灵动岛 + 2x2 日历/状态小组件 + 圆角矩形图标 + 毛玻璃 Dock）

    private func iOSDepthWallpaper(style: VirtualPhoneWallpaperStyle) -> some View {
        ZStack {
            LinearGradient(
                colors: [style.upperWash, style.midWave, style.deepBase],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            GeometryReader { proxy in
                let w = proxy.size.width
                let h = proxy.size.height
                Ellipse()
                    .fill(style.upperWash.opacity(0.65))
                    .frame(width: w * 1.15, height: h * 0.44)
                    .blur(radius: 36)
                    .offset(x: -w * 0.2, y: -h * 0.08)
                Ellipse()
                    .fill(style.activeTileFill.opacity(0.32))
                    .frame(width: w * 0.95, height: h * 0.36)
                    .blur(radius: 42)
                    .offset(x: w * 0.18, y: h * 0.38)
            }
        }
    }

    private func iOSDynamicIslandStatusBar(darkText: Bool, lightInk: Bool = false) -> some View {
        let ink: Color = lightInk ? .white : (darkText ? .primary : Color.black.opacity(0.84))
        return ZStack {
            HStack {
                Text(formattedClock)
                    .font(.system(size: 13.5, weight: .semibold).monospacedDigit())
                    .foregroundStyle(ink)
                Spacer()
                HStack(spacing: 5) {
                    Image(systemName: "cellularbars")
                        .font(.system(size: 11.5, weight: .semibold))
                    if wifiEnabled && !airplaneEnabled {
                        Image(systemName: "wifi")
                            .font(.system(size: 11.5, weight: .semibold))
                    } else if airplaneEnabled {
                        Image(systemName: "airplane")
                            .font(.system(size: 11.5, weight: .semibold))
                    }
                    Image(systemName: "battery.75percent")
                        .font(.system(size: 13.5, weight: .semibold))
                }
                .foregroundStyle(ink)
            }

            // 真实灵动岛黑色药丸（轻点弹跳互动）
            Capsule()
                .fill(Color.black)
                .frame(width: islandPopped ? 124 : 94, height: islandPopped ? 30 : 26)
                .overlay(alignment: .trailing) {
                    Circle()
                        .fill(Color(red: 0.10, green: 0.16, blue: 0.30))
                        .frame(width: 8, height: 8)
                        .overlay(Circle().stroke(Color.white.opacity(0.18), lineWidth: 0.6))
                        .padding(.trailing, 9)
                }
                .overlay(alignment: .leading) {
                    if islandPopped {
                        Circle()
                            .fill(Color.green)
                            .frame(width: 6, height: 6)
                            .padding(.leading, 11)
                            .transition(.scale.combined(with: .opacity))
                    }
                }
                .onTapGesture {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.62)) {
                        islandPopped.toggle()
                    }
                }
        }
        .padding(.horizontal, 22)
        .padding(.top, 11)
        .padding(.bottom, 6)
        .background(darkText ? Color(uiColor: .systemBackground) : Color.clear)
    }

    private func iOSHomeDesktop(
        style: VirtualPhoneWallpaperStyle,
        world: StoryWorld?,
        worldSmsCount: Int,
        shortcuts: (desktop: [AppShortcut], dock: [AppShortcut])
    ) -> some View {
        let dayNum = Calendar.current.component(.day, from: Date())
        let weekdayText = Date().formatted(.dateTime.weekday(.wide).locale(Locale(identifier: "zh_CN")))
        let latestHeart = (box.heartSamples ?? []).last
        let latestMemo = box.memos.first

        return VStack(spacing: 0) {
            iOSDynamicIslandStatusBar(darkText: false)
                .contentShape(Rectangle())
                .onTapGesture {
                    withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                        showingQuickSettings = true
                    }
                }

            // 顶部 2 格 iOS 2×2 经典圆角小组件（日历 + 今日状态）
            HStack(spacing: 14) {
                Button { launch(.diary) } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(weekdayText)
                            .font(.system(size: 11.5, weight: .semibold))
                            .foregroundStyle(Color(red: 0.94, green: 0.24, blue: 0.22))
                        Text("\(dayNum)")
                            .font(.system(size: 34, weight: .light).monospacedDigit())
                            .foregroundStyle(Color.black.opacity(0.88))
                        Spacer(minLength: 4)
                        Text(world?.title ?? "\(currentPersona.name) 的日程")
                            .font(.system(size: 11, weight: .medium))
                            .foregroundStyle(Color.black.opacity(0.55))
                            .lineLimit(1)
                        Text("\((box.diary ?? []).count) 篇日记 · \(box.memos.count) 备忘")
                            .font(.system(size: 10.5))
                            .foregroundStyle(Color.black.opacity(0.45))
                            .lineLimit(1)
                    }
                    .padding(14)
                    .frame(maxWidth: .infinity, minHeight: 138, maxHeight: 138, alignment: .topLeading)
                    .background(
                        Color.white.opacity(0.92),
                        in: RoundedRectangle(cornerRadius: 22, style: .continuous)
                    )
                    .shadow(color: .black.opacity(0.10), radius: 8, y: 3)
                }
                .buttonStyle(VirtualPhoneIconPressStyle())

                Button { launch(latestMemo != nil ? .memos : .health) } label: {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 5) {
                            Image(systemName: latestMemo != nil ? "note.text" : "heart.fill")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundStyle(latestMemo != nil ? Color(red: 0.94, green: 0.68, blue: 0.08) : Color(red: 0.96, green: 0.20, blue: 0.34))
                            Text(latestMemo != nil ? "备忘录" : "心率")
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundStyle(.white.opacity(0.88))
                            Spacer()
                        }
                        if let memo = latestMemo {
                            Text(memo.title)
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundStyle(.white)
                                .lineLimit(2)
                                .multilineTextAlignment(.leading)
                            Text(memo.body)
                                .font(.system(size: 11))
                                .foregroundStyle(.white.opacity(0.74))
                                .lineLimit(2)
                                .multilineTextAlignment(.leading)
                        } else if let heart = latestHeart {
                            Text("\(heart.bpm) BPM")
                                .font(.system(size: 24, weight: .semibold).monospacedDigit())
                                .foregroundStyle(.white)
                            Text(heart.mood.isEmpty ? "平静" : heart.mood)
                                .font(.system(size: 11.5))
                                .foregroundStyle(.white.opacity(0.76))
                        } else {
                            Text(worldSmsCount > 0 ? "\(worldSmsCount) 段短信" : "今天很安静")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundStyle(.white)
                            Text("点开查看 TA 的记录")
                                .font(.system(size: 11))
                                .foregroundStyle(.white.opacity(0.72))
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(14)
                    .frame(maxWidth: .infinity, minHeight: 138, maxHeight: 138, alignment: .topLeading)
                    .background(
                        Color.black.opacity(0.28),
                        in: RoundedRectangle(cornerRadius: 22, style: .continuous)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 22, style: .continuous)
                            .strokeBorder(Color.white.opacity(0.18), lineWidth: 0.8)
                    )
                }
                .buttonStyle(VirtualPhoneIconPressStyle())
            }
            .padding(.horizontal, 18)
            .padding(.top, 14)

            // iOS 4 列圆角矩形（Squircle）应用网格
            LazyVGrid(
                columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 4),
                spacing: 16
            ) {
                ForEach(shortcuts.desktop) { item in
                    iOSSquircleIcon(item: item, showTitle: true)
                }
            }
            .padding(.horizontal, 18)
            .padding(.top, 22)

            Spacer(minLength: 16)

            // iOS 标志性悬浮小「搜索」胶囊（位于 Dock 正上方）
            Button {
                withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                    showingAppDrawer = true
                }
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 11, weight: .semibold))
                    Text("搜索")
                        .font(.system(size: 11.5, weight: .medium))
                }
                .foregroundStyle(.white.opacity(0.92))
                .padding(.horizontal, 12)
                .padding(.vertical, 5)
                .background(Color.white.opacity(0.22), in: Capsule())
            }
            .buttonStyle(VirtualPhoneIconPressStyle())
            .padding(.bottom, 12)

            // iOS 经典半透明毛玻璃悬浮 Dock（4 枚圆角矩形图标）
            HStack(spacing: 0) {
                ForEach(shortcuts.dock) { item in
                    iOSSquircleIcon(item: item, showTitle: false)
                        .frame(maxWidth: .infinity)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 12)
            .background(
                Color.white.opacity(0.24),
                in: RoundedRectangle(cornerRadius: 28, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .strokeBorder(Color.white.opacity(0.22), lineWidth: 0.6)
            )
            .padding(.horizontal, 14)
            .padding(.bottom, 10)

            // iOS 白色 Home Indicator 横条
            Capsule()
                .fill(Color.white.opacity(0.84))
                .frame(width: 118, height: 4.5)
                .padding(.bottom, 8)
                .onTapGesture {
                    withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                        showingAppDrawer = true
                    }
                }
        }
    }

    private func iOSSquircleIcon(item: AppShortcut, showTitle: Bool) -> some View {
        Button(action: item.action) {
            VStack(spacing: 6) {
                ZStack(alignment: .topTrailing) {
                    RoundedRectangle(cornerRadius: 13.5, style: .continuous)
                        .fill(
                            LinearGradient(
                                colors: [item.iosBgTop, item.iosBgBottom],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )
                        .frame(width: 56, height: 56)
                        .shadow(color: .black.opacity(0.18), radius: 5, y: 2)
                        .overlay {
                            Image(systemName: item.symbol)
                                .font(.system(size: 24, weight: .semibold))
                                .foregroundStyle(item.iosIconInk)
                        }

                    if item.badgeCount > 0 {
                        Text("\(min(item.badgeCount, 99))")
                            .font(.system(size: 11, weight: .bold).monospacedDigit())
                            .foregroundStyle(.white)
                            .padding(.horizontal, 5.5)
                            .frame(minWidth: 19, minHeight: 19)
                            .background(Color(red: 1.0, green: 0.23, blue: 0.19), in: Capsule())
                            .offset(x: 5, y: -5)
                    }
                }

                if showTitle {
                    Text(item.title)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(.white)
                        .shadow(color: .black.opacity(0.50), radius: 2, y: 1)
                        .lineLimit(1)
                }
            }
        }
        .buttonStyle(VirtualPhoneIconPressStyle())
        .accessibilityIdentifier(item.identifier)
    }

    // MARK: - iOS 控制中心（毛玻璃 + 2x2 连接卡片 + 真实可拖亮度/音量竖条）

    private func iOSControlCenterOverlay(
        style: VirtualPhoneWallpaperStyle,
        world: StoryWorld?,
        worldSmsCount: Int
    ) -> some View {
        VStack(spacing: 14) {
            // 顶部状态条 + 灵动岛
            iOSDynamicIslandStatusBar(darkText: false, lightInk: true)

            // 第一行：左侧 2×2 连接卡片 + 右侧 2×2 角色状态卡
            HStack(spacing: 12) {
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                    ccRoundButton("airplane", active: airplaneEnabled, activeColor: .orange) {
                        airplaneEnabled.toggle()
                    }
                    ccRoundButton("antenna.radiowaves.left.and.right", active: !airplaneEnabled, activeColor: .green) {
                        airplaneEnabled.toggle()
                    }
                    ccRoundButton("wifi", active: wifiEnabled && !airplaneEnabled, activeColor: Color(red: 0.04, green: 0.52, blue: 1.0)) {
                        wifiEnabled.toggle()
                    }
                    ccRoundButton("wave.3.right", active: bluetoothEnabled, activeColor: Color(red: 0.04, green: 0.52, blue: 1.0)) {
                        bluetoothEnabled.toggle()
                    }
                }
                .padding(12)
                .frame(maxWidth: .infinity, minHeight: 132, maxHeight: 132)
                .background(Color.white.opacity(0.14), in: RoundedRectangle(cornerRadius: 24, style: .continuous))

                Button { launch(.sms) } label: {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(currentPersona.name)
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                            Spacer()
                            Image(systemName: "message.fill")
                                .font(.system(size: 12))
                                .foregroundStyle(.white.opacity(0.65))
                        }
                        Text(world?.title ?? "独立虚拟空间")
                            .font(.system(size: 11))
                            .foregroundStyle(.white.opacity(0.64))
                            .lineLimit(1)
                        Spacer()
                        Text(worldSmsCount > 0 ? "\(worldSmsCount) 段虚构短信" : "暂无未读消息")
                            .font(.system(size: 11.5, weight: .medium))
                            .foregroundStyle(.white.opacity(0.86))
                    }
                    .padding(14)
                    .frame(maxWidth: .infinity, minHeight: 132, maxHeight: 132, alignment: .topLeading)
                    .background(Color.white.opacity(0.14), in: RoundedRectangle(cornerRadius: 24, style: .continuous))
                }
                .buttonStyle(.plain)
            }

            // 第二行：左侧专注/旋转锁 + 右侧两根可拖动 iOS 竖向亮度 & 音量滑条
            HStack(spacing: 12) {
                VStack(spacing: 12) {
                    HStack(spacing: 12) {
                        Button {
                            rotationLocked.toggle()
                        } label: {
                            Image(systemName: rotationLocked ? "lock.rotation" : "lock.open.rotation")
                                .font(.system(size: 20, weight: .medium))
                                .foregroundStyle(rotationLocked ? .red : .white)
                                .frame(maxWidth: .infinity, minHeight: 60, maxHeight: 60)
                                .background(
                                    rotationLocked ? Color.white : Color.white.opacity(0.14),
                                    in: RoundedRectangle(cornerRadius: 18, style: .continuous)
                                )
                        }
                        .buttonStyle(.plain)

                        Button {
                            dndEnabled.toggle()
                        } label: {
                            Image(systemName: "moon.fill")
                                .font(.system(size: 19, weight: .medium))
                                .foregroundStyle(dndEnabled ? Color(red: 0.35, green: 0.34, blue: 0.84) : .white)
                                .frame(maxWidth: .infinity, minHeight: 60, maxHeight: 60)
                                .background(
                                    dndEnabled ? Color.white : Color.white.opacity(0.14),
                                    in: RoundedRectangle(cornerRadius: 18, style: .continuous)
                                )
                        }
                        .buttonStyle(.plain)
                    }

                    // 专注模式长胶囊
                    Button { dndEnabled.toggle() } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "moon.fill")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(dndEnabled ? .white : .white.opacity(0.8))
                                .frame(width: 30, height: 30)
                                .background(
                                    dndEnabled ? Color(red: 0.35, green: 0.34, blue: 0.84) : Color.white.opacity(0.16),
                                    in: Circle()
                                )
                            Text(dndEnabled ? "勿扰专注" : "专注模式")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundStyle(dndEnabled ? .black : .white)
                            Spacer()
                        }
                        .padding(.horizontal, 12)
                        .frame(maxWidth: .infinity, minHeight: 60, maxHeight: 60)
                        .background(
                            dndEnabled ? Color.white : Color.white.opacity(0.14),
                            in: RoundedRectangle(cornerRadius: 20, style: .continuous)
                        )
                    }
                    .buttonStyle(.plain)
                }
                .frame(maxWidth: .infinity)

                HStack(spacing: 12) {
                    iOSVerticalSlider(symbol: "sun.max.fill", value: $virtualBrightness)
                    iOSVerticalSlider(symbol: "speaker.wave.2.fill", value: $virtualVolume)
                }
                .frame(maxWidth: .infinity)
            }

            // 壁纸配色圆点 + 造型快捷切换
            HStack(spacing: 12) {
                HStack(spacing: 12) {
                    ForEach(VirtualPhoneWallpaperStyle.allCases) { item in
                        Button {
                            withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                                styleRaw = item.rawValue
                            }
                        } label: {
                            Circle()
                                .fill(item.swatchColor)
                                .frame(width: 24, height: 24)
                                .overlay(
                                    Circle()
                                        .strokeBorder(Color.white, lineWidth: style == item ? 2.2 : 0)
                                )
                        }
                        .buttonStyle(.plain)
                    }
                }
                Spacer()
                Button {
                    setOSStyle(.android)
                } label: {
                    Label("切回安卓", systemImage: "smartphone")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(Color.white.opacity(0.16), in: Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(Color.white.opacity(0.12), in: RoundedRectangle(cornerRadius: 20, style: .continuous))

            Spacer()

            Capsule()
                .fill(Color.white.opacity(0.65))
                .frame(width: 116, height: 4.5)
                .padding(.bottom, 10)
                .onTapGesture {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                        showingQuickSettings = false
                    }
                }
        }
        .padding(.horizontal, 18)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color.black.opacity(0.66))
        .background(.ultraThinMaterial)
    }

    private func ccRoundButton(_ symbol: String, active: Bool, activeColor: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 46, height: 46)
                .background(active ? activeColor : Color.white.opacity(0.16), in: Circle())
        }
        .buttonStyle(.plain)
    }

    private func iOSVerticalSlider(symbol: String, value: Binding<Double>) -> some View {
        GeometryReader { geo in
            let h = geo.size.height
            ZStack(alignment: .bottom) {
                RoundedRectangle(cornerRadius: 22, style: .continuous)
                    .fill(Color.white.opacity(0.16))
                Rectangle()
                    .fill(Color.white.opacity(0.92))
                    .frame(height: max(0, h * value.wrappedValue))
                Image(systemName: symbol)
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(value.wrappedValue > 0.25 ? Color.black.opacity(0.65) : Color.white.opacity(0.85))
                    .padding(.bottom, 14)
            }
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { drag in
                        let next = 1.0 - Double(drag.location.y / max(1, h))
                        value.wrappedValue = min(1.0, max(0.12, next))
                    }
            )
        }
        .frame(maxWidth: .infinity, minHeight: 132, maxHeight: 132)
    }

    // MARK: - iOS Spotlight 搜索与 App 资源库

    private func iOSSpotlightOverlay(allApps: [AppShortcut]) -> some View {
        let trimmed = drawerQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let filtered = trimmed.isEmpty
            ? allApps
            : allApps.filter { $0.title.localizedCaseInsensitiveContains(trimmed) }

        return VStack(spacing: 16) {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(.white.opacity(0.75))
                TextField("搜索 App", text: $drawerQuery)
                    .font(.system(size: 15))
                    .foregroundStyle(.white)
                    .tint(.white)
                if !drawerQuery.isEmpty {
                    Button { drawerQuery = "" } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(.white.opacity(0.65))
                    }
                    .buttonStyle(.plain)
                }
                Button("取消") {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                        showingAppDrawer = false
                    }
                }
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(.white)
            }
            .padding(.horizontal, 14)
            .frame(height: 44)
            .background(Color.white.opacity(0.18), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .padding(.horizontal, 18)
            .padding(.top, 28)

            ScrollView(showsIndicators: false) {
                LazyVGrid(
                    columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 4),
                    spacing: 20
                ) {
                    ForEach(filtered) { item in
                        iOSSquircleIcon(item: item, showTitle: true)
                    }
                }
                .padding(.horizontal, 18)
                .padding(.top, 6)
            }

            Capsule()
                .fill(Color.white.opacity(0.65))
                .frame(width: 118, height: 4.5)
                .padding(.bottom, 10)
                .onTapGesture {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                        showingAppDrawer = false
                    }
                }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color.black.opacity(0.62))
        .background(.ultraThinMaterial)
    }

    // MARK: - 抽象柔光壁纸

    private func phoneWallpaper(style: VirtualPhoneWallpaperStyle) -> some View {
        ZStack {
            style.deepBase

            // 上方倾斜云雾色带（参考真机桌面构图）
            GeometryReader { proxy in
                let w = proxy.size.width
                let h = proxy.size.height
                Path { p in
                    p.move(to: .zero)
                    p.addLine(to: CGPoint(x: w, y: 0))
                    p.addLine(to: CGPoint(x: w, y: h * 0.22))
                    p.addCurve(
                        to: CGPoint(x: 0, y: h * 0.40),
                        control1: CGPoint(x: w * 0.65, y: h * 0.28),
                        control2: CGPoint(x: w * 0.30, y: h * 0.38)
                    )
                    p.closeSubpath()
                }
                .fill(
                    LinearGradient(
                        colors: [style.upperWash, style.midWave],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
                .blur(radius: 18)

                Ellipse()
                    .fill(style.midWave.opacity(0.32))
                    .frame(width: w * 1.1, height: h * 0.24)
                    .rotationEffect(.degrees(-14))
                    .offset(x: -w * 0.10, y: h * 0.20)
                    .blur(radius: 26)
            }
        }
    }

    // MARK: - 极简状态栏 + 居中挖孔

    private var statusBar: some View {
        ZStack {
            HStack(spacing: 6) {
                Text(Date.now, format: .dateTime.hour().minute())
                    .font(.system(size: 13, weight: .medium))
                    .monospacedDigit()
                if dndEnabled {
                    Image(systemName: "minus.circle.fill")
                        .font(.system(size: 10))
                }
                Spacer()
                Text("5G")
                    .font(.system(size: 11, weight: .medium))
                Image(systemName: "cellularbars")
                    .font(.system(size: 11))
                Image(systemName: "battery.100percent")
                    .font(.system(size: 13))
            }
            .foregroundStyle(Color.black.opacity(0.75))

            // 顶部居中挖孔摄像头
            Circle()
                .fill(Color.black)
                .frame(width: 14, height: 14)
        }
        .padding(.horizontal, 20)
        .padding(.top, 12)
        .padding(.bottom, 6)
        .accessibilityIdentifier("vphone-status-bar")
    }

    // MARK: - 左上角裸字日期速览

    private func atAGlanceHeader(world: StoryWorld?) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(Date.now, format: .dateTime.month().day().weekday(.abbreviated))
                .font(.system(size: 22, weight: .regular))
                .foregroundStyle(.white)
                .shadow(color: .black.opacity(0.28), radius: 3, y: 1)

            HStack(spacing: 6) {
                Text(currentPersona.name)
                    .font(.system(size: 13, weight: .medium))
                if let world {
                    Text("·")
                    Text(world.title)
                        .font(.system(size: 13))
                        .lineLimit(1)
                }
            }
            .foregroundStyle(.white.opacity(0.88))
            .shadow(color: .black.opacity(0.24), radius: 2, y: 1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    // MARK: - 轻量悬浮胶囊小组件（时钟 / 心率 / 备忘）

    private func floatingQuietWidget(style: VirtualPhoneWallpaperStyle, worldSmsCount: Int) -> some View {
        let latestHeart = box.heartSamples?.first
        let latestMemo = box.memos.first

        return HStack(spacing: 10) {
            Button {
                launch(.memos)
            } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Text(Date.now, format: .dateTime.hour().minute())
                        .font(.system(size: 30, weight: .semibold, design: .rounded))
                        .monospacedDigit()
                        .foregroundStyle(style.activeTileInk)
                    Text(latestMemo?.title.isEmpty == false ? latestMemo!.title : (worldSmsCount > 0 ? "\(worldSmsCount) 段未读短信" : "今天没什么待办"))
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(style.activeTileInk.opacity(0.75))
                        .lineLimit(1)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 13)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(style.widgetSurface.opacity(0.92), in: RoundedRectangle(cornerRadius: 24, style: .continuous))
            }
            .buttonStyle(VirtualPhoneIconPressStyle())

            Button {
                launch(.health)
            } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Image(systemName: "heart.fill")
                        .font(.system(size: 13))
                        .foregroundStyle(Color(red: 0.85, green: 0.24, blue: 0.36))
                    Text(latestHeart.map { "\($0.bpm)" } ?? "72")
                        .font(.system(size: 24, weight: .semibold, design: .rounded))
                        .foregroundStyle(style.activeTileInk)
                    Text(latestHeart?.mood.isEmpty == false ? latestHeart!.mood : "平静")
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(style.activeTileInk.opacity(0.72))
                        .lineLimit(1)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 11)
                .frame(width: 96, alignment: .leading)
                .background(style.activeTileFill.opacity(0.94), in: RoundedRectangle(cornerRadius: 24, style: .continuous))
            }
            .buttonStyle(VirtualPhoneIconPressStyle())
        }
    }

    // MARK: - 纯圆形桌面图标（无杂乱底框与副标题）

    private func circularDesktopIcon(item: AppShortcut, showTitle: Bool) -> some View {
        Button(action: item.action) {
            VStack(spacing: 7) {
                ZStack(alignment: .topTrailing) {
                    Circle()
                        .fill(item.circleBg)
                        .frame(width: 54, height: 54)
                        .shadow(color: .black.opacity(0.18), radius: 4, y: 2)
                        .overlay(
                            Image(systemName: item.symbol)
                                .font(.system(size: 22, weight: .semibold))
                                .foregroundStyle(item.iconTint)
                        )

                    if item.badgeCount > 0 {
                        Circle()
                            .fill(Color(red: 0.90, green: 0.26, blue: 0.24))
                            .frame(width: 18, height: 18)
                            .overlay(
                                Text(item.badgeCount > 9 ? "9+" : "\(item.badgeCount)")
                                    .font(.system(size: 9.5, weight: .bold))
                                    .foregroundStyle(.white)
                            )
                            .offset(x: 3, y: -2)
                    }
                }

                if showTitle {
                    Text(item.title)
                        .font(.system(size: 11.5, weight: .regular))
                        .foregroundStyle(.white.opacity(0.94))
                        .lineLimit(1)
                        .shadow(color: .black.opacity(0.45), radius: 2, y: 1)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(VirtualPhoneIconPressStyle())
        .accessibilityIdentifier(item.identifier)
    }

    // MARK: - 底部白色搜索胶囊栏（还原原生桌面）

    private func searchPillBar(style: VirtualPhoneWallpaperStyle) -> some View {
        Button {
            launch(.ai)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(Color(red: 0.26, green: 0.52, blue: 0.96))
                Text("搜索或向 \(currentPersona.name) 的手机提问")
                    .font(.system(size: 13))
                    .foregroundStyle(Color.black.opacity(0.45))
                    .lineLimit(1)
                Spacer()
                Image(systemName: "mic.fill")
                    .font(.system(size: 15))
                    .foregroundStyle(Color(red: 0.20, green: 0.66, blue: 0.33))
            }
            .padding(.horizontal, 16)
            .frame(height: 46)
            .background(Color(red: 0.95, green: 0.96, blue: 0.97), in: Capsule())
            .shadow(color: .black.opacity(0.16), radius: 6, y: 2)
        }
        .buttonStyle(VirtualPhoneIconPressStyle())
    }

    // MARK: - 下拉快捷设置与通知中心（复刻真实下拉栏）

    private func quickSettingsShade(style: VirtualPhoneWallpaperStyle, worldSmsCount: Int) -> some View {
        let autoSmsOn = store.virtualPhoneSettings.allowAutoSmsUpdate
        let latestSms = box.smsThreads.first
        let latestMemo = box.memos.first

        return VStack(spacing: 14) {
            // 顶部时间与状态
            HStack {
                Text(Date.now, format: .dateTime.hour().minute())
                    .font(.system(size: 13, weight: .semibold))
                    .monospacedDigit()
                Text(Date.now, format: .dateTime.month().day().weekday(.abbreviated))
                    .font(.system(size: 13))
                    .foregroundStyle(.white.opacity(0.75))
                Spacer()
                Text("5G")
                    .font(.system(size: 11, weight: .medium))
                Image(systemName: "battery.100percent")
                    .font(.system(size: 12))
                Text("98%")
                    .font(.system(size: 11, weight: .medium))
            }
            .foregroundStyle(.white)
            .padding(.horizontal, 20)
            .padding(.top, 14)

            // 2×2 药丸形快捷磁贴（复刻原生快捷开关）
            VStack(spacing: 10) {
                HStack(spacing: 10) {
                    quickSettingPill(
                        title: "无线网络",
                        subtitle: wifiEnabled ? "已连接" : "已关闭",
                        symbol: "wifi",
                        active: wifiEnabled,
                        style: style
                    ) {
                        withAnimation(.spring(response: 0.25, dampingFraction: 0.8)) {
                            wifiEnabled.toggle()
                        }
                    }

                    quickSettingPill(
                        title: "短信自动更新",
                        subtitle: autoSmsOn ? "已开启" : "已关闭",
                        symbol: "message.fill",
                        active: autoSmsOn,
                        style: style
                    ) {
                        var s = store.virtualPhoneSettings
                        s.allowAutoSmsUpdate.toggle()
                        _ = store.setVirtualPhoneSettings(s)
                    }
                }

                HStack(spacing: 10) {
                    quickSettingPill(
                        title: "勿扰模式",
                        subtitle: dndEnabled ? "已开启" : "关闭",
                        symbol: "minus.circle",
                        active: dndEnabled,
                        style: style
                    ) {
                        withAnimation(.spring(response: 0.25, dampingFraction: 0.8)) {
                            dndEnabled.toggle()
                        }
                    }

                    // 4 颗纯色壁纸配色圆点（不写任何术语）
                    HStack(spacing: 10) {
                        ForEach(VirtualPhoneWallpaperStyle.allCases) { option in
                            let selected = option == style
                            Button {
                                withAnimation(.easeInOut(duration: 0.28)) {
                                    styleRaw = option.rawValue
                                }
                            } label: {
                                Circle()
                                    .fill(option.swatchColor)
                                    .frame(width: 24, height: 24)
                                    .overlay(
                                        Circle()
                                            .strokeBorder(.white, lineWidth: selected ? 2.5 : 0)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .frame(height: 58)
                    .background(Color(red: 0.16, green: 0.17, blue: 0.19), in: Capsule())
                }
            }
            .padding(.horizontal, 16)

            // 下半部分：浅色圆角通知抽屉（复刻原生浅灰通知区域）
            VStack(alignment: .leading, spacing: 12) {
                if let latestSms {
                    notificationCard(
                        icon: "message.fill",
                        iconColor: Color(red: 0.14, green: 0.45, blue: 0.92),
                        appName: "短信 · \(latestSms.partnerName)",
                        title: latestSms.messages.last?.senderName ?? latestSms.partnerName,
                        bodyText: latestSms.previewText.isEmpty ? "有一条新的虚构往来" : latestSms.previewText
                    ) {
                        launch(.sms)
                    }
                }

                if let latestMemo {
                    notificationCard(
                        icon: "note.text",
                        iconColor: Color(red: 0.86, green: 0.58, blue: 0.08),
                        appName: "备忘录",
                        title: latestMemo.title,
                        bodyText: latestMemo.body
                    ) {
                        launch(.memos)
                    }
                }

                if latestSms == nil && latestMemo == nil {
                    notificationCard(
                        icon: "bell.fill",
                        iconColor: Color(red: 0.36, green: 0.44, blue: 0.62),
                        appName: "\(currentPersona.name) 的手机",
                        title: "暂无新通知",
                        bodyText: worldSmsCount > 0 ? "短信信箱共有 \(worldSmsCount) 段往来" : "所有消息与日程均为剧情模拟，独立保存。"
                    ) {
                        withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                            showingQuickSettings = false
                        }
                    }
                }

                Spacer()

                HStack {
                    Button("收起") {
                        withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                            showingQuickSettings = false
                        }
                    }
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(Color.black.opacity(0.75))
                    .padding(.horizontal, 18)
                    .padding(.vertical, 9)
                    .background(Color.white.opacity(0.85), in: Capsule())

                    Button("切到 iPhone") {
                        setOSStyle(.ios)
                    }
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(Color.black.opacity(0.75))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(Color.white.opacity(0.85), in: Capsule())

                    Spacer()

                    Button("全部应用") {
                        withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) {
                            showingQuickSettings = false
                            showingAppDrawer = true
                        }
                    }
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(Color.black.opacity(0.75))
                    .padding(.horizontal, 18)
                    .padding(.vertical, 9)
                    .background(Color.white.opacity(0.85), in: Capsule())
                }

                Capsule()
                    .fill(Color.black.opacity(0.35))
                    .frame(width: 108, height: 4)
                    .frame(maxWidth: .infinity)
                    .onTapGesture {
                        withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                            showingQuickSettings = false
                        }
                    }
            }
            .padding(16)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(
                Color(red: 0.90, green: 0.91, blue: 0.93),
                in: RoundedRectangle(cornerRadius: 28, style: .continuous)
            )
        }
        .background(Color.black.opacity(0.96))
    }

    private func quickSettingPill(
        title: String,
        subtitle: String,
        symbol: String,
        active: Bool,
        style: VirtualPhoneWallpaperStyle,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 10) {
                Image(systemName: symbol)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(active ? style.activeTileInk : .white.opacity(0.86))
                VStack(alignment: .leading, spacing: 1) {
                    Text(title)
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundStyle(active ? style.activeTileInk : .white.opacity(0.92))
                        .lineLimit(1)
                    Text(subtitle)
                        .font(.system(size: 10.5))
                        .foregroundStyle(active ? style.activeTileInk.opacity(0.75) : .white.opacity(0.58))
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 14)
            .frame(height: 58)
            .background(
                active ? style.activeTileFill : Color(red: 0.16, green: 0.17, blue: 0.19),
                in: Capsule()
            )
        }
        .buttonStyle(VirtualPhoneIconPressStyle())
    }

    private func notificationCard(
        icon: String,
        iconColor: Color,
        appName: String,
        title: String,
        bodyText: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 7) {
                    Image(systemName: icon)
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 20, height: 20)
                        .background(iconColor, in: Circle())
                    Text(appName)
                        .font(.system(size: 11.5, weight: .medium))
                        .foregroundStyle(Color.black.opacity(0.58))
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(Color.black.opacity(0.32))
                }
                Text(title)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(Color.black.opacity(0.90))
                    .lineLimit(1)
                Text(bodyText)
                    .font(.system(size: 12.5))
                    .foregroundStyle(Color.black.opacity(0.65))
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.white.opacity(0.82), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    // MARK: - 上滑浅色全部应用抽屉（复刻原生抽屉）

    private func appDrawerOverlay(allApps: [AppShortcut]) -> some View {
        let filtered = drawerQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? allApps
            : allApps.filter { $0.title.localizedCaseInsensitiveContains(drawerQuery) }

        return VStack(spacing: 16) {
            // 顶部白色搜索栏
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Color(red: 0.26, green: 0.52, blue: 0.96))
                TextField("搜索应用", text: $drawerQuery)
                    .font(.system(size: 14))
                    .foregroundStyle(.black)
                if !drawerQuery.isEmpty {
                    Button {
                        drawerQuery = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(.gray)
                    }
                    .buttonStyle(.plain)
                }
                Button("返回") {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                        showingAppDrawer = false
                    }
                }
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(Color(red: 0.16, green: 0.45, blue: 0.90))
            }
            .padding(.horizontal, 16)
            .frame(height: 46)
            .background(Color.white, in: Capsule())
            .padding(.horizontal, 16)
            .padding(.top, 22)

            Text("全部应用")
                .font(.system(size: 12.5, weight: .medium))
                .foregroundStyle(Color.black.opacity(0.55))

            ScrollView(showsIndicators: false) {
                LazyVGrid(
                    columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 4),
                    spacing: 20
                ) {
                    ForEach(filtered) { item in
                        Button(action: item.action) {
                            VStack(spacing: 7) {
                                Circle()
                                    .fill(Color.white)
                                    .frame(width: 54, height: 54)
                                    .shadow(color: .black.opacity(0.08), radius: 3, y: 1)
                                    .overlay(
                                        Image(systemName: item.symbol)
                                            .font(.system(size: 22, weight: .semibold))
                                            .foregroundStyle(item.iconTint)
                                    )
                                Text(item.title)
                                    .font(.system(size: 11.5))
                                    .foregroundStyle(Color.black.opacity(0.84))
                                    .lineLimit(1)
                            }
                        }
                        .buttonStyle(VirtualPhoneIconPressStyle())
                    }
                }
                .padding(.horizontal, 18)
                .padding(.top, 4)
            }

            Capsule()
                .fill(Color.black.opacity(0.35))
                .frame(width: 108, height: 4)
                .padding(.bottom, 10)
                .onTapGesture {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                        showingAppDrawer = false
                    }
                }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(red: 0.90, green: 0.91, blue: 0.93))
    }
}

// MARK: - 短信（IOS-QA-29）

private struct VirtualPhoneSmsView: View {
    let store: ChatStore
    let persona: Persona
    let identity: Identity

    @Environment(\.dismiss) private var dismiss
    @Environment(\.virtualPhoneCloseApp) private var closeApp
    @Environment(AppLanguageStore.self) private var l10n
    @State private var selectedPartnerID: Persona.ID?
    @State private var generating = false
    @State private var error: String?
    @State private var showingWorlds = false
    @State private var editingWorld: StoryWorld?
    @State private var composerPartner: Persona?
    @State private var manualText = ""
    @State private var manualIncoming = false

    var body: some View {
        let eligibility = store.virtualPhoneSmsEligibility(for: persona.id)
        let box = store.virtualPhoneBox(for: persona.id, identityID: identity.id)
        List {
            switch eligibility {
            case .blockedMissingWorld:
                Section {
                    ContentUnavailableView {
                        Label(l10n.t("尚未关联世界观"), systemImage: "globe.badge.chevron.backward")
                    } description: {
                        Text(l10n.t("虚构短信需要基于「世界观」与角色间的显式关系生成，请先将该角色加入世界观并定义关系。"))
                    } actions: {
                        Button(l10n.t("前往创建 / 关联世界观")) {
                            showingWorlds = true
                        }
                        .buttonStyle(.borderedProminent)
                        .accessibilityIdentifier("vphone-sms-goto-worlds")
                    }
                    .listRowBackground(Color.clear)
                }

            case .blockedMissingRelations(let worldTitle):
                Section {
                    ContentUnavailableView {
                        Label(l10n.t("暂无可用角色关系"), systemImage: "person.2.slash")
                    } description: {
                        Text(l10n.format("当前世界观「%@」中尚未定义与 TA 相关的角色关系，无法生成虚构短信。", worldTitle))
                    } actions: {
                        Button(l10n.t("去世界观添加角色关系")) {
                            if let world = store.world(for: persona) {
                                editingWorld = world
                            } else {
                                showingWorlds = true
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .accessibilityIdentifier("vphone-sms-goto-relations")
                    }
                    .listRowBackground(Color.clear)
                }

            case .ready(let world, let partners):
                let threads = box.smsThreads.filter { $0.worldID == world.id }
                Section {
                    Picker(l10n.t("联系角色"), selection: Binding(
                        get: { selectedPartnerID ?? partners.first?.id ?? UUID() },
                        set: { selectedPartnerID = $0 }
                    )) {
                        ForEach(partners) { partner in
                            Text(partner.name).tag(partner.id)
                        }
                    }

                    Button {
                        let target = partners.first { $0.id == selectedPartnerID } ?? partners[0]
                        Task { await generateSms(partner: target, world: world) }
                    } label: {
                        if generating {
                            HStack { ProgressView(); Text(l10n.t("正在生成虚构短信…")) }
                        } else {
                            Label(l10n.t("按需生成一段新短信"), systemImage: "sparkles")
                        }
                    }
                    .disabled(generating)
                    .accessibilityIdentifier("vphone-sms-generate")

                    Button {
                        composerPartner = partners.first { $0.id == selectedPartnerID } ?? partners[0]
                    } label: {
                        Label(l10n.t("手动补充一条短信"), systemImage: "square.and.pencil")
                    }
                    .disabled(generating)
                } header: {
                    Text(l10n.format("世界观：%@", world.title))
                } footer: {
                    Text(l10n.t("仅基于同一世界观与显式角色关系按需生成，不会读取或发送现实手机短信。"))
                }

                if let error {
                    Section { Text(error).foregroundStyle(.red).font(.caption) }
                }

                if threads.isEmpty {
                    ContentUnavailableView(
                        l10n.t("还没有虚构短信"),
                        systemImage: "message",
                        description: Text(l10n.t("点击上方「按需生成一段新短信」，查看 TA 与世界观伙伴之间的日常联系。"))
                    )
                    .listRowBackground(Color.clear)
                } else {
                    ForEach(threads) { thread in
                        Section(thread.partnerName) {
                            ForEach(thread.messages) { msg in
                                VStack(alignment: msg.isIncoming ? .leading : .trailing, spacing: 4) {
                                    Text(msg.senderName)
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(.secondary)
                                    Text(msg.text)
                                        .font(.subheadline)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 7)
                                        .background(
                                            msg.isIncoming ? Color(uiColor: .tertiarySystemFill) : Color.green.opacity(0.22),
                                            in: RoundedRectangle(cornerRadius: 12)
                                        )
                                }
                                .frame(maxWidth: .infinity, alignment: msg.isIncoming ? .leading : .trailing)
                                .contextMenu {
                                    if msg.writtenToMemory != true {
                                        Button {
                                            _ = store.writeSmsToMemory(
                                                msg,
                                                threadID: thread.id,
                                                for: persona.id,
                                                identityID: identity.id,
                                                worldID: world.id
                                            )
                                        } label: {
                                            Label(l10n.t("写入独立记忆"), systemImage: "brain")
                                        }
                                    }
                                    Button(role: .destructive) {
                                        _ = store.deleteVirtualSmsMessage(msg.id, threadID: thread.id, for: persona.id, identityID: identity.id)
                                    } label: {
                                        Label(l10n.t("删除"), systemImage: "trash")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle(l10n.t("短信"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button(l10n.t("返回桌面")) { if let closeApp { closeApp() } else { dismiss() } } }
        }
        .sheet(isPresented: $showingWorlds) {
            NavigationStack {
                StoryWorldsScreen(store: store, identityID: identity.id)
            }
        }
        .fullScreenCover(item: $editingWorld) { world in
            StoryWorldEditor(store: store, identityID: identity.id, draft: world, isEditing: true)
        }
        .sheet(item: $composerPartner) { partner in
            NavigationStack {
                Form {
                    Picker(l10n.t("发送方向"), selection: $manualIncoming) {
                        Text(l10n.format("%@ 发给 %@", persona.name, partner.name)).tag(false)
                        Text(l10n.format("%@ 发给 %@", partner.name, persona.name)).tag(true)
                    }
                    TextField(l10n.t("短信内容"), text: $manualText, axis: .vertical)
                        .lineLimit(2...4)
                }
                .navigationTitle(l10n.t("新增短信"))
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(l10n.t("取消")) { composerPartner = nil }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button(l10n.t("保存")) {
                            if store.addManualVirtualSms(
                                text: manualText,
                                isIncoming: manualIncoming,
                                owner: persona,
                                partner: partner,
                                identityID: identity.id
                            ) {
                                manualText = ""
                                composerPartner = nil
                            }
                        }
                        .disabled(manualText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
            }
        }
    }

    private func generateSms(partner: Persona, world: StoryWorld) async {
        generating = true
        error = nil
        defer { generating = false }
        do {
            try await store.generateVirtualSms(
                owner: persona,
                partner: partner,
                world: world,
                identity: identity
            )
        } catch {
            self.error = error.localizedDescription
        }
    }
}

// MARK: - 二手（IOS-QA-30）

private struct VirtualPhoneListingsView: View {
    let store: ChatStore
    let persona: Persona
    let identity: Identity

    @Environment(\.dismiss) private var dismiss
    @Environment(\.virtualPhoneCloseApp) private var closeApp
    @Environment(AppLanguageStore.self) private var l10n
    @State private var generating = false
    @State private var error: String?
    @State private var showingEditor = false
    @State private var newTitle = ""
    @State private var newPrice = ""
    @State private var newCondition = "九成新"
    @State private var newStory = ""

    var body: some View {
        let box = store.virtualPhoneBox(for: persona.id, identityID: identity.id)
        let hasContext = store.hasVirtualListingContext(for: persona.id, identityID: identity.id)

        List {
            Section {
                if hasContext {
                    Button {
                        Task { await generateListings() }
                    } label: {
                        if generating {
                            HStack { ProgressView(); Text(l10n.t("正在构思闲置物品…")) }
                        } else {
                            Label(l10n.t("根据对话与经历生成物品"), systemImage: "sparkles")
                        }
                    }
                    .disabled(generating)
                    .accessibilityIdentifier("vphone-listings-generate")
                } else {
                    Text(l10n.t("当前还没有足够的聊天或回忆语境，先和 TA 聊几句后再来生成符合经历的闲置物品吧。"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                Button {
                    showingEditor = true
                } label: {
                    Label(l10n.t("手动上架闲置物品"), systemImage: "plus")
                }
            } footer: {
                Text(l10n.t("仅展示角色剧情向虚构物品与背后故事，不包含真实购买或支付功能。"))
            }

            if let error {
                Section { Text(error).foregroundStyle(.red).font(.caption) }
            }

            if box.listings.isEmpty {
                ContentUnavailableView(
                    l10n.t("暂无闲置物品"),
                    systemImage: "bag",
                    description: Text(l10n.t("这里不会预置虚假商品；有对话语境后可按需生成，或手动记录一件。"))
                )
                .listRowBackground(Color.clear)
            } else {
                ForEach(box.listings) { item in
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(item.title).font(.headline)
                            Spacer()
                            Text(item.priceText)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.orange)
                        }
                        Text(item.condition)
                            .font(.caption2)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color.orange.opacity(0.14), in: Capsule())
                        Text(item.story)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 4)
                    .swipeActions {
                        Button(role: .destructive) {
                            _ = store.deleteVirtualListing(item.id, for: persona.id, identityID: identity.id)
                        } label: {
                            Label(l10n.t("删除"), systemImage: "trash")
                        }
                    }
                }
            }
        }
        .navigationTitle(l10n.t("二手"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button(l10n.t("返回桌面")) { if let closeApp { closeApp() } else { dismiss() } } }
        }
        .sheet(isPresented: $showingEditor) {
            NavigationStack {
                Form {
                    TextField(l10n.t("物品名称"), text: $newTitle)
                    TextField(l10n.t("虚构价格（如 ¥50 或 一张明信片）"), text: $newPrice)
                    TextField(l10n.t("成色"), text: $newCondition)
                    TextField(l10n.t("物主故事"), text: $newStory, axis: .vertical)
                        .lineLimit(3...6)
                }
                .navigationTitle(l10n.t("上架闲置"))
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button(l10n.t("取消")) { showingEditor = false } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button(l10n.t("保存")) {
                            let item = VirtualListing(
                                title: newTitle.trimmingCharacters(in: .whitespacesAndNewlines),
                                priceText: newPrice.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "面议" : newPrice,
                                condition: newCondition.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "九成新" : newCondition,
                                story: newStory.trimmingCharacters(in: .whitespacesAndNewlines),
                                isManual: true
                            )
                            if store.addVirtualListing(item, for: persona.id, identityID: identity.id) {
                                newTitle = ""; newPrice = ""; newStory = ""
                                showingEditor = false
                            }
                        }
                        .disabled(newTitle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                  || newStory.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
            }
        }
    }

    private func generateListings() async {
        generating = true
        error = nil
        defer { generating = false }
        do {
            try await store.generateVirtualListings(owner: persona, identity: identity)
        } catch {
            self.error = error.localizedDescription
        }
    }
}

// MARK: - 备忘录（IOS-QA-31：命名严格固定为「备忘录」，绝不称日记）

private struct VirtualPhoneMemosView: View {
    let store: ChatStore
    let persona: Persona
    let identity: Identity

    @Environment(\.dismiss) private var dismiss
    @Environment(\.virtualPhoneCloseApp) private var closeApp
    @Environment(AppLanguageStore.self) private var l10n
    @State private var generating = false
    @State private var error: String?
    @State private var editingMemo: VirtualMemo?

    var body: some View {
        let box = store.virtualPhoneBox(for: persona.id, identityID: identity.id)
        let sortedMemos = box.memos.sorted {
            let lp = $0.isPinned == true
            let rp = $1.isPinned == true
            if lp != rp { return lp }
            return $0.updatedAt > $1.updatedAt
        }

        List {
            Section {
                Button {
                    Task { await generateMemo() }
                } label: {
                    if generating {
                        HStack { ProgressView(); Text(l10n.t("正在记录备忘录…")) }
                    } else {
                        Label(l10n.t("根据剧情与记忆生成一条"), systemImage: "sparkles")
                    }
                }
                .disabled(generating)
                .accessibilityIdentifier("vphone-memos-generate")

                Button {
                    editingMemo = VirtualMemo(title: "", body: "", category: .misc, isManual: true)
                } label: {
                    Label(l10n.t("新建备忘录"), systemImage: "square.and.pencil")
                }
                .accessibilityIdentifier("vphone-memos-new")
            }

            if let error {
                Section { Text(error).foregroundStyle(.red).font(.caption) }
            }

            if sortedMemos.isEmpty {
                ContentUnavailableView(
                    l10n.t("备忘录为空"),
                    systemImage: "note.text",
                    description: Text(l10n.t("可由角色按近期对话随手记下清单、灵感或计划，也支持手动编辑。"))
                )
                .listRowBackground(Color.clear)
            } else {
                ForEach(sortedMemos) { memo in
                    Button {
                        editingMemo = memo
                    } label: {
                        VStack(alignment: .leading, spacing: 5) {
                            HStack(spacing: 6) {
                                if memo.isPinned == true {
                                    Image(systemName: "pin.fill")
                                        .font(.caption2)
                                        .foregroundStyle(.orange)
                                }
                                Text(memo.title)
                                    .font(.headline)
                                    .foregroundStyle(.primary)
                                Spacer()
                                Text(l10n.t(memo.category.title))
                                    .font(.caption2)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(Color.yellow.opacity(0.22), in: Capsule())
                                    .foregroundStyle(.secondary)
                            }
                            Text(memo.body)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(3)
                        }
                        .padding(.vertical, 3)
                    }
                    .swipeActions {
                        Button(role: .destructive) {
                            _ = store.deleteVirtualMemo(memo.id, for: persona.id, identityID: identity.id)
                        } label: {
                            Label(l10n.t("删除"), systemImage: "trash")
                        }
                    }
                }
            }
        }
        .navigationTitle(l10n.t("备忘录"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button(l10n.t("返回桌面")) { if let closeApp { closeApp() } else { dismiss() } } }
        }
        .sheet(item: $editingMemo) { draft in
            VirtualMemoEditorSheet(memo: draft) { saved in
                _ = store.saveVirtualMemo(saved, for: persona.id, identityID: identity.id)
                editingMemo = nil
            }
        }
    }

    private func generateMemo() async {
        generating = true
        error = nil
        defer { generating = false }
        do {
            try await store.generateVirtualMemo(owner: persona, identity: identity)
        } catch {
            self.error = error.localizedDescription
        }
    }
}

private struct VirtualMemoEditorSheet: View {
    @State var memo: VirtualMemo
    let onSave: (VirtualMemo) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        NavigationStack {
            Form {
                TextField(l10n.t("标题"), text: $memo.title)
                Picker(l10n.t("分类"), selection: $memo.category) {
                    ForEach(VirtualMemoCategory.allCases, id: \.self) { category in
                        Text(l10n.t(category.title)).tag(category)
                    }
                }
                Toggle(l10n.t("置顶"), isOn: Binding(
                    get: { memo.isPinned == true },
                    set: { memo.isPinned = $0 }
                ))
                TextField(l10n.t("备忘正文"), text: $memo.body, axis: .vertical)
                    .lineLimit(4...10)
            }
            .navigationTitle(l10n.t("编辑备忘录"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(l10n.t("取消")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("保存")) {
                        var updated = memo
                        updated.title = memo.title.trimmingCharacters(in: .whitespacesAndNewlines)
                        updated.body = memo.body.trimmingCharacters(in: .whitespacesAndNewlines)
                        if updated.title.isEmpty { updated.title = l10n.t("随手备忘") }
                        updated.updatedAt = Date()
                        onSave(updated)
                    }
                    .disabled(memo.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}


// MARK: - TA 的手机：私人日记（与备忘录是两个独立 App）

private struct VirtualDiaryScreen: View {
    let store: ChatStore
    let persona: Persona
    let identity: Identity

    @Environment(\.dismiss) private var dismiss
    @Environment(\.virtualPhoneCloseApp) private var closeApp
    @State private var generating = false
    @State private var error: String?
    @State private var editing: VirtualDiaryEntry?

    private var entries: [VirtualDiaryEntry] {
        (store.virtualPhoneBox(for: persona.id, identityID: identity.id).diary ?? [])
            .sorted { $0.createdAt > $1.createdAt }
    }

    var body: some View {
        List {
            Section {
                Button {
                    Task { await generate() }
                } label: {
                    Label(generating ? "正在写日记…" : "让 TA 根据经历写日记", systemImage: "sparkles")
                }
                .disabled(generating)
                .accessibilityIdentifier("vphone-diary-generate")
                Button {
                    editing = VirtualDiaryEntry(title: "", body: "", isManual: true)
                } label: {
                    Label("新建日记", systemImage: "square.and.pencil")
                }
                .accessibilityIdentifier("vphone-diary-new")
            }
            if let error { Section { Text(error).foregroundStyle(.red).font(.caption) } }
            if entries.isEmpty {
                ContentUnavailableView("还没有日记", systemImage: "book.closed",
                                       description: Text("可以由角色回顾剧情和聊天经历，也可以手动记录。"))
            } else {
                ForEach(entries) { entry in
                    Button { editing = entry } label: {
                        VStack(alignment: .leading, spacing: 7) {
                            HStack {
                                Text(entry.title).font(.headline).foregroundStyle(.primary)
                                Spacer()
                                Text(entry.mood)
                                    .font(.caption2).foregroundStyle(.secondary)
                            }
                            Text(entry.createdAt, style: .date)
                                .font(.caption).foregroundStyle(.secondary)
                            Text(entry.body).font(.subheadline).foregroundStyle(.secondary)
                                .lineLimit(3)
                        }
                        .padding(.vertical, 5)
                    }
                    .swipeActions {
                        Button(role: .destructive) {
                            _ = store.deleteVirtualDiary(entry.id, for: persona.id, identityID: identity.id)
                        } label: { Label("删除", systemImage: "trash") }
                    }
                }
            }
        }
        .navigationTitle("私人日记")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("返回桌面") { if let closeApp { closeApp() } else { dismiss() } }
            }
        }
        .sheet(item: $editing) { entry in
            VirtualDiaryEditor(entry: entry) { updated in
                guard store.saveVirtualDiary(updated, for: persona.id, identityID: identity.id) else {
                    error = store.error ?? "保存失败"
                    return
                }
                editing = nil
            }
        }
        .accessibilityIdentifier("vphone-diary-screen")
    }

    private func generate() async {
        generating = true
        error = nil
        defer { generating = false }
        do { try await store.generateVirtualDiary(owner: persona, identity: identity) }
        catch { self.error = error.localizedDescription }
    }
}

private struct VirtualDiaryEditor: View {
    @State var entry: VirtualDiaryEntry
    let onSave: (VirtualDiaryEntry) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                TextField("标题", text: $entry.title)
                TextField("心情", text: $entry.mood)
                TextField("日记正文", text: $entry.body, axis: .vertical)
                    .lineLimit(6...15)
            }
            .navigationTitle("日记")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        var updated = entry
                        updated.title = String(entry.title.trimmingCharacters(in: .whitespacesAndNewlines).prefix(40))
                        updated.mood = String(entry.mood.trimmingCharacters(in: .whitespacesAndNewlines).prefix(16))
                        updated.body = String(entry.body.trimmingCharacters(in: .whitespacesAndNewlines).prefix(1200))
                        if updated.title.isEmpty { updated.title = "今日心事" }
                        if updated.mood.isEmpty { updated.mood = "平静" }
                        onSave(updated)
                        dismiss()
                    }
                    .disabled(entry.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}

// MARK: - TA 的手机：剧情模拟心率（不读取健康数据）

private struct VirtualHeartScreen: View {
    let store: ChatStore
    let persona: Persona
    let identity: Identity

    @Environment(\.dismiss) private var dismiss
    @Environment(\.virtualPhoneCloseApp) private var closeApp
    @State private var generating = false
    @State private var error: String?

    private var samples: [VirtualHeartSample] {
        store.virtualPhoneBox(for: persona.id, identityID: identity.id).heartSamples ?? []
    }

    var body: some View {
        List {
            Section {
                VStack(spacing: 10) {
                    Image(systemName: "heart.fill")
                        .font(.system(size: 40))
                        .foregroundStyle(.pink)
                    if let latest = samples.first {
                        HStack(alignment: .firstTextBaseline, spacing: 6) {
                            Text("\(latest.bpm)")
                                .font(.system(size: 48, weight: .semibold, design: .rounded))
                                .monospacedDigit()
                            Text("bpm")
                                .font(.headline).foregroundStyle(.secondary)
                        }
                        Text(latest.mood).font(.headline)
                        Text(latest.note)
                            .font(.subheadline)
                            .multilineTextAlignment(.center)
                            .foregroundStyle(.secondary)
                    } else {
                        Text("暂无模拟记录").font(.headline)
                    }
                    Text("故事内虚构心率 · 非真实健康监测")
                        .font(.caption2).foregroundStyle(.secondary)
                    if !samples.isEmpty {
                        HStack(alignment: .bottom, spacing: 8) {
                            ForEach(Array(samples.prefix(10).reversed())) { sample in
                                Capsule()
                                    .fill(Color.pink.gradient)
                                    .frame(maxWidth: .infinity)
                                    .frame(height: CGFloat(sample.bpm - 40) * 0.55 + 16)
                                    .accessibilityLabel("\(sample.bpm) bpm")
                            }
                        }
                        .frame(height: 125, alignment: .bottom)
                        .accessibilityIdentifier("vphone-heart-history-chart")
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 16)

                Button {
                    Task { await generate() }
                } label: {
                    Label(generating ? "正在生成剧情状态…" : "模拟 TA 此刻的心率", systemImage: "waveform.path.ecg")
                }
                .disabled(generating)
                .accessibilityIdentifier("vphone-heart-generate")
            }
            if let error { Section { Text(error).foregroundStyle(.red) } }
            if !samples.isEmpty {
                Section("历史状态") {
                    ForEach(samples) { sample in
                        HStack(alignment: .top) {
                            VStack(alignment: .leading, spacing: 3) {
                                Text("\(sample.bpm) bpm · \(sample.mood)")
                                    .font(.subheadline.weight(.semibold))
                                Text(sample.note).font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer(minLength: 8)
                            Text(sample.recordedAt, style: .time)
                                .font(.caption2).foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }
        .navigationTitle("剧情心率")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("返回桌面") { if let closeApp { closeApp() } else { dismiss() } }
            }
        }
        .accessibilityIdentifier("vphone-heart-screen")
    }

    private func generate() async {
        generating = true
        error = nil
        defer { generating = false }
        do { try await store.generateVirtualHeartSample(owner: persona, identity: identity) }
        catch { self.error = error.localizedDescription }
    }
}

// MARK: - TA 的手机：多工具小智能体（真实调用角色模型）

private struct VirtualAgentsScreen: View {
    let store: ChatStore
    let persona: Persona
    let identity: Identity

    @Environment(\.dismiss) private var dismiss
    @Environment(\.virtualPhoneCloseApp) private var closeApp
    @State private var activeTool: VirtualAgentTool?
    @State private var error: String?

    private var records: [VirtualAgentRecord] {
        store.virtualPhoneBox(for: persona.id, identityID: identity.id).agentRecords ?? []
    }

    var body: some View {
        List {
            Section("智能体工具") {
                ForEach(VirtualAgentTool.allCases) { tool in
                    Button {
                        Task { await run(tool) }
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: tool.symbol)
                                .font(.title3)
                                .frame(width: 34, height: 34)
                                .foregroundStyle(.indigo)
                            Text(tool.title).foregroundStyle(.primary)
                            Spacer()
                            if activeTool == tool { ProgressView() }
                            else { Image(systemName: "sparkles").foregroundStyle(.secondary) }
                        }
                    }
                    .disabled(activeTool != nil)
                    .accessibilityIdentifier("vphone-agent-\(tool.rawValue)")
                }
            }
            if let error { Section { Text(error).foregroundStyle(.red) } }
            if records.isEmpty {
                ContentUnavailableView("还没有智能体记录", systemImage: "sparkles.rectangle.stack",
                                       description: Text("选择一个工具，按角色设定与近期经历生成内容。"))
            } else {
                Section("历史结果") {
                    ForEach(records) { record in
                        VStack(alignment: .leading, spacing: 8) {
                            HStack {
                                Label(record.tool.title, systemImage: record.tool.symbol)
                                    .font(.subheadline.weight(.semibold))
                                Spacer()
                                Text(record.createdAt, style: .date)
                                    .font(.caption2).foregroundStyle(.secondary)
                            }
                            Text(record.text).font(.subheadline)
                                .textSelection(.enabled)
                        }
                        .padding(.vertical, 5)
                        .swipeActions {
                            Button(role: .destructive) {
                                _ = store.deleteVirtualAgentRecord(record.id, for: persona.id, identityID: identity.id)
                            } label: {
                                Label("删除", systemImage: "trash")
                            }
                        }
                    }
                }
            }
            Section {
                Text("小智能体只生成虚构角色的建议与观察，不会自行发送短信、创建真实日历事件或读取外部应用。")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
        .navigationTitle("TA 的智能体")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("返回桌面") { if let closeApp { closeApp() } else { dismiss() } }
            }
        }
        .accessibilityIdentifier("vphone-agents-screen")
    }

    private func run(_ tool: VirtualAgentTool) async {
        activeTool = tool
        error = nil
        defer { activeTool = nil }
        do { try await store.runVirtualAgent(tool, owner: persona, identity: identity) }
        catch { self.error = error.localizedDescription }
    }
}


// MARK: - TA 的手机：群聊入口，直接进入已有群聊而不是空按钮

private struct VirtualPhoneGroupsScreen: View {
    let store: ChatStore
    let persona: Persona

    @Environment(\.dismiss) private var dismiss
    @Environment(\.virtualPhoneCloseApp) private var closeApp

    private var groups: [GroupConversation] {
        store.visibleGroupConversations.filter { $0.personaIDs.contains(persona.id) }
    }

    var body: some View {
        List {
            if groups.isEmpty {
                ContentUnavailableView("TA 暂无群聊", systemImage: "person.3",
                    description: Text("可到「信息」页面创建包含这位角色的 AI 群聊。"))
            } else {
                ForEach(groups) { group in
                    NavigationLink {
                        GroupChatScreen(store: store, id: group.id)
                    } label: {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(group.title).font(.headline)
                            Text(group.previewText)
                                .font(.subheadline).foregroundStyle(.secondary)
                                .lineLimit(2)
                        }
                    }
                }
            }
        }
        .navigationTitle("TA 的群聊")
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("返回桌面") { if let closeApp { closeApp() } else { dismiss() } }
            }
        }
        .accessibilityIdentifier("vphone-groups-screen")
    }
}


// MARK: - TA 的手机：私有 AI 问答（独立于主聊天，不污染主会话）

private struct VirtualPhoneAIScreen: View {
    let store: ChatStore
    let persona: Persona
    let identity: Identity

    @Environment(\.dismiss) private var dismiss
    @Environment(\.virtualPhoneCloseApp) private var closeApp
    @State private var input = ""
    @State private var isSending = false
    @State private var error: String?
    @State private var generationTask: Task<Void, Never>?

    private var exchanges: [VirtualPhoneAIExchange] {
        store.virtualPhoneBox(for: persona.id, identityID: identity.id).aiExchanges ?? []
    }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 16) {
                    if exchanges.isEmpty {
                        ContentUnavailableView("还没有 AI 对话", systemImage: "brain.head.profile",
                            description: Text("这是 \(persona.name) 手机中的私人 AI 助手，使用当前角色可用的模型回答 TA 的问题。"))
                            .padding(.top, 50)
                    }
                    ForEach(exchanges) { exchange in
                        VStack(alignment: .leading, spacing: 10) {
                            HStack {
                                Spacer(minLength: 32)
                                Text(exchange.question)
                                    .padding(12)
                                    .background(Color.teal.opacity(0.14), in: RoundedRectangle(cornerRadius: 15))
                                    .textSelection(.enabled)
                            }
                            Text(exchange.answer)
                                .font(.body)
                                .textSelection(.enabled)
                                .padding(12)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(Color(uiColor: .secondarySystemGroupedBackground),
                                            in: RoundedRectangle(cornerRadius: 15))
                            HStack {
                                Text(exchange.createdAt, format: .dateTime.month().day().hour().minute())
                                    .font(.caption2).foregroundStyle(.secondary)
                                Spacer()
                                Button(role: .destructive) {
                                    if !store.deleteVirtualPhoneAIExchange(exchange.id, for: persona.id,
                                                                           identityID: identity.id) {
                                        error = "删除失败，请重试。"
                                    }
                                } label: {
                                    Label("删除对话", systemImage: "trash")
                                        .font(.caption)
                                }
                            }
                        }
                        .id(exchange.id)
                    }
                    if isSending {
                        HStack(spacing: 8) {
                            ProgressView()
                            Text("AI 正在回答…").foregroundStyle(.secondary)
                        }
                        .id("generating")
                    }
                    if let error {
                        Text(error).foregroundStyle(.red)
                            .font(.footnote).accessibilityIdentifier("vphone-ai-error")
                    }
                }
                .padding(16)
            }
            .background(Color(uiColor: .systemGroupedBackground))
            .onChange(of: exchanges.count) { _, _ in
                if let last = exchanges.last { withAnimation { proxy.scrollTo(last.id, anchor: .bottom) } }
            }
        }
        .safeAreaInset(edge: .bottom) {
            HStack(alignment: .bottom, spacing: 10) {
                TextField("向 TA 的 AI 提问", text: $input, axis: .vertical)
                    .lineLimit(1...4)
                    .textFieldStyle(.roundedBorder)
                    .accessibilityIdentifier("vphone-ai-question")
                Button("发送") { send() }
                    .buttonStyle(.borderedProminent)
                    .disabled(isSending || input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                              || input.count > 800)
                    .accessibilityIdentifier("vphone-ai-send")
            }
            .padding(12)
            .background(.regularMaterial)
        }
        .navigationTitle("TA 的 AI")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("返回桌面") { if let closeApp { closeApp() } else { dismiss() } }
            }
        }
        .onDisappear {
            generationTask?.cancel()
            generationTask = nil
        }
        .accessibilityIdentifier("vphone-ai-screen")
    }

    private func send() {
        let question = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !isSending, !question.isEmpty, question.count <= 800 else { return }
        isSending = true
        error = nil
        generationTask = Task {
            defer {
                isSending = false
                generationTask = nil
            }
            do {
                try await store.askVirtualPhoneAI(question, owner: persona, identity: identity)
                input = ""
            } catch {
                if !Task.isCancelled { self.error = error.localizedDescription }
            }
        }
    }
}

// MARK: - TA 的手机：心愿清单

private struct VirtualPhoneWishlistScreen: View {
    let store: ChatStore
    let persona: Persona
    let identity: Identity

    @Environment(\.dismiss) private var dismiss
    @Environment(\.virtualPhoneCloseApp) private var closeApp
    @State private var isAdding = false
    @State private var title = ""
    @State private var note = ""
    @State private var isGenerating = false
    @State private var generationTask: Task<Void, Never>?
    @State private var error: String?

    private var wishes: [VirtualWishItem] {
        store.virtualPhoneBox(for: persona.id, identityID: identity.id).wishes ?? []
    }

    var body: some View {
        List {
            Section {
                Button {
                    isAdding.toggle()
                } label: {
                    Label(isAdding ? "收起编辑" : "添加心愿", systemImage: "plus.circle.fill")
                }
                .accessibilityIdentifier("vphone-wish-add")
                if isAdding {
                    TextField("想实现什么？", text: $title)
                        .accessibilityIdentifier("vphone-wish-title")
                    TextField("备注（可选）", text: $note, axis: .vertical)
                        .lineLimit(2...4)
                        .accessibilityIdentifier("vphone-wish-note")
                    Button("保存心愿") { save() }
                        .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                  || title.count > 80)
                        .accessibilityIdentifier("vphone-wish-save")
                }
                Button {
                    generate()
                } label: {
                    if isGenerating {
                        HStack { ProgressView(); Text("正在构思心愿…") }
                    } else {
                        Label("根据角色经历构思一项心愿", systemImage: "sparkles")
                    }
                }
                .disabled(isGenerating)
                .accessibilityIdentifier("vphone-wish-generate")
            } footer: {
                Text("心愿可手动创建，或根据角色设定、已知记忆和对话生成建议；不会自动购买或执行。")
            }

            if let error {
                Section { Text(error).foregroundStyle(.red).accessibilityIdentifier("vphone-wish-error") }
            }

            if wishes.isEmpty {
                ContentUnavailableView("心愿清单是空的", systemImage: "star.circle",
                    description: Text("为 \(persona.name) 记录 TA 想做的事。"))
                    .listRowBackground(Color.clear)
            } else {
                Section("待实现") {
                    ForEach(wishes.filter { !$0.isFulfilled }) { wish in
                        wishRow(wish)
                    }
                }
                if wishes.contains(where: { $0.isFulfilled }) {
                    Section("已实现") {
                        ForEach(wishes.filter(\.isFulfilled)) { wish in
                            wishRow(wish)
                        }
                    }
                }
            }
        }
        .navigationTitle("心愿清单")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("返回桌面") { if let closeApp { closeApp() } else { dismiss() } }
            }
        }
        .onDisappear {
            generationTask?.cancel()
            generationTask = nil
        }
        .accessibilityIdentifier("vphone-wishlist-screen")
    }

    private func wishRow(_ wish: VirtualWishItem) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Button {
                guard store.setVirtualWishFulfilled(wish.id, fulfilled: !wish.isFulfilled,
                                                    for: persona.id, identityID: identity.id) else {
                    error = "更新心愿状态失败。"
                    return
                }
            } label: {
                Image(systemName: wish.isFulfilled ? "checkmark.circle.fill" : "circle")
                    .font(.title2).foregroundStyle(wish.isFulfilled ? Color.green : Color.secondary)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(wish.isFulfilled ? "标记为未实现" : "标记为已实现")
            VStack(alignment: .leading, spacing: 5) {
                Text(wish.title)
                    .font(.body.weight(.medium))
                    .strikethrough(wish.isFulfilled)
                if !wish.note.isEmpty {
                    Text(wish.note).font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                if wish.isGenerated {
                    Label("AI 建议", systemImage: "sparkles")
                        .font(.caption2).foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.vertical, 5)
        .swipeActions {
            Button("删除", role: .destructive) {
                if !store.deleteVirtualWish(wish.id, for: persona.id, identityID: identity.id) {
                    error = "删除心愿失败。"
                }
            }
        }
    }

    private func save() {
        guard store.addVirtualWish(title: title, note: note, for: persona.id,
                                   identityID: identity.id) else {
            error = "保存失败：请填写不超过 80 字且未重复的心愿。"
            return
        }
        title = ""
        note = ""
        isAdding = false
        error = nil
    }

    private func generate() {
        guard !isGenerating else { return }
        isGenerating = true
        error = nil
        generationTask = Task {
            defer {
                isGenerating = false
                generationTask = nil
            }
            do {
                try await store.generateVirtualWish(owner: persona, identity: identity)
            } catch {
                if !Task.isCancelled { self.error = error.localizedDescription }
            }
        }
    }
}
