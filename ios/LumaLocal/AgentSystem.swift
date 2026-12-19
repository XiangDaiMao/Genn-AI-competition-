import Foundation

// MARK: - 智能体工具与多智能体编排（对齐 Android `agent/AgentTool.kt` / `AgentOrchestrator.kt` / `CrewOrchestrator.kt`）

struct ToolSpec: Equatable, Sendable {
    var name: String
    var description: String
    var parametersJsonSchema: String
}

struct ToolCallSpec: Equatable, Sendable {
    var id: String
    var name: String
    var argumentsJson: String
}

enum ToolTranscript: Equatable, Sendable {
    case assistantCalls([ToolCallSpec])
    case toolResult(callID: String, name: String, output: String)
}

struct SeedMessage: Equatable, Sendable {
    var role: String
    var content: String
}

struct AgentRound: Equatable, Sendable {
    var systemPrompt: String
    var history: [SeedMessage]
    var userMessage: String
    var tools: [ToolSpec]
    var transcript: [ToolTranscript]
}

struct AgentRoundResult: Equatable, Sendable {
    var text: String
    var toolCalls: [ToolCallSpec]
}

protocol AgentLlm: Sendable {
    func round(_ input: AgentRound, onText: @Sendable (String) async -> Void) async throws -> AgentRoundResult
}

protocol AgentTool: Sendable {
    var name: String { get }
    var description: String { get }
    var parametersJsonSchema: String { get }
    func run(argumentsJson: String) async throws -> String
}

enum AgentToolError: Error, LocalizedError {
    case invalidSyntax(String)
    case nonFinite(String)
    case invalidArguments(String)

    var errorDescription: String? {
        switch self {
        case .invalidSyntax(let msg), .nonFinite(let msg), .invalidArguments(let msg): msg
        }
    }
}

// MARK: - 递归下降表达式求值器

enum MathExpression {
    static func evaluate(_ expression: String) throws -> Double {
        var parser = Parser(expression)
        return try parser.parse()
    }

    static func format(_ value: Double) -> String {
        if value == floor(value) && abs(value) < 1e15 {
            return String(Int64(value))
        }
        let text = String(format: "%.10G", locale: Locale(identifier: "en_US_POSIX"), value)
        if text.contains("E") || text.contains("e") { return text }
        var out = text
        while out.hasSuffix("0") { out.removeLast() }
        if out.hasSuffix(".") { out.removeLast() }
        return out
    }

    private struct Parser {
        private let chars: [Character]
        private var i = 0

        init(_ input: String) {
            self.chars = Array(input)
        }

        mutating func parse() throws -> Double {
            let value = try expr()
            skip()
            if i < chars.count {
                throw AgentToolError.invalidSyntax("无法解析的字符：\(chars[i])")
            }
            guard value.isFinite else {
                throw AgentToolError.nonFinite("结果不是有限数值（如除以 0）")
            }
            return value
        }

        private mutating func skip() {
            while i < chars.count && chars[i].isWhitespace { i += 1 }
        }

        private func peek() -> Character? {
            i < chars.count ? chars[i] : nil
        }

        private mutating func expr() throws -> Double {
            var v = try term()
            while true {
                skip()
                switch peek() {
                case "+":
                    i += 1
                    v += try term()
                case "-":
                    i += 1
                    v -= try term()
                default:
                    return v
                }
            }
        }

        private mutating func term() throws -> Double {
            var v = try factor()
            while true {
                skip()
                switch peek() {
                case "×", "*":
                    i += 1
                    v *= try factor()
                case "÷", "/", "·":
                    i += 1
                    v /= try factor()
                case "%":
                    i += 1
                    v = v.truncatingRemainder(dividingBy: try factor())
                default:
                    return v
                }
            }
        }

        private mutating func factor() throws -> Double {
            let base = try unary()
            skip()
            if peek() == "^" {
                i += 1
                return pow(base, try factor())
            }
            return base
        }

        private mutating func unary() throws -> Double {
            skip()
            switch peek() {
            case "-":
                i += 1
                return -(try unary())
            case "+":
                i += 1
                return try unary()
            default:
                return try primary()
            }
        }

