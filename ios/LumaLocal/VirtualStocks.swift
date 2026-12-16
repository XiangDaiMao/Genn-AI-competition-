import Foundation

/// 「新仓股票」——虚拟手机里的纯虚构行情应用（对齐 Android VirtualStocks）。
/// 全部数据由确定性伪随机游走生成：种子 = 角色 id × 当日序号，
/// 同一角色同一天打开看到的行情一致，刷新（tick 前进）才推进盘中走势。
/// 不接入任何真实行情、不构成投资建议、不涉及真实交易。
enum VirtualStocks {
    static let exchangeName = "新仓交易所"
    static let disclaimer = "纯虚构剧情行情 · 非真实证券 · 不构成投资建议"

    struct Quote: Identifiable, Equatable, Sendable {
        var id: String { symbol }
        let symbol: String
        let name: String
        let sector: String
        let price: Double
        let changePct: Double
        let history: [Double]
        var isUp: Bool { changePct >= 0 }
    }

    private static let constituents: [(String, String, String)] = [
        ("XC01", "创海重工", "高端制造"),
        ("XC02", "白榆书局", "文化传媒"),
        ("XC03", "玄机通讯", "通信科技"),
        ("XC04", "安清安保", "安防服务"),
        ("XC05", "林擎动力", "新能源"),
        ("XC06", "云港物流", "交通运输"),
        ("XC07", "拾光咖啡", "消费零售"),
        ("XC08", "远山矿业", "资源材料"),
    ]

    static func dayIndex(_ now: Date = Date()) -> Int {
        Int(now.timeIntervalSince1970 / 86_400)
    }

    /// 用角色 id 的哈希做种子，保证跨平台同一角色行情风格一致。
    static func market(roleID: UUID, day: Int, tick: Int) -> [Quote] {
        let roleSeed = Int(bitPattern: UInt(truncatingIfNeeded: roleID.hashValue))
        return constituents.enumerated().map { idx, item in
            let (symbol, name, sector) = item
            var seed = UInt64(bitPattern: Int64(truncatingIfNeeded: roleSeed &* 1_000_003 &+ day &* 97 &+ idx &* 31 &+ 7)) & 0x7FFF_FFFF
            func next() -> Double {
                seed = (seed &* 1_103_515_245 &+ 12_345) & 0x7FFF_FFFF
                return Double(seed) / Double(0x7FFF_FFFF)
            }
            let base = 8.0 + next() * 180.0
            let points = 24 + min(max(tick, 0), 40)
            var history: [Double] = []
            var price = base
            history.append(price)
            for _ in 0..<(points - 1) {
                let drift = (next() - 0.485) * 0.035
                price = max(1.0, price * (1.0 + drift))
                history.append(price)
            }
            let last = history.last ?? base
            let changePct = (last - base) / base * 100.0
            return Quote(
                symbol: symbol,
                name: name,
                sector: sector,
                price: (last * 100).rounded() / 100,
                changePct: (changePct * 100).rounded() / 100,
                history: history.map { ($0 * 100).rounded() / 100 }
            )
        }
    }

    static func formatPrice(_ value: Double) -> String {
        String(format: "¥%.2f", value)
    }

    static func formatChange(_ pct: Double) -> String {
        String(format: "%@%.2f%%", pct >= 0 ? "+" : "", pct)
    }
}