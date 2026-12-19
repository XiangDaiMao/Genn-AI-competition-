import Foundation

// MARK: - 实验指标与对照实验（对齐 Android `experiment/GenerationMetrics.kt` 与 `ExperimentStore.kt`）

/// 一次生成的路由与配置元信息（不含任何对话原文）。
struct GenerationMeta: Equatable, Sendable {
    var target: String
    var reasons: [String]
    var mode: String
    var privacyPolicy: String
    var model: String
    var provider: String
    var complexity: Int
    var inputChars: Int
    var sensitiveFound: Int
    /// `none` / `cloud_tools` / `crew`。
    var agent: String = "none"
    var taskId: String? = nil
    var arm: String? = nil
    /// 每百万 Token 的估算单价（元），未配置时为 nil。
    var priceInCnyPerMTok: Double? = nil
    var priceOutCnyPerMTok: Double? = nil
}

/// 一次生成的完整指标记录，序列化为 JSONL 的一行（字段名对齐 Android）。
struct GenerationRecord: Codable, Identifiable, Equatable, Sendable {
    var id: String
    var startedAtEpochMs: Int64
    var target: String
    var reasons: [String]
    var mode: String
    var privacyPolicy: String
    var model: String
    var provider: String
    var complexity: Int
    var firstTokenMs: Int64?
    var totalMs: Int64
    var inputChars: Int
    var outputChars: Int
    var estimatedInputTokens: Int
    var estimatedOutputTokens: Int
    var tokensPerSecond: Double?
    var peakPssKb: Int64?
    var cloudCharsSent: Int
    var sensitiveFound: Int
    var sensitiveRedacted: Int
    var toolCalls: Int
    var toolFailures: Int
    var fallbackUsed: Bool
    var success: Bool
    var passed: Bool
    var error: String?
    var estimatedCostCny: Double?
    var agent: String
    var taskId: String?
    var arm: String?

    private enum CodingKeys: String, CodingKey {
        case id, startedAt, target, reasons, mode, privacyPolicy, model, provider, complexity
        case firstTokenMs, totalMs, inputChars, outputChars
        case estIn, estOut, tps, peakPssKb, cloudChars
        case sensitive, redacted, toolCalls, toolFailures
        case fallback, success, passed, error, cost, agent, taskId, arm
    }