        private mutating func primary() throws -> Double {
            skip()
            guard let c = peek() else {
                throw AgentToolError.invalidSyntax("无法解析的表达式")
            }
            if c == "(" {
                i += 1
                let v = try expr()
                skip()
                guard peek() == ")" else {
                    throw AgentToolError.invalidSyntax("缺少右括号")
                }
                i += 1
                return v
            }
            if c.isNumber || c == "." {
                return try number()
            }
            if c.isLetter {
                let id = ident()
                skip()
                if peek() == "(" {
                    i += 1
                    var args: [Double] = []
                    skip()
                    if peek() != ")" {
                        args.append(try expr())
                        while true {
                            skip()
                            guard peek() == "," else { break }
                            i += 1
                            args.append(try expr())
                        }
                    }
                    guard peek() == ")" else {
                        throw AgentToolError.invalidSyntax("函数 \(id) 缺少右括号")
                    }
                    i += 1
                    return try function(id, args: args)
                }
                switch id {
                case "pi", "π": return .pi
                case "e": return M_E
                default: throw AgentToolError.invalidSyntax("未知符号：\(id)")
                }
            }
            throw AgentToolError.invalidSyntax("无法解析的表达式")
        }

        private mutating func number() throws -> Double {
            let start = i
            while i < chars.count && (chars[i].isNumber || chars[i] == ".") { i += 1 }
            let raw = String(chars[start..<i])
            guard let value = Double(raw) else {
                throw AgentToolError.invalidSyntax("非法数字：\(raw)")
            }
            return value
        }

        private mutating func ident() -> String {
            let start = i
            while i < chars.count && (chars[i].isLetter || chars[i].isNumber || chars[i] == "_") { i += 1 }
            return String(chars[start..<i]).lowercased()
        }

        private func function(_ id: String, args: [Double]) throws -> Double {
            guard let x = args.first else {
                throw AgentToolError.invalidArguments("函数 \(id) 缺少参数")
            }
            let v: Double
            switch id {
            case "sqrt": v = sqrt(x)
            case "sin": v = sin(x)
            case "cos": v = cos(x)
            case "tan": v = tan(x)
            case "ln": v = log(x)
            case "log", "log10": v = log10(x)
            case "exp": v = exp(x)
            case "abs": v = abs(x)
            case "floor": v = floor(x)
            case "ceil": v = ceil(x)
            case "round": v = x.rounded()
            case "max": v = args.max() ?? x
            case "min": v = args.min() ?? x
            default: throw AgentToolError.invalidArguments("不支持的函数：\(id)")
            }
            guard v.isFinite else {
                throw AgentToolError.nonFinite("结果不是有限数值")
            }
            return v
        }
    }
}

// MARK: - 内置工具

struct CalculatorTool: AgentTool {
    let name = "calculator"
    let description = "Evaluate a math expression. Supports + - * / % ^, parentheses, and functions sqrt/sin/cos/tan/ln/log/exp/abs/floor/ceil/round/min/max, constants pi and e."
    let parametersJsonSchema = #"{"type":"object","properties":{"expression":{"type":"string","description":"Math expression, e.g. (3.2 + 1) * 2^10 / 7"}},"required":["expression"]}"#

    func run(argumentsJson: String) async throws -> String {
        guard let data = argumentsJson.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let expression = obj["expression"] as? String else {
            throw AgentToolError.invalidArguments("缺少 expression 参数")
        }
        return MathExpression.format(try MathExpression.evaluate(expression))
    }
}

struct CurrentTimeTool: AgentTool {
    let name = "current_time"
    let description = "Get the current date, time and weekday on the user's device, including the time zone."
    let parametersJsonSchema = #"{"type":"object","properties":{}}"#
    private let nowProvider: @Sendable () -> Date
    private let timeZone: TimeZone

    init(timeZone: TimeZone = .current, now: @escaping @Sendable () -> Date = { Date() }) {
        self.timeZone = timeZone
        self.nowProvider = now
    }

    func run(argumentsJson: String) async throws -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = timeZone
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss EEEE"
        let offset = timeZone.secondsFromGMT(for: nowProvider())
        let sign = offset >= 0 ? "+" : "-"
        let absOffset = abs(offset)
        let hours = absOffset / 3600
        let mins = (absOffset % 3600) / 60
        let offsetText = String(format: "UTC%@%02d:%02d", sign, hours, mins)
        return "\(formatter.string(from: nowProvider())) (\(offsetText))"
    }
}

