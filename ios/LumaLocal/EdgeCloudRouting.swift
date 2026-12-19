import Foundation

// MARK: - 端云协同路由与隐私脱敏（对齐 Android 竞赛版 EdgeCloudRouter / PrivacyGuard / RouteEvidence / CompetitionDemo）

/// 手动切换模式；`auto` 之外都是用户显式偏好，仍受可用性与隐私约束。
enum RouteMode: String, Codable, CaseIterable, Identifiable, Sendable {
    case auto = "AUTO"
    case localPreferred = "LOCAL_PREFERRED"
    case cloudPreferred = "CLOUD_PREFERRED"
    case localOnly = "LOCAL_ONLY"
    case cloudOnly = "CLOUD_ONLY"

    var id: Self { self }

    var title: String {
        switch self {
        case .auto: "自动"
        case .localPreferred: "优先本地"
        case .cloudPreferred: "优先云端"
        case .localOnly: "仅本地"
        case .cloudOnly: "仅云端"
        }
    }
}

/// 隐私策略。无论哪种策略，只要内容出网且检出敏感信息，都会先脱敏；
/// 差别在于是否允许出网、是否需要用户本次授权。
enum PrivacyPolicy: String, Codable, CaseIterable, Identifiable, Sendable {
    case localFirst = "LOCAL_FIRST"
    case redact = "REDACT"
    case ask = "ASK"
    case localOnly = "LOCAL_ONLY"

    var id: Self { self }

    var title: String {
        switch self {
        case .localFirst: "本地优先"
        case .redact: "上传前脱敏"
        case .ask: "每次询问"
        case .localOnly: "禁止外传"
        }
    }

    var summary: String {
        switch self {
        case .localFirst: "检出敏感信息且本地可用时走本地；无本地模型时脱敏后上云。"
        case .redact: "不改变路由，出云前将敏感片段替换为占位符，回复在本地还原。"
        case .ask: "检出敏感信息且准备出云时拦截提示，不会静默上传。"
        case .localOnly: "检出敏感信息时绝不使用云端；无本地模型则拒绝生成。"
        }
    }
}

enum NetworkQuality: String, Codable, Sendable {
    case offline = "OFFLINE"
    case poor = "POOR"
    case good = "GOOD"
    case unknown = "UNKNOWN"
}

enum RouteTarget: String, Codable, Sendable {
    case local = "LOCAL"
    case cloud = "CLOUD"
    case blocked = "BLOCKED"

    var title: String {
        switch self {
        case .local: "本地"
        case .cloud: "云端"
        case .blocked: "已拦截"
        }
    }
}

/// 路由原因码：用于展示与复现「为什么走了这一端」。
enum RouteReason: String, Codable, Sendable {
    case bothUnavailable = "BOTH_UNAVAILABLE"
    case localNotReady = "LOCAL_NOT_READY"
    case lowMemory = "LOW_MEMORY"
    case cloudNotConfigured = "CLOUD_NOT_CONFIGURED"
    case modeLocalOnly = "MODE_LOCAL_ONLY"
    case modeCloudOnly = "MODE_CLOUD_ONLY"
    case modeUnavailable = "MODE_UNAVAILABLE"
    case privacyForbidsCloud = "PRIVACY_FORBIDS_CLOUD"
    case privacyLocalFirst = "PRIVACY_LOCAL_FIRST"
    case privacyNeedsApproval = "PRIVACY_NEEDS_APPROVAL"
    case networkOffline = "NETWORK_OFFLINE"
    case networkPoor = "NETWORK_POOR"
    case userRequestedLocal = "USER_REQUESTED_LOCAL"
    case userRequestedCloud = "USER_REQUESTED_CLOUD"
    case taskSimple = "TASK_SIMPLE"
    case taskComplex = "TASK_COMPLEX"
    case costSensitive = "COST_SENSITIVE"
    case modePreference = "MODE_PREFERENCE"
    case defaultCloud = "DEFAULT_CLOUD"