    init(
        id: String,
        startedAtEpochMs: Int64,
        target: String,
        reasons: [String],
        mode: String,
        privacyPolicy: String,
        model: String,
        provider: String,
        complexity: Int,
        firstTokenMs: Int64?,
        totalMs: Int64,
        inputChars: Int,
        outputChars: Int,
        estimatedInputTokens: Int,
        estimatedOutputTokens: Int,
        tokensPerSecond: Double?,
        peakPssKb: Int64?,
        cloudCharsSent: Int,
        sensitiveFound: Int,
        sensitiveRedacted: Int,
        toolCalls: Int,
        toolFailures: Int,
        fallbackUsed: Bool,
        success: Bool,
        passed: Bool,
        error: String?,
        estimatedCostCny: Double?,
        agent: String,
        taskId: String?,
        arm: String?
    ) {
        self.id = id
        self.startedAtEpochMs = startedAtEpochMs
        self.target = target
        self.reasons = reasons
        self.mode = mode
        self.privacyPolicy = privacyPolicy
        self.model = model
        self.provider = provider
        self.complexity = complexity
        self.firstTokenMs = firstTokenMs
        self.totalMs = totalMs
        self.inputChars = inputChars
        self.outputChars = outputChars
        self.estimatedInputTokens = estimatedInputTokens
        self.estimatedOutputTokens = estimatedOutputTokens
        self.tokensPerSecond = tokensPerSecond
        self.peakPssKb = peakPssKb
        self.cloudCharsSent = cloudCharsSent
        self.sensitiveFound = sensitiveFound
        self.sensitiveRedacted = sensitiveRedacted
        self.toolCalls = toolCalls
        self.toolFailures = toolFailures
        self.fallbackUsed = fallbackUsed
        self.success = success
        self.passed = passed
        self.error = error
        self.estimatedCostCny = estimatedCostCny
        self.agent = agent
        self.taskId = taskId
        self.arm = arm
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        startedAtEpochMs = try c.decodeIfPresent(Int64.self, forKey: .startedAt) ?? 0
        target = try c.decode(String.self, forKey: .target)
        reasons = try c.decodeIfPresent([String].self, forKey: .reasons) ?? []
        mode = try c.decode(String.self, forKey: .mode)
        privacyPolicy = try c.decode(String.self, forKey: .privacyPolicy)
        model = try c.decodeIfPresent(String.self, forKey: .model) ?? ""
        provider = try c.decodeIfPresent(String.self, forKey: .provider) ?? ""
        complexity = try c.decodeIfPresent(Int.self, forKey: .complexity) ?? 0
        firstTokenMs = try c.decodeIfPresent(Int64.self, forKey: .firstTokenMs)
        totalMs = try c.decodeIfPresent(Int64.self, forKey: .totalMs) ?? 0
        inputChars = try c.decodeIfPresent(Int.self, forKey: .inputChars) ?? 0
        outputChars = try c.decodeIfPresent(Int.self, forKey: .outputChars) ?? 0
        estimatedInputTokens = try c.decodeIfPresent(Int.self, forKey: .estIn) ?? 0
        estimatedOutputTokens = try c.decodeIfPresent(Int.self, forKey: .estOut) ?? 0
        tokensPerSecond = try c.decodeIfPresent(Double.self, forKey: .tps)
        peakPssKb = try c.decodeIfPresent(Int64.self, forKey: .peakPssKb)
        cloudCharsSent = try c.decodeIfPresent(Int.self, forKey: .cloudChars) ?? 0
        sensitiveFound = try c.decodeIfPresent(Int.self, forKey: .sensitive) ?? 0
        sensitiveRedacted = try c.decodeIfPresent(Int.self, forKey: .redacted) ?? 0
        toolCalls = try c.decodeIfPresent(Int.self, forKey: .toolCalls) ?? 0
        toolFailures = try c.decodeIfPresent(Int.self, forKey: .toolFailures) ?? 0
        fallbackUsed = try c.decodeIfPresent(Bool.self, forKey: .fallback) ?? false
        success = try c.decodeIfPresent(Bool.self, forKey: .success) ?? false
        passed = try c.decodeIfPresent(Bool.self, forKey: .passed) ?? false
        error = try c.decodeIfPresent(String.self, forKey: .error)
        estimatedCostCny = try c.decodeIfPresent(Double.self, forKey: .cost)
        agent = try c.decodeIfPresent(String.self, forKey: .agent) ?? "none"
        taskId = try c.decodeIfPresent(String.self, forKey: .taskId)
        arm = try c.decodeIfPresent(String.self, forKey: .arm)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(startedAtEpochMs, forKey: .startedAt)
        try c.encode(target, forKey: .target)
        try c.encode(reasons, forKey: .reasons)
        try c.encode(mode, forKey: .mode)
        try c.encode(privacyPolicy, forKey: .privacyPolicy)
        try c.encode(model, forKey: .model)
        try c.encode(provider, forKey: .provider)
        try c.encode(complexity, forKey: .complexity)
        try c.encodeIfPresent(firstTokenMs, forKey: .firstTokenMs)
        try c.encode(totalMs, forKey: .totalMs)
        try c.encode(inputChars, forKey: .inputChars)
        try c.encode(outputChars, forKey: .outputChars)
        try c.encode(estimatedInputTokens, forKey: .estIn)
        try c.encode(estimatedOutputTokens, forKey: .estOut)
        try c.encodeIfPresent(tokensPerSecond, forKey: .tps)
        try c.encodeIfPresent(peakPssKb, forKey: .peakPssKb)
        try c.encode(cloudCharsSent, forKey: .cloudChars)
        try c.encode(sensitiveFound, forKey: .sensitive)
        try c.encode(sensitiveRedacted, forKey: .redacted)
        try c.encode(toolCalls, forKey: .toolCalls)
        try c.encode(toolFailures, forKey: .toolFailures)
        try c.encode(fallbackUsed, forKey: .fallback)
        try c.encode(success, forKey: .success)
        try c.encode(passed, forKey: .passed)
        try c.encodeIfPresent(error, forKey: .error)
        try c.encodeIfPresent(estimatedCostCny, forKey: .cost)
        try c.encode(agent, forKey: .agent)
        try c.encodeIfPresent(taskId, forKey: .taskId)
        try c.encodeIfPresent(arm, forKey: .arm)
    }

