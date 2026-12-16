import Foundation

/// 采样参数值对象。三个字段都带默认值，缺键数据也能解码。
struct GenerationParameters: Codable, Hashable, Equatable, Sendable {
    var temperature: Double
    var maxTokens: Int
    var topP: Double

    static let `default` = GenerationParameters()

    /// 新建云端连接时的表单初值，对齐 Android `domain/ModelSettings.kt:10-13`
    /// （temperature 0.8 / topP 0.95 / maxTokens 1024）。
    ///
    /// 只用于「新建连接」这一层：旧连接仍然保持三个 Optional 字段为 nil，
    /// 请求层继续「nil 不下发」，兼容既有行为与测试断言（E4）。
    static let androidDefault = GenerationParameters(temperature: 0.8, maxTokens: 1024, topP: 0.95)

    init(temperature: Double = 0.7, maxTokens: Int = 2048, topP: Double = 1.0) {
        self.temperature = temperature
        self.maxTokens = maxTokens
        self.topP = topP
    }
}

extension Connection {
    /// 从 Connection 的三个 Optional 字段读取，nil 回落到 0.7 / 2048 / 1.0。
    var generationParameters: GenerationParameters {
        GenerationParameters(
            temperature: temperature ?? GenerationParameters.default.temperature,
            maxTokens: maxTokens ?? GenerationParameters.default.maxTokens,
            topP: topP ?? GenerationParameters.default.topP
        )
    }

    /// 把参数写回 Connection 的三个 Optional 字段（供 saveParameters 落盘）。
    mutating func apply(_ parameters: GenerationParameters) {
        temperature = parameters.temperature
        maxTokens = parameters.maxTokens
        topP = parameters.topP
    }
}