    var title: String {
        switch self {
        case .bothUnavailable: "本地与云端均不可用"
        case .localNotReady: "本地模型未就绪"
        case .lowMemory: "可用内存不足以加载本地模型"
        case .cloudNotConfigured: "未配置云端模型"
        case .modeLocalOnly: "用户选择仅本地"
        case .modeCloudOnly: "用户选择仅云端"
        case .modeUnavailable: "用户选择的一端不可用"
        case .privacyForbidsCloud: "含敏感信息且策略为禁止外传"
        case .privacyLocalFirst: "含敏感信息，本地优先"
        case .privacyNeedsApproval: "含敏感信息，需用户授权后才能上云"
        case .networkOffline: "网络不可用"
        case .networkPoor: "网络较差"
        case .userRequestedLocal: "用户指定本地"
        case .userRequestedCloud: "用户指定云端"
        case .taskSimple: "任务简单，本地即可完成"
        case .taskComplex: "任务复杂度高，交给云端"
        case .costSensitive: "关注调用成本，优先本地"
        case .modePreference: "按手动偏好选择"
        case .defaultCloud: "两端均可用，默认云端以保证质量"
        }
    }
}

/// 一次请求的任务画像。
struct TaskProfile: Equatable, Sendable {
    var input: String
    var needsTools: Bool = false
    var userRequestedLocal: Bool = false
    var userRequestedCloud: Bool = false

    /// 0–100 的启发式复杂度。
    var complexity: Int {
        EdgeCloudRouter.estimateComplexity(input: input, needsTools: needsTools)
    }
}

/// 决策时的设备与网络环境快照。
struct RouteEnvironment: Equatable, Sendable {
    var network: NetworkQuality
    /// 系统当前可用内存（MB）。
    var availableMemoryMb: Int64
    /// 本地模型文件大小（MB）；0 表示没有本地模型。
    var localModelMb: Int64
    var localModelReady: Bool
    var cloudReady: Bool
    var costSensitive: Bool = false

    /// 加载本地模型所需的可用内存：权重 + 1/4 上下文缓冲 + 512 MB 余量。
    var requiredMemoryMb: Int64 { localModelMb + localModelMb / 4 + 512 }

    var hasMemoryForLocal: Bool { localModelMb > 0 && availableMemoryMb >= requiredMemoryMb }
    var localAvailable: Bool { localModelReady && hasMemoryForLocal }
}

struct RouteDecision: Equatable, Sendable {
    var target: RouteTarget
    var reasons: [RouteReason]
    var redactBeforeUpload: Bool
    var needsUserApproval: Bool
    var allowFallback: Bool

    var useCloud: Bool { target == .cloud }
    var isBlocked: Bool { target == .blocked }

    static func blocked(_ reasons: RouteReason...) -> RouteDecision {
        RouteDecision(
            target: .blocked,
            reasons: reasons,
            redactBeforeUpload: false,
            needsUserApproval: false,
            allowFallback: false
        )
    }
}

/// 端云协同路由器（纯 Swift Foundation，无平台 UI 依赖）。
enum EdgeCloudRouter {
    static let complexitySimpleBelow = 25
    static let complexityComplexAbove = 60

    private static let complexityMarkers = [
        "代码", "函数", "算法", "报错", "调试", "证明", "推导", "对比", "分析", "综述", "论文", "统计", "优化", "实现", "review", "debug"
    ]
    private static let depthMarkers = ["仔细", "深入", "详细", "一步步", "逐", "step by step", "thorough"]

    /// 启发式复杂度：输入长度 0–40，长文档 +15，需要工具 +25，领域关键词每个 +3（最多 +15），要求深入 +5。
    static func estimateComplexity(input: String, needsTools: Bool) -> Int {
        let lower = input.lowercased()
        var score = min(40, input.count / 50)
        if input.count >= 6_000 { score += 15 }
        if needsTools { score += 25 }
        let markerHits = complexityMarkers.filter { lower.contains($0) }.count
        score += min(5, markerHits) * 3
        if depthMarkers.contains(where: { lower.contains($0) }) { score += 5 }
        return max(0, min(100, score))
    }