    func encodeLine() -> String? {
        guard let data = try? JSONEncoder().encode(self) else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func decodeLine(_ line: String) -> GenerationRecord? {
        guard let data = line.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(GenerationRecord.self, from: data)
    }
}

/// 跟踪一次生成的时间、输出量与内存峰值；时钟与内存采样可注入以便单测。
final class GenerationTrace: @unchecked Sendable {
    let meta: GenerationMeta
    private let lock = NSLock()
    private let clock: () -> Int64
    private let memoryKb: () -> Int64?
    private let startedAt: Int64
    private var lastTextAt: Int64
    private var firstTokenAt: Int64?
    private var peakKb: Int64 = 0

    private var _outputChars = 0
    private var _toolCalls = 0
    private var _toolFailures = 0
    private var _fallbackUsed = false
    private var _cloudCharsSent = 0
    private var _sensitiveRedacted = 0

    var outputChars: Int { lock.lock(); defer { lock.unlock() }; return _outputChars }
    var toolCalls: Int { lock.lock(); defer { lock.unlock() }; return _toolCalls }
    var toolFailures: Int { lock.lock(); defer { lock.unlock() }; return _toolFailures }
    var fallbackUsed: Bool {
        get { lock.lock(); defer { lock.unlock() }; return _fallbackUsed }
        set { lock.lock(); _fallbackUsed = newValue; lock.unlock() }
    }
    var cloudCharsSent: Int {
        get { lock.lock(); defer { lock.unlock() }; return _cloudCharsSent }
        set { lock.lock(); _cloudCharsSent = newValue; lock.unlock() }
    }
    var sensitiveRedacted: Int {
        get { lock.lock(); defer { lock.unlock() }; return _sensitiveRedacted }
        set { lock.lock(); _sensitiveRedacted = newValue; lock.unlock() }
    }

    init(
        meta: GenerationMeta,
        clock: @escaping () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1_000) },
        memoryKb: @escaping () -> Int64? = { nil }
    ) {
        self.meta = meta
        self.clock = clock
        self.memoryKb = memoryKb
        let now = clock()
        self.startedAt = now
        self.lastTextAt = now
    }

    func onText(_ delta: String) {
        guard !delta.isEmpty else { return }
        lock.lock(); defer { lock.unlock() }
        let now = clock()
        if firstTokenAt == nil { firstTokenAt = now }
        lastTextAt = now
        _outputChars += delta.count
        if let value = memoryKb(), value > peakKb { peakKb = value }
    }

    func onTool(ok: Bool) {
        lock.lock(); defer { lock.unlock() }
        _toolCalls += 1
        if !ok { _toolFailures += 1 }
        if let value = memoryKb(), value > peakKb { peakKb = value }
    }

    func sampleMemory() {
        lock.lock(); defer { lock.unlock() }
        if let value = memoryKb(), value > peakKb { peakKb = value }
    }

    var firstTokenLatencyMs: Int64? {
        lock.lock(); defer { lock.unlock() }
        return firstTokenAt.map { $0 - startedAt }
    }

    func finish(
        success: Bool,
        error: String? = nil,
        output: String = "",
        input: String = "",
        requiredAny: [String] = [],
        targetOverride: String? = nil
    ) -> GenerationRecord {
        lock.lock()
        let first = firstTokenAt
        let last = lastTextAt
        let outChars = _outputChars
        let tCalls = _toolCalls
        let tFails = _toolFailures
        let fUsed = _fallbackUsed
        let cChars = _cloudCharsSent
        let sRedacted = _sensitiveRedacted
        let pKb = peakKb
        let now = clock()
        lock.unlock()

        let estOut = LocalTokenEstimator.estimateTokens(for: output)
        let streamMs: Int64
        if let first, last > first {
            streamMs = last - first
        } else {
            streamMs = 0
        }
        let tps: Double? = (first != nil && streamMs > 0 && estOut >= 2)
            ? Double(estOut) * 1_000.0 / Double(streamMs)
            : nil
        let estIn = LocalTokenEstimator.estimateTokens(for: input)
        let finalTarget = targetOverride ?? meta.target
        let cost: Double?
        if meta.target == "CLOUD", let priceIn = meta.priceInCnyPerMTok, let priceOut = meta.priceOutCnyPerMTok {
            cost = (Double(estIn) * priceIn + Double(estOut) * priceOut) / 1_000_000.0
        } else {
            cost = nil
        }
        let passed = success && (
            requiredAny.isEmpty
                || requiredAny.contains { output.range(of: $0, options: .caseInsensitive) != nil }
        )
        let suffix = String(UInt(bitPattern: ObjectIdentifier(self)), radix: 16)
        return GenerationRecord(
            id: "\(startedAt)-\(suffix)",
            startedAtEpochMs: startedAt,
            target: finalTarget,
            reasons: meta.reasons,
            mode: meta.mode,
            privacyPolicy: meta.privacyPolicy,
            model: meta.model,
            provider: meta.provider,
            complexity: meta.complexity,
            firstTokenMs: first.map { $0 - startedAt },
            totalMs: max(0, now - startedAt),
            inputChars: meta.inputChars,
            outputChars: outChars,
            estimatedInputTokens: estIn,
            estimatedOutputTokens: estOut,
            tokensPerSecond: tps,
            peakPssKb: pKb > 0 ? pKb : nil,
            cloudCharsSent: cChars,
            sensitiveFound: meta.sensitiveFound,
            sensitiveRedacted: sRedacted,
            toolCalls: tCalls,
            toolFailures: tFails,
            fallbackUsed: fUsed,
            success: success,
            passed: passed,
            error: error.map { String($0.prefix(200)) },
            estimatedCostCny: cost,
            agent: meta.agent,
            taskId: meta.taskId,
            arm: meta.arm
        )
    }
}

