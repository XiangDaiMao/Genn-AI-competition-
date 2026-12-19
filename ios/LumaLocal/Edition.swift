import Foundation

/// 版本（edition）开关，对齐 Android 竞赛版 `domain/Edition.kt`。
///
/// - 标准版（未定义 `COMPETITION_EDITION`）：原版恋爱陪伴定位，行为与界面保持不变；
/// - 竞赛版（`COMPETITION_EDITION` 编译条件，由 `LumaLocalCompetition` target 注入）：
///   定位为「面向移动终端的隐私保护型端云协同多模型智能体平台」。
///
/// 与 Android 一致：竞赛版只隐藏非核心功能的**入口**，对应页面、路由与数据全部保留，不做删除。
/// 入口处一律读取本对象的开关，不要在各页面里散落 `#if COMPETITION_EDITION`。
enum Edition {

    /// 是否为挑战杯竞赛版。由 target 的 `SWIFT_ACTIVE_COMPILATION_CONDITIONS` 注入。
    static var isCompetition: Bool {
        #if COMPETITION_EDITION
        return true
        #else
        return false
        #endif
    }

    /// 恋爱陪伴类功能的入口是否显示（原版显示，竞赛版隐藏）。
    static var companionFeatures: Bool { !isCompetition }

    /// 朋友圈：底部第三个 Tab 及其二级页入口。
    static var momentsEnabled: Bool { companionFeatures }

    /// 角色虚拟手机（「TA 的手机」）。
    static var virtualPhoneEnabled: Bool { companionFeatures }

    /// 悄悄话。
    static var whispersEnabled: Bool { companionFeatures }

    /// 首页占卜入口。
    static var divinationEnabled: Bool { companionFeatures }

    /// 多角色 AI 群聊。
    static var groupChatEnabled: Bool { companionFeatures }

    /// 世界观（含二维码导入）。长期记忆不受此开关影响，两版均保留。
    static var storyWorldsEnabled: Bool { companionFeatures }

    /// AI 主动来电 / 定时来电。
    static var incomingCallsEnabled: Bool { companionFeatures }

    /// 会员中心入口。
    static var membershipEnabled: Bool { companionFeatures }

    /// 思维连接（引导念头 + 默认轮数 + 生效横幅）。
    static var thoughtLinkEnabled: Bool { companionFeatures }

    /// 续火花互动。
    static var sparkEnabled: Bool { companionFeatures }

    /// 消息里的位置卡片。
    static var locationCardEnabled: Bool { companionFeatures }

    /// 陪伴向内置预设（沉浸式角色扮演、温柔陪伴）的播种。
    static var companionPresetsEnabled: Bool { companionFeatures }

    /// 内置默认助手的显示名（无自定义角色的会话、首页角色筛选等）。
    static var assistantName: String { isCompetition ? "Genn AI" : "Luma" }

    /// 内置默认助手的补充设定。
    static var assistantInstructions: String {
        isCompetition
            ? "你是 Genn AI，一位通用型 AI 助手，可能运行在用户设备上，也可能通过应用选择的云端模型运行。回答准确、简洁、友好；不确定时如实说明，不要猜测。按用户当前使用的语言回复。"
            : "你是 Luma，一位准确、友好、简洁的助手。按用户当前使用的语言回复。"
    }

    /// 底部「角色」Tab 的标题（对齐 Android 竞赛版 `nav_roles` 覆盖文案：智能体）。
    static var rolesTabTitle: String { isCompetition ? "智能体" : "角色" }
}