    static func decide(
        task: TaskProfile,
        env: RouteEnvironment,
        mode: RouteMode,
        policy: PrivacyPolicy,
        scan: SensitiveInfoScan,
        fallbackEnabled: Bool = true
    ) -> RouteDecision {
        let localOk = env.localAvailable
        let cloudOk = env.cloudReady
        let sensitive = scan.hasSensitive
        let forbidden = sensitive && policy == .localOnly

        let localReason: () -> RouteReason = {
            (env.localModelMb > 0 && env.localModelReady && !env.hasMemoryForLocal)
                ? .lowMemory
                : .localNotReady
        }

        // 1. 可用性
        if !localOk && !cloudOk {
            return .blocked(localReason(), .cloudNotConfigured, .bothUnavailable)
        }

        // 2. 手动硬约束
        switch mode {
        case .localOnly:
            guard localOk else { return .blocked(.modeLocalOnly, localReason(), .modeUnavailable) }
            return RouteDecision(target: .local, reasons: [.modeLocalOnly], redactBeforeUpload: false, needsUserApproval: false, allowFallback: false)
        case .cloudOnly:
            if forbidden { return .blocked(.modeCloudOnly, .privacyForbidsCloud) }
            guard cloudOk else { return .blocked(.modeCloudOnly, .cloudNotConfigured, .modeUnavailable) }
            return cloud(reasons: [.modeCloudOnly], sensitive: sensitive, policy: policy, fallback: false)
        case .auto, .localPreferred, .cloudPreferred:
            break
        }

        // 3. 只有一端可用（上云需过隐私关与网络关）
        if !localOk {
            if forbidden { return .blocked(localReason(), .privacyForbidsCloud) }
            if env.network == .offline {
                return .blocked(localReason(), .networkOffline, .bothUnavailable)
            }
            var reasons = [localReason()]
            if env.network == .poor { reasons.append(.networkPoor) }
            return cloud(reasons: reasons, sensitive: sensitive, policy: policy, fallback: fallbackEnabled)
        }
        if !cloudOk {
            return RouteDecision(target: .local, reasons: [.cloudNotConfigured], redactBeforeUpload: false, needsUserApproval: false, allowFallback: false)
        }

        // 以下两端均可用
        if sensitive && policy == .localFirst {
            return RouteDecision(target: .local, reasons: [.privacyLocalFirst], redactBeforeUpload: false, needsUserApproval: false, allowFallback: false)
        }
        switch env.network {
        case .offline:
            return RouteDecision(target: .local, reasons: [.networkOffline], redactBeforeUpload: false, needsUserApproval: false, allowFallback: false)
        case .poor:
            return RouteDecision(target: .local, reasons: [.networkPoor], redactBeforeUpload: false, needsUserApproval: false, allowFallback: fallbackEnabled)
        case .good, .unknown:
            break
        }
        if task.userRequestedLocal {
            return RouteDecision(target: .local, reasons: [.userRequestedLocal], redactBeforeUpload: false, needsUserApproval: false, allowFallback: fallbackEnabled)
        }
        if task.userRequestedCloud {
            return cloud(reasons: [.userRequestedCloud], sensitive: sensitive, policy: policy, fallback: fallbackEnabled)
        }

        let complexity = task.complexity
        if complexity >= complexityComplexAbove {
            return cloud(reasons: [.taskComplex], sensitive: sensitive, policy: policy, fallback: fallbackEnabled)
        }
        if complexity < complexitySimpleBelow {
            return RouteDecision(target: .local, reasons: [.taskSimple], redactBeforeUpload: false, needsUserApproval: false, allowFallback: fallbackEnabled)
        }

        switch mode {
        case .localPreferred:
            return RouteDecision(target: .local, reasons: [.modePreference], redactBeforeUpload: false, needsUserApproval: false, allowFallback: fallbackEnabled)
        case .cloudPreferred:
            return cloud(reasons: [.modePreference], sensitive: sensitive, policy: policy, fallback: fallbackEnabled)
        case .auto, .localOnly, .cloudOnly:
            if env.costSensitive {
                return RouteDecision(target: .local, reasons: [.costSensitive], redactBeforeUpload: false, needsUserApproval: false, allowFallback: fallbackEnabled)
            }
            return cloud(reasons: [.defaultCloud], sensitive: sensitive, policy: policy, fallback: fallbackEnabled)
        }
    }