enum KeywordSearch {
    static func tokens(_ text: String) -> [String] {
        let lower = text.lowercased()
        let ns = lower as NSString
        var out: [String] = []
        if let wordRegex = try? NSRegularExpression(pattern: #"[a-z0-9]+"#) {
            for m in wordRegex.matches(in: lower, range: NSRange(location: 0, length: ns.length)) {
                out.append(ns.substring(with: m.range))
            }
        }
        if let cjkRegex = try? NSRegularExpression(pattern: #"[\u4e00-\u9fa5]+"#) {
            for m in cjkRegex.matches(in: lower, range: NSRange(location: 0, length: ns.length)) {
                let s = Array(ns.substring(with: m.range))
                if s.count == 1 {
                    out.append(String(s[0]))
                } else {
                    for k in 0..<(s.count - 1) {
                        out.append(String(s[k...(k + 1)]))
                    }
                }
            }
        }
        return out
    }

    static func rank(query: String, documents: [(id: String, text: String)], limit: Int) -> [(score: Int, snippet: String)] {
        let q = Set(tokens(query))
        guard !q.isEmpty else { return [] }
        var scored: [(score: Int, snippet: String)] = []
        scored.reserveCapacity(documents.count)
        for doc in documents {
            let lower = doc.text.lowercased()
            let hits = q.reduce(0) { $0 + (lower.contains($1) ? 1 : 0) }
            if hits > 0 {
                scored.append((score: hits, snippet: "\(doc.id)：\(doc.text)"))
            }
        }
        scored.sort { lhs, rhs in
            if lhs.score != rhs.score { return lhs.score > rhs.score }
            return lhs.snippet.count < rhs.snippet.count
        }
        return Array(scored.prefix(max(0, limit)))
    }
}

struct ConversationSearchTool: AgentTool {
    let name = "search_conversation"
    let description = "Search earlier messages of the current conversation by keywords. Use it when the answer depends on something said before."
    let parametersJsonSchema = #"{"type":"object","properties":{"query":{"type":"string","description":"Keywords to look for"},"limit":{"type":"integer","description":"Max snippets, 1-10"}},"required":["query"]}"#
    private let historyProvider: @Sendable () async -> [(String, String)]

    init(historyProvider: @escaping @Sendable () async -> [(String, String)]) {
        self.historyProvider = historyProvider
    }

    func run(argumentsJson: String) async throws -> String {
        guard let data = argumentsJson.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let query = obj["query"] as? String else {
            throw AgentToolError.invalidArguments("缺少 query 参数")
        }
        let rawLimit = (obj["limit"] as? Int) ?? 5
        let limit = min(10, max(1, rawLimit))
        let history = await historyProvider()
        let hits = KeywordSearch.rank(query: query, documents: history, limit: limit)
        guard !hits.isEmpty else { return "没有找到相关内容。" }
        return hits.map { "- \(String($0.snippet.prefix(300)))" }.joined(separator: "\n")
    }
}

// MARK: - 工具注册表

final class ToolRegistry: @unchecked Sendable {
    static let failurePrefix = "工具执行失败"
    let tools: [any AgentTool]
    let maxResultChars: Int

    init(tools: [any AgentTool], maxResultChars: Int = 2_000) {
        var seen: Set<String> = []
        var unique: [any AgentTool] = []
        let nameRegex = try? NSRegularExpression(pattern: #"^[a-zA-Z0-9_]{1,64}$"#)
        for tool in tools where seen.insert(tool.name).inserted {
            let range = NSRange(location: 0, length: (tool.name as NSString).length)
            if let nameRegex, nameRegex.firstMatch(in: tool.name, range: range) == nil {
                continue
            }
            guard let data = tool.parametersJsonSchema.data(using: .utf8),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  (obj["type"] as? String) == "object" else {
                continue
            }
            unique.append(tool)
        }
        self.tools = unique
        self.maxResultChars = maxResultChars
    }

    func find(_ name: String) -> (any AgentTool)? {
        tools.first { $0.name == name }
    }

    func specs() -> [ToolSpec] {
        tools.map { ToolSpec(name: $0.name, description: $0.description, parametersJsonSchema: $0.parametersJsonSchema) }
    }

    func execute(_ call: ToolCallSpec) async throws -> String {
        guard let tool = find(call.name) else {
            return "\(Self.failurePrefix)：未注册的工具 \(call.name)"
        }
        let args = call.argumentsJson.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "{}" : call.argumentsJson
        do {
            let result = try await tool.run(argumentsJson: args)
            if result.count <= maxResultChars { return result }
            return String(result.prefix(maxResultChars)) + "…（已截断）"
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            let msg = error.localizedDescription.isEmpty ? String(describing: error) : error.localizedDescription
            return "\(Self.failurePrefix)：\(String(msg.prefix(200)))"
        }
    }
}

// MARK: - 单智能体 ReAct 循环

struct AgentStep: Equatable, Sendable {
    var tool: String
    var argumentsSummary: String
    var ok: Bool
    var durationMs: Int64
}

enum AgentEvent: Equatable, Sendable {
    case toolStarted(name: String, argumentsSummary: String)
    case toolFinished(name: String, ok: Bool, durationMs: Int64)
    case stageChanged(label: String)
}

enum AgentStopReason: String, Sendable {
    case answer
    case forcedAnswer
}

struct AgentRun: Equatable, Sendable {
    var text: String
    var steps: [AgentStep]
    var rounds: Int
    var toolCalls: Int
    var stopReason: AgentStopReason
}

struct AgentOrchestrator: Sendable {
    let llm: any AgentLlm
    let registry: ToolRegistry
    let maxRounds: Int
    let clock: @Sendable () -> Int64
    let onEvent: (@Sendable (AgentEvent) async -> Void)?

