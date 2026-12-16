package com.luma.local.domain

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 「新仓股票」——虚拟手机里的纯虚构行情应用。
 *
 * 全部数据由确定性伪随机游走生成：种子 = 角色 id × 当日序号，
 * 同一角色同一天打开看到的行情一致，刷新（tick 前进）才推进盘中走势。
 * 不接入任何真实行情、不构成投资建议、不涉及真实交易。
 */
object VirtualStocks {

    const val EXCHANGE_NAME = "新仓交易所"
    const val DISCLAIMER = "纯虚构剧情行情 · 非真实证券 · 不构成投资建议"

    @Immutable
    data class Quote(
        val symbol: String,
        val name: String,
        val sector: String,
        val price: Double,
        val changePct: Double,
        val history: List<Double>,
    ) {
        val isUp: Boolean get() = changePct >= 0
    }

    /** 固定的虚构成分股（名字贴合故事世界，纯虚构）。 */
    private val constituents = listOf(
        Triple("XC01", "创海重工", "高端制造"),
        Triple("XC02", "白榆书局", "文化传媒"),
        Triple("XC03", "玄机通讯", "通信科技"),
        Triple("XC04", "安清安保", "安防服务"),
        Triple("XC05", "林擎动力", "新能源"),
        Triple("XC06", "云港物流", "交通运输"),
        Triple("XC07", "拾光咖啡", "消费零售"),
        Triple("XC08", "远山矿业", "资源材料"),
    )

    /** 当日序号（自 epoch 的天数），让行情按天变化但当天稳定。 */
    fun dayIndex(nowMillis: Long): Long = nowMillis / 86_400_000L

    /**
     * 生成某角色某天的行情。tick 为盘中刷新次数（0 = 开盘基准）。
     * 用线性同余伪随机，保证可复现、无外部依赖。
     */
    fun market(roleId: Long, day: Long, tick: Int): List<Quote> {
        return constituents.mapIndexed { idx, (symbol, name, sector) ->
            var seed = (roleId * 1_000_003L + day * 97L + idx * 31L + 7L) and 0x7FFFFFFFL
            fun next(): Double {
                seed = (seed * 1_103_515_245L + 12_345L) and 0x7FFFFFFFL
                return (seed.toDouble() / 0x7FFFFFFFL.toDouble())
            }
            val base = 8.0 + next() * 180.0 // 8 ~ 188 的基准价
            val points = 24 + tick.coerceIn(0, 40)
            val history = ArrayList<Double>(points)
            var price = base
            history += price
            repeat(points - 1) {
                val drift = (next() - 0.485) * 0.035 // 轻微上行偏置的随机游走
                price = (price * (1.0 + drift)).coerceAtLeast(1.0)
                history += price
            }
            val last = history.last()
            val changePct = (last - base) / base * 100.0
            Quote(
                symbol = symbol,
                name = name,
                sector = sector,
                price = (last * 100).roundToInt() / 100.0,
                changePct = (changePct * 100).roundToInt() / 100.0,
                history = history.map { (it * 100).roundToInt() / 100.0 },
            )
        }
    }

    fun formatPrice(value: Double): String = "¥" + String.format("%.2f", value)

    fun formatChange(pct: Double): String {
        val sign = if (pct >= 0) "+" else ""
        return sign + String.format("%.2f", pct) + "%"
    }

    /** 供 UI 着色的涨跌方向（红涨绿跌，A 股习惯）。 */
    fun isUp(pct: Double): Boolean = pct >= 0

    fun volatilitySeed(roleId: Long): Int = abs(roleId.hashCode()) % 1000
}