    private static func cloud(
        reasons: [RouteReason],
        sensitive: Bool,
        policy: PrivacyPolicy,
        fallback: Bool
    ) -> RouteDecision {
        RouteDecision(
            target: .cloud,
            reasons: reasons,
            redactBeforeUpload: sensitive,
            // 「每次询问」策略下不允许静默回退到云端。
            needsUserApproval: sensitive && policy == .ask,
            allowFallback: fallback && policy != .ask
        )
    }
}

// MARK: - 隐私脱敏与本地还原（复用 SensitiveInfoDetector 规则）

struct RedactionResult: Equatable, Sendable {
    var text: String
    /// 占位符 → 原文（仅在本地内存保存，用于回复还原，绝不外发或落盘）。
    var placeholders: [String: String]
    var kinds: [SensitiveInfoKind]

    var redactedCount: Int { placeholders.count }
}

struct RedactedBatch: Equatable, Sendable {
    var texts: [String]
    /// 占位符 → 原文（跨文本编号连续）。
    var placeholders: [String: String]
    var kinds: [SensitiveInfoKind]

    var redactedCount: Int { placeholders.count }
}

enum PrivacyGuard {
    static let placeholderPrefix = "["
    static let placeholderSuffix = "]"

    /// 扫描单段文本，复用 `SensitiveInfoDetector`。
    static func scan(_ text: String) -> SensitiveInfoScan {
        SensitiveInfoDetector.scan(text)
    }

    /// 合并扫描多段文本（用于路由决策前覆盖全部可能出云的上下文）。
    static func scanAll(_ texts: [String]) -> SensitiveInfoScan {
        var counts: [SensitiveInfoKind: Int] = [:]
        for text in texts {
            let s = scan(text)
            for (kind, count) in s.counts {
                counts[kind, default: 0] += count
            }
        }
        return SensitiveInfoScan(counts: counts)
    }

    /// 对单段文本执行整段占位符脱敏。
    static func redact(_ text: String) -> RedactionResult {
        let batch = redactAll([text])
        return RedactionResult(
            text: batch.texts[0],
            placeholders: batch.placeholders,
            kinds: batch.kinds
        )
    }

    /// 对一次请求的全部文本统一脱敏：占位符编号跨文本连续，可用同一个映射表还原整段回复。
    static func redactAll(_ texts: [String]) -> RedactedBatch {
        var counters: [SensitiveInfoKind: Int] = [:]
        var placeholders: [String: String] = [:]
        var seenKinds: Set<SensitiveInfoKind> = []
        var outputs: [String] = []
        outputs.reserveCapacity(texts.count)

        for text in texts {
            let hits = SensitiveInfoDetector.matches(in: text)
            if hits.isEmpty {
                outputs.append(text)
                continue
            }
            let ns = text as NSString
            let out = NSMutableString(capacity: ns.length)
            var cursor = 0
            for hit in hits {
                let n = counters[hit.kind, default: 0] + 1
                counters[hit.kind] = n
                seenKinds.insert(hit.kind)
                let placeholder = "\(placeholderPrefix)\(hit.kind.title)\(n)\(placeholderSuffix)"
                placeholders[placeholder] = hit.value
                if hit.range.location > cursor {
                    out.append(ns.substring(with: NSRange(location: cursor, length: hit.range.location - cursor)))
                }
                out.append(placeholder)
                cursor = hit.range.location + hit.range.length
            }
            if cursor < ns.length {
                out.append(ns.substring(with: NSRange(location: cursor, length: ns.length - cursor)))
            }
            outputs.append(out as String)
        }

        let orderedKinds = SensitiveInfoKind.allCases.filter { seenKinds.contains($0) }
        return RedactedBatch(texts: outputs, placeholders: placeholders, kinds: orderedKinds)
    }

    /// 把回复中的占位符还原为原文（仅本地展示前调用；先替换更长 key 避免 `[手机号1]` 截断 `[手机号10]`）。
    static func restore(_ response: String, placeholders: [String: String]) -> String {
        guard !placeholders.isEmpty, !response.isEmpty else { return response }
        var out = response
        for key in placeholders.keys.sorted(by: { $0.count > $1.count }) {
            if let value = placeholders[key] {
                out = out.replacingOccurrences(of: key, with: value)
            }
        }
        return out
    }
}