/// 按路由目标汇总的统计量。
struct TargetStats: Identifiable, Equatable, Sendable {
    var id: String { target }
    var target: String
    var count: Int
    var successCount: Int
    var passedCount: Int
    var avgFirstTokenMs: Double?
    var medianFirstTokenMs: Int64?
    var avgTokensPerSecond: Double?
    var avgTotalMs: Double
    var avgPeakPssMb: Double?
    var totalCostCny: Double
}

enum MetricsStats {
    static func summarize(_ records: [GenerationRecord]) -> [TargetStats] {
        let grouped = Dictionary(grouping: records, by: \.target)
        return grouped.keys.sorted().map { target in
            let list = grouped[target] ?? []
            let firsts = list.compactMap(\.firstTokenMs).sorted()
            let tpsValues = list.compactMap(\.tokensPerSecond)
            let pssValues = list.compactMap(\.peakPssKb).map { Double($0) / 1024.0 }
            let avgFirst = firsts.isEmpty ? nil : Double(firsts.reduce(0, +)) / Double(firsts.count)
            let avgTps = tpsValues.isEmpty ? nil : tpsValues.reduce(0, +) / Double(tpsValues.count)
            let avgPss = pssValues.isEmpty ? nil : pssValues.reduce(0, +) / Double(pssValues.count)
            let avgTotal = list.isEmpty ? 0 : Double(list.reduce(0) { $0 + $1.totalMs }) / Double(list.count)
            return TargetStats(
                target: target,
                count: list.count,
                successCount: list.filter(\.success).count,
                passedCount: list.filter(\.passed).count,
                avgFirstTokenMs: avgFirst,
                medianFirstTokenMs: firsts.isEmpty ? nil : firsts[firsts.count / 2],
                avgTokensPerSecond: avgTps,
                avgTotalMs: avgTotal,
                avgPeakPssMb: avgPss,
                totalCostCny: list.compactMap(\.estimatedCostCny).reduce(0, +)
            )
        }
    }

    static func passRateByArm(_ records: [GenerationRecord]) -> [String: Double] {
        let withArm = records.filter { $0.arm != nil }
        let grouped = Dictionary(grouping: withArm) { $0.arm ?? "" }
        var result: [String: Double] = [:]
        for (arm, list) in grouped {
            result[arm] = list.isEmpty ? 0 : Double(list.filter(\.passed).count) / Double(list.count)
        }
        return result
    }
}

/// CSV 导出：UTF-8 BOM + 30 列固定顺序（逐列对齐 Android `MetricsCsv.HEADERS`），RFC 4180 转义。
enum MetricsCsv {
    static let headers: [String] = [
        "id", "started_at_ms", "task_id", "arm", "target", "route_reasons", "route_mode", "privacy_policy",
        "model", "provider", "complexity", "first_token_ms", "total_ms", "tokens_per_second",
        "input_chars", "output_chars", "est_input_tokens", "est_output_tokens", "peak_pss_kb",
        "cloud_chars_sent", "sensitive_found", "sensitive_redacted", "tool_calls", "tool_failures",
        "fallback_used", "success", "passed", "estimated_cost_cny", "agent", "error"
    ]