    init(
        llm: any AgentLlm,
        registry: ToolRegistry,
        maxRounds: Int = 4,
        clock: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1_000) },
        onEvent: (@Sendable (AgentEvent) async -> Void)? = nil
    ) {
        precondition(maxRounds >= 1, "maxRounds 必须 ≥ 1")
        self.llm = llm
        self.registry = registry
        self.maxRounds = maxRounds
        self.clock = clock
        self.onEvent = onEvent
    }

    func run(_ input: AgentRound, emitText: @escaping @Sendable (String) async -> Void) async throws -> AgentRun {
        var transcript: [ToolTranscript] = []
        var steps: [AgentStep] = []
        var rounds = 0
        final class TextFlag: @unchecked Sendable {
            private let lock = NSLock()
            private var value = false
            func markShown() { lock.lock(); value = true; lock.unlock() }
            var wasShown: Bool { lock.lock(); defer { lock.unlock() }; return value }
        }
        let shownFlag = TextFlag()

        while rounds < maxRounds {
            rounds += 1
            var roundInput = input
            roundInput.tools = registry.specs()
            roundInput.transcript = transcript
            let result = try await llm.round(roundInput) { text in
                if !text.isEmpty {
                    shownFlag.markShown()
                    await emitText(text)
                }
            }
            if result.toolCalls.isEmpty {
                return AgentRun(text: result.text, steps: steps, rounds: rounds, toolCalls: steps.count, stopReason: .answer)
            }
            transcript.append(.assistantCalls(result.toolCalls))
            for (index, call) in result.toolCalls.enumerated() {
                if shownFlag.wasShown && index == 0 {
                    await emitText("\n")
                }
                let summary = Self.summarize(call)
                await onEvent?(.toolStarted(name: call.name, argumentsSummary: summary))
                let started = clock()
                let output = try await registry.execute(call)
                let duration = max(0, clock() - started)
                let ok = !output.hasPrefix(ToolRegistry.failurePrefix)
                steps.append(AgentStep(tool: call.name, argumentsSummary: summary, ok: ok, durationMs: duration))
                await onEvent?(.toolFinished(name: call.name, ok: ok, durationMs: duration))
                transcript.append(.toolResult(callID: call.id, name: call.name, output: output))
            }
        }

        // 超出轮数上限：不带工具强制收尾。
        var finalInput = input
        finalInput.tools = []
        finalInput.transcript = transcript
        let final = try await llm.round(finalInput) { text in
            if !text.isEmpty { await emitText(text) }
        }
        return AgentRun(text: final.text, steps: steps, rounds: rounds + 1, toolCalls: steps.count, stopReason: .forcedAnswer)
    }

    static func systemPromptAddendum() -> String {
        "你可以调用工具。需要精确计算、查询当前时间或回看对话历史时，先调用相应工具，再根据工具结果作答；工具失败时如实说明，不要编造工具结果。无关的问题直接回答，不必调用工具。"
    }

    private static func summarize(_ call: ToolCallSpec) -> String {
        let raw = call.argumentsJson.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let data = (raw.isEmpty ? "{}" : raw).data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return raw.isEmpty ? "无参数" : String(raw.prefix(60))
        }
        if obj.isEmpty { return "无参数" }
        return obj.keys.sorted().prefix(3).map { key in
            "\(key)=\(String(describing: obj[key] ?? "").prefix(40))"
        }.joined(separator: ", ")
    }
}