// MARK: - 竞赛版端云协同设置（Optional 持久化，兼容旧 chat.json）

struct EdgeCloudSettings: Codable, Equatable, Sendable {
    var enabled: Bool
    var mode: RouteMode
    var privacy: PrivacyPolicy
    var fallbackEnabled: Bool
    var costSensitive: Bool
    /// 智能体模式：云端走 OpenAI 兼容 function calling，可调用计算器 / 时间 / 会话检索。
    var agentMode: Bool
    /// 多智能体协作：起草 → 审核 → 修订。
    var multiAgent: Bool
    /// 记录每次生成指标（JSONL / 统计 / CSV 导出，不含对话原文）。
    var metricsEnabled: Bool
    /// 应用退到后台闲置 10 分钟后释放本地模型内存。
    var idleUnload: Bool
    /// 加载本地模型前做内存预检，并记录未正常结束的加载。
    var loadGuard: Bool

    static var defaultForEdition: EdgeCloudSettings {
        EdgeCloudSettings(
            enabled: Edition.isCompetition,
            mode: .auto,
            privacy: Edition.isCompetition ? .localFirst : .redact,
            fallbackEnabled: true,
            costSensitive: false,
            agentMode: false,
            multiAgent: false,
            metricsEnabled: Edition.isCompetition,
            idleUnload: true,
            loadGuard: true
        )
    }

    private enum CodingKeys: String, CodingKey {
        case enabled, mode, privacy, fallbackEnabled, costSensitive
        case agentMode, multiAgent, metricsEnabled, idleUnload, loadGuard
    }

    init(
        enabled: Bool,
        mode: RouteMode = .auto,
        privacy: PrivacyPolicy = .localFirst,
        fallbackEnabled: Bool = true,
        costSensitive: Bool = false,
        agentMode: Bool = false,
        multiAgent: Bool = false,
        metricsEnabled: Bool = Edition.isCompetition,
        idleUnload: Bool = true,
        loadGuard: Bool = true
    ) {
        self.enabled = enabled
        self.mode = mode
        self.privacy = privacy
        self.fallbackEnabled = fallbackEnabled
        self.costSensitive = costSensitive
        self.agentMode = agentMode
        self.multiAgent = multiAgent
        self.metricsEnabled = metricsEnabled
        self.idleUnload = idleUnload
        self.loadGuard = loadGuard
    }

    init(from decoder: Decoder) throws {
        let defaults = Self.defaultForEdition
        let container = try decoder.container(keyedBy: CodingKeys.self)
        enabled = (try? container.decode(Bool.self, forKey: .enabled)) ?? defaults.enabled
        mode = (try? container.decode(RouteMode.self, forKey: .mode)) ?? defaults.mode
        privacy = (try? container.decode(PrivacyPolicy.self, forKey: .privacy)) ?? defaults.privacy
        fallbackEnabled = (try? container.decode(Bool.self, forKey: .fallbackEnabled)) ?? defaults.fallbackEnabled
        costSensitive = (try? container.decode(Bool.self, forKey: .costSensitive)) ?? defaults.costSensitive
        agentMode = (try? container.decode(Bool.self, forKey: .agentMode)) ?? defaults.agentMode
        multiAgent = (try? container.decode(Bool.self, forKey: .multiAgent)) ?? defaults.multiAgent
        metricsEnabled = (try? container.decode(Bool.self, forKey: .metricsEnabled)) ?? defaults.metricsEnabled
        idleUnload = (try? container.decode(Bool.self, forKey: .idleUnload)) ?? defaults.idleUnload
        loadGuard = (try? container.decode(Bool.self, forKey: .loadGuard)) ?? defaults.loadGuard
    }
}

// MARK: - 路由凭证（仅含结构化枚举与计数，不含原文/密钥/映射，不落盘）