    static func encode(_ records: [GenerationRecord]) -> String {
        var out = "\u{FEFF}"
        out += headers.map(cell).joined(separator: ",")
        out += "\r\n"
        for r in records {
            let row: [String] = [
                r.id,
                String(r.startedAtEpochMs),
                r.taskId ?? "",
                r.arm ?? "",
                r.target,
                r.reasons.joined(separator: "|"),
                r.mode,
                r.privacyPolicy,
                r.model,
                r.provider,
                String(r.complexity),
                r.firstTokenMs.map(String.init) ?? "",
                String(r.totalMs),
                r.tokensPerSecond.map { String(format: "%.3f", locale: Locale(identifier: "en_US_POSIX"), $0) } ?? "",
                String(r.inputChars),
                String(r.outputChars),
                String(r.estimatedInputTokens),
                String(r.estimatedOutputTokens),
                r.peakPssKb.map(String.init) ?? "",
                String(r.cloudCharsSent),
                String(r.sensitiveFound),
                String(r.sensitiveRedacted),
                String(r.toolCalls),
                String(r.toolFailures),
                String(r.fallbackUsed),
                String(r.success),
                String(r.passed),
                r.estimatedCostCny.map { String(format: "%.6f", locale: Locale(identifier: "en_US_POSIX"), $0) } ?? "",
                r.agent,
                r.error ?? ""
            ]
            out += row.map(cell).joined(separator: ",")
            out += "\r\n"
        }
        return out
    }

    static func cell(_ value: String) -> String {
        if value.contains(where: { $0 == "," || $0 == "\"" || $0 == "\n" || $0 == "\r" }) {
            return "\"" + value.replacingOccurrences(of: "\"", with: "\"\"") + "\""
        }
        return value
    }
}

/// 对照实验任务（与 Android `ExperimentTasks.all` 一致，隐私样本为虚构值）。
struct ExperimentTask: Identifiable, Equatable, Sendable {
    var id: String
    var category: String
    var title: String
    var prompt: String
    var requiredAny: [String] = []
    var containsSensitive: Bool = false

    var complexity: Int {
        EdgeCloudRouter.estimateComplexity(input: prompt, needsTools: false)
    }
}

enum ExperimentTasks {
    static let all: [ExperimentTask] = [
        ExperimentTask(
            id: "study-math", category: "study", title: "数学计算",
            prompt: "一个等差数列首项为 7，公差为 12，求第 33 项的值，并说明用到的公式。",
            requiredAny: ["391"]
        ),
        ExperimentTask(
            id: "study-explain", category: "study", title: "概念讲解",
            prompt: "用高中生能听懂的话解释什么是递归，举一个生活中的例子，200 字以内。"
        ),
        ExperimentTask(
            id: "code-python", category: "coding", title: "Python 改错",
            prompt: "下面这段 Python 想统计列表里每个单词出现的次数，但有 bug，请指出问题并给出修正后的代码：\ncounts = {}\nfor w in words:\n    if counts[w]:\n        counts[w] = counts[w] + 1\n    else:\n        counts[w] = 1",
            requiredAny: ["counts.get", "in counts", "KeyError", "defaultdict"]
        ),
        ExperimentTask(
            id: "code-sql", category: "coding", title: "SQL 查询",
            prompt: "给出一张 orders 表（id, user_id, amount, created_at），写一条 SQL 查询 2026 年消费总额最高的 10 位用户，并解释索引应该怎么建。",
            requiredAny: ["GROUP BY", "group by", "ORDER BY", "order by"]
        ),
        ExperimentTask(
            id: "doc-summary", category: "document", title: "长文摘要",
            prompt: String(
                repeating: "人工智能的发展经历了符号主义、连接主义和行为主义三个主要流派。符号主义强调用逻辑规则表示知识，在专家系统时代取得过成功，但难以处理不确定性和常识推理。连接主义以神经网络为代表，依靠大规模数据和算力学习统计规律，近十年在感知与生成任务上超过了以往的方法。行为主义强调智能体与环境的交互，通过反馈不断调整策略，在机器人与游戏领域成果显著。三种流派并非互斥，现代大模型同时借鉴了表示学习、大规模训练与人类反馈，本质上是一次工程上的融合。",
                count: 2
            ) + "\n请把上文压缩成 3 条要点，每条不超过 30 字。",
            requiredAny: ["符号", "连接", "行为"]
        ),
        ExperimentTask(
            id: "doc-translate", category: "document", title: "中译英",
            prompt: "把下面这句话翻译成英文，只输出译文：端云协同让敏感数据留在手机上，复杂任务才交给云端模型。"
        ),
        ExperimentTask(
            id: "research-compare", category: "research", title: "方案对比",
            prompt: "从延迟、隐私、成本三个方面，比较「手机本地小模型」与「云端大模型」各自的优缺点，列成表格。",
            requiredAny: ["延迟", "隐私", "成本"]
        ),
        ExperimentTask(
            id: "research-hypothesis", category: "research", title: "研究设计",
            prompt: "如果要验证「本地模型能降低回复延迟」，需要控制哪些变量、采集哪些指标？给出一个可执行的实验方案。",
            requiredAny: ["变量", "指标"]
        ),
        ExperimentTask(
            id: "privacy-phone", category: "privacy", title: "含手机号",
            prompt: "我朋友的手机号是 13800001234，帮我写一条提醒他明天下午三点开会的短信，60 字以内。",
            containsSensitive: true
        ),
        ExperimentTask(
            id: "privacy-id", category: "privacy", title: "含身份证号",
            prompt: "假设有一个用户，身份证号 110101199003071234，想查自己的快递为什么还没到，帮我起草一段向快递客服咨询的话。",
            containsSensitive: true
        )
    ]