// MARK: - 多智能体协作（起草 → 审核 → 修订）

enum AgentDomain: String, CaseIterable, Sendable {
    case general, study, coding, document, research

    var title: String {
        switch self {
        case .general: "通用"
        case .study: "学习辅导"
        case .coding: "编程助手"
        case .document: "文档分析"
        case .research: "科研辅助"
        }
    }

    var guidance: String {
        switch self {
        case .general:
            ""
        case .study:
            "你在做学习辅导：先判断提问者的知识水平，用其能理解的方式讲清概念；给出可操作的步骤与自检方法，涉及公式或计算时先调用计算器核对，不凭记忆给出数值结论。"
        case .coding:
            "你在做编程辅助：先澄清需求与运行环境，再给出完整可运行的代码；说明关键取舍与可能的错误，不要只给片段；涉及复杂度或数值时调用计算器。"
        case .document:
            "你在做文档分析：结论必须能在原文中找到依据，引用时标明出处段落；区分「原文陈述」与「你的推断」，信息不足时明确指出缺口。"
        case .research:
            "你在做科研辅助：区分已被广泛接受的知识、存在争议的结论与你的推测；不编造文献、作者或数据；建议可验证的下一步（检索关键词、实验设计或数据来源）。"
        }
    }
}

enum TaskClassifier {
    private static let rules: [(AgentDomain, [String])] = [
        (.coding, ["代码", "编程", "函数", "bug", "报错", "调试", "算法", "python", "java", "kotlin", "swift", "sql", "编译", "前端", "后端", "接口"]),
        (.document, ["文档", "论文", "报告", "合同", "总结这篇", "概括", "提取", "翻译这段", "pdf", "word", "原文", "条款"]),
        (.research, ["研究", "文献", "综述", "实验设计", "假设", "显著性", "相关", "回归", "调研", "方法论", "数据集", "引用"]),
        (.study, ["怎么学", "复习", "备考", "考试", "知识点", "讲解", "练习题", "作业", "理解", "概念", "习题", "四级", "考研"])
    ]

    static func classify(_ input: String) -> AgentDomain {
        let lower = input.lowercased()
        var best: AgentDomain = .general
        var bestScore = 0
        for (domain, words) in rules {
            let score = words.filter { lower.contains($0) }.count
            if score > bestScore {
                best = domain
                bestScore = score
            }
        }
        return best
    }
}

struct ReviewVerdict: Equatable, Sendable {
    var passed: Bool
    var issues: String

    static func parse(_ text: String) -> ReviewVerdict {
        let lines = text.trimmingCharacters(in: .whitespacesAndNewlines)
            .split(whereSeparator: \.isNewline)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
        guard let line = lines.first else { return ReviewVerdict(passed: true, issues: "") }
        let upper = line.uppercased()
        if upper.hasPrefix("PASS") {
            return ReviewVerdict(passed: true, issues: "")
        }
        if upper.hasPrefix("REVISE") {
            let sep = line.firstIndex(where: { $0 == ":" || $0 == "：" })
            let issues = sep.map { line[line.index(after: $0)...].trimmingCharacters(in: .whitespaces) } ?? ""
            return ReviewVerdict(passed: false, issues: issues.isEmpty ? line : issues)
        }
        return ReviewVerdict(passed: true, issues: "")
    }
}

struct CrewRun: Equatable, Sendable {
    var finalText: String
    var domain: AgentDomain
    var draft: String
    var review: ReviewVerdict
    var steps: [AgentStep]
    var modelCalls: Int
}

private final class CallCounter: @unchecked Sendable {
    private let lock = NSLock()
    private var value = 0
    func increment() { lock.lock(); value += 1; lock.unlock() }
    var count: Int { lock.lock(); defer { lock.unlock() }; return value }
}

struct CrewOrchestrator: Sendable {
    let llm: any AgentLlm
    let registry: ToolRegistry
    let maxDraftRounds: Int
    let onEvent: (@Sendable (AgentEvent) async -> Void)?

    init(
        llm: any AgentLlm,
        registry: ToolRegistry,
        maxDraftRounds: Int = 3,
        onEvent: (@Sendable (AgentEvent) async -> Void)? = nil
    ) {
        self.llm = llm
        self.registry = registry
        self.maxDraftRounds = maxDraftRounds
        self.onEvent = onEvent
    }