struct RouteEvidence: Equatable, Sendable {
    var planned: RouteTarget
    var plannedReasons: [RouteReason]
    var actual: RouteTarget
    var cloudRequested: Bool
    var cloudCharsSent: Int
    var sensitiveFound: Int
    var sensitiveRedacted: Int
    var fallbackUsed: Bool

    static func resolve(
        planned: RouteDecision,
        sensitiveFound: Int,
        cloudAttempted: Bool,
        cloudCharsSent: Int,
        sensitiveRedacted: Int,
        fallbackUsed: Bool
    ) -> RouteEvidence {
        let actual: RouteTarget
        if planned.isBlocked {
            actual = .blocked
        } else if cloudAttempted && fallbackUsed {
            actual = .local
        } else if cloudAttempted {
            actual = .cloud
        } else {
            actual = .local
        }
        return RouteEvidence(
            planned: planned.target,
            plannedReasons: planned.reasons,
            actual: actual,
            cloudRequested: cloudAttempted,
            cloudCharsSent: planned.isBlocked ? 0 : cloudCharsSent,
            sensitiveFound: sensitiveFound,
            sensitiveRedacted: sensitiveRedacted,
            fallbackUsed: fallbackUsed
        )
    }
}

// MARK: - 三场景演示（使用同一个 EdgeCloudRouter.decide，无副作用）

struct CompetitionDemoScenario: Identifiable, Equatable, Sendable {
    var id: String
    var title: String
    var subtitle: String
    var task: TaskProfile
    var env: RouteEnvironment
    var mode: RouteMode
    var policy: PrivacyPolicy
    /// 合成示例文本，仅用于演示敏感识别，不保存也不外发。
    var privacyText: String

    var scan: SensitiveInfoScan { PrivacyGuard.scan(privacyText) }
    var decision: RouteDecision {
        EdgeCloudRouter.decide(task: task, env: env, mode: mode, policy: policy, scan: scan)
    }
}

struct CompetitionDemoResult: Identifiable, Equatable, Sendable {
    var id: String { scenario.id }
    var scenario: CompetitionDemoScenario
    var decision: RouteDecision
    var sensitiveFound: Int
    var cloudEgress: Bool
}

enum CompetitionDemo {
    static let scenarios: [CompetitionDemoScenario] = [
        CompetitionDemoScenario(
            id: "offline-local",
            title: "离线本地",
            subtitle: "网络离线，本地模型已就绪",
            task: TaskProfile(input: "今天天气怎么样，给我一个简短的出行建议。"),
            env: RouteEnvironment(
                network: .offline,
                availableMemoryMb: 6_000,
                localModelMb: 500,
                localModelReady: true,
                cloudReady: true
            ),
            mode: .auto,
            policy: .localFirst,
            privacyText: "今天天气怎么样，给我一个简短的出行建议。"
        ),
        CompetitionDemoScenario(
            id: "cloud-online",
            title: "普通联网云端",
            subtitle: "网络良好，本地模型未就绪",
            task: TaskProfile(input: "帮我写一段 300 字的产品发布公告。"),
            env: RouteEnvironment(
                network: .good,
                availableMemoryMb: 6_000,
                localModelMb: 0,
                localModelReady: false,
                cloudReady: true
            ),
            mode: .auto,
            policy: .localFirst,
            privacyText: "帮我写一段 300 字的产品发布公告。"
        ),
        CompetitionDemoScenario(
            id: "blocked-sensitive-offline",
            title: "敏感离线拦截",
            subtitle: "含手机号、网络离线、本地模型未就绪",
            task: TaskProfile(input: "帮我给 13800138000 发一条提醒短信。"),
            env: RouteEnvironment(
                network: .offline,
                availableMemoryMb: 6_000,
                localModelMb: 0,
                localModelReady: false,
                cloudReady: true
            ),
            mode: .auto,
            policy: .localFirst,
            privacyText: "帮我给 13800138000 发一条提醒短信。"
        )
    ]

    static func run() -> [CompetitionDemoResult] {
        scenarios.map { scenario in
            let decision = scenario.decision
            return CompetitionDemoResult(
                scenario: scenario,
                decision: decision,
                sensitiveFound: scenario.scan.total,
                cloudEgress: decision.useCloud
            )
        }
    }
}