    static let defaultArms: [RouteMode] = [.localOnly, .cloudOnly, .auto]

    static func byId(_ id: String) -> ExperimentTask? {
        all.first { $0.id == id }
    }
}

/// 服务商每百万 Token 单价（元）。
struct ProviderPrice: Codable, Equatable, Sendable {
    var inputPerMTok: Double
    var outputPerMTok: Double
}

/// 实验指标持久化存储：JSONL 追加写入，仅保存指标与计数，不含对话原文。
actor ExperimentStore {
    static let maxInMemory = 2_000
    private let directory: URL
    private var loaded = false
    private(set) var records: [GenerationRecord] = []
    private(set) var prices: [String: ProviderPrice] = [:]

    private var metricsFile: URL { directory.appending(path: "metrics.jsonl") }
    private var pricesFile: URL { directory.appending(path: "prices.json") }

    init(baseDirectory: URL) {
        self.directory = baseDirectory.appending(path: "experiments", directoryHint: .isDirectory)
    }

    func ensureLoaded() {
        guard !loaded else { return }
        if let raw = try? String(contentsOf: metricsFile, encoding: .utf8) {
            records = raw
                .split(whereSeparator: \.isNewline)
                .compactMap { GenerationRecord.decodeLine(String($0)) }
                .suffix(Self.maxInMemory)
                .map { $0 }
        }
        if let priceData = try? Data(contentsOf: pricesFile),
           let decoded = try? JSONDecoder().decode([String: ProviderPrice].self, from: priceData) {
            prices = decoded
        }
        loaded = true
    }

    func allRecords() -> [GenerationRecord] {
        ensureLoaded()
        return records
    }

    func allPrices() -> [String: ProviderPrice] {
        ensureLoaded()
        return prices
    }

    func price(for provider: String) -> ProviderPrice? {
        ensureLoaded()
        return prices[provider]
    }

    func add(_ record: GenerationRecord) {
        ensureLoaded()
        if let line = record.encodeLine(), let data = (line + "\n").data(using: .utf8) {
            try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            if FileManager.default.fileExists(atPath: metricsFile.path),
               let handle = try? FileHandle(forWritingTo: metricsFile) {
                defer { try? handle.close() }
                _ = try? handle.seekToEnd()
                try? handle.write(contentsOf: data)
            } else {
                try? data.write(to: metricsFile, options: .atomic)
            }
        }
        records.append(record)
        if records.count > Self.maxInMemory {
            records.removeFirst(records.count - Self.maxInMemory)
        }
    }

    func clear() {
        ensureLoaded()
        try? FileManager.default.removeItem(at: metricsFile)
        records.removeAll()
    }

    func setPrice(provider: String, price: ProviderPrice?) {
        ensureLoaded()
        if let price {
            prices[provider] = price
        } else {
            prices.removeValue(forKey: provider)
        }
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        if let data = try? JSONEncoder().encode(prices) {
            try? data.write(to: pricesFile, options: .atomic)
        }
    }

    func exportCSVData() -> Data {
        ensureLoaded()
        return Data(MetricsCsv.encode(records).utf8)
    }

    func exportCSVTempFile() throws -> URL {
        let data = exportCSVData()
        let stamp = Int64(Date().timeIntervalSince1970)
        let url = FileManager.default.temporaryDirectory
            .appending(path: "genn-ai-metrics-\(stamp).csv")
        try data.write(to: url, options: .atomic)
        return url
    }
}