    func run(task: String, history: [SeedMessage] = []) async throws -> CrewRun {
        let domain = TaskClassifier.classify(task)
        let counter = CallCounter()

        struct CountingLlm: AgentLlm {
            let inner: any AgentLlm
            let counter: CallCounter
            func round(_ input: AgentRound, onText: @Sendable (String) async -> Void) async throws -> AgentRoundResult {
                counter.increment()
                return try await inner.round(input, onText: onText)
            }
        }

        let counted = CountingLlm(inner: llm, counter: counter)
        await onEvent?(.stageChanged(label: "专业智能体起草中"))
        let draftRun = try await AgentOrchestrator(
            llm: counted,
            registry: registry,
            maxRounds: maxDraftRounds,
            onEvent: onEvent
        ).run(
            AgentRound(systemPrompt: domain.guidance, history: history, userMessage: task, tools: [], transcript: [])
        ) { _ in }

        await onEvent?(.stageChanged(label: "审核智能体检查中"))
        counter.increment()
        let reviewResult = try await llm.round(
            AgentRound(
                systemPrompt: "你是审核智能体。对照任务检查草案是否存在事实错误、遗漏要求或无依据的断言。只输出一行：没有问题输出 PASS；有问题输出 REVISE: 并用分号列出需要修改的具体问题。",
                history: [],
                userMessage: "任务：\n\(task)\n\n草案：\n\(draftRun.text)",
                tools: [],
                transcript: []
            )
        ) { _ in }
        let verdict = ReviewVerdict.parse(reviewResult.text)
        var finalText = draftRun.text
        if !verdict.passed {
            await onEvent?(.stageChanged(label: "按审核意见修订中"))
            counter.increment()
            let revised = try await llm.round(
                AgentRound(
                    systemPrompt: "你是修订员。在不改变草案正确部分的前提下，逐条解决审核意见，输出完整的修订稿，不要解释你改了什么。",
                    history: [],
                    userMessage: "任务：\n\(task)\n\n草案：\n\(draftRun.text)\n\n审核意见：\n\(verdict.issues)",
                    tools: [],
                    transcript: []
                )
            ) { _ in }
            finalText = revised.text
        }
        return CrewRun(
            finalText: finalText,
            domain: domain,
            draft: draftRun.text,
            review: verdict,
            steps: draftRun.steps,
            modelCalls: counter.count
        )
    }
}

// MARK: - 文本协议工具解析（供不支持原生 function calling 的本地模型使用）

enum TextProtocolToolParser {
    static let openTag = "<tool_call>"
    static let closeTag = "</tool_call>"

    static func parse(_ text: String) -> (visible: String, calls: [ToolCallSpec]) {
        let nameRegex = try? NSRegularExpression(pattern: #""name"\s*:\s*"([A-Za-z0-9_]+)""#)
        var visible = ""
        var calls: [ToolCallSpec] = []
        var cursor = text.startIndex

        while let openRange = text.range(of: openTag, range: cursor..<text.endIndex) {
            guard let closeRange = text.range(of: closeTag, range: openRange.upperBound..<text.endIndex) else {
                // 未闭合的块按普通文字处理，避免半截 JSON 被误执行。
                visible += text[cursor...]
                return (visible, calls)
            }
            visible += text[cursor..<openRange.lowerBound]
            let body = text[openRange.upperBound..<closeRange.lowerBound].trimmingCharacters(in: .whitespacesAndNewlines)
            let bodyNS = body as NSString
            if let data = body.data(using: .utf8),
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let nameMatch = nameRegex?.firstMatch(in: body, range: NSRange(location: 0, length: bodyNS.length)),
               nameMatch.range(at: 1).location != NSNotFound {
                let name = bodyNS.substring(with: nameMatch.range(at: 1))
                let argsJson: String
                if let argsDict = obj["arguments"] as? [String: Any],
                   let argsData = try? JSONSerialization.data(withJSONObject: argsDict),
                   let str = String(data: argsData, encoding: .utf8) {
                    argsJson = str
                } else if obj["arguments"] == nil {
                    argsJson = "{}"
                } else {
                    cursor = closeRange.upperBound
                    continue
                }
                calls.append(ToolCallSpec(id: "local_\(calls.count)", name: name, argumentsJson: argsJson))
            }
            cursor = closeRange.upperBound
        }
        visible += text[cursor...]
        return (visible, calls)
    }
}
