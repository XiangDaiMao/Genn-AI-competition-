package com.luma.local.domain

/**
 * 敏感信息种类。顺序即展示顺序；[severity] 越高越敏感。
 */
enum class SensitiveKind(val labelZh: String, val labelEn: String, val severity: Int) {
    ID_CARD("身份证号", "ID number", 3),
    BANK_CARD("银行卡号", "bank card", 3),
    API_KEY("API 密钥", "API key", 3),
    PASSWORD("密码", "password", 3),
    HOME_ADDRESS("住址", "home address", 2),
    PHONE("手机号", "phone number", 1),
    EMAIL("邮箱", "email", 1),
}

/** 一处命中的敏感信息；[range] 是**需要被替换的片段**在原文中的区间（闭区间）。 */
data class SensitiveMatch(val kind: SensitiveKind, val range: IntRange, val value: String) {
    val start: Int get() = range.first
    val endExclusive: Int get() = range.last + 1
}

enum class PrivacyLevel {
    /** 未检出敏感信息。 */
    PUBLIC,

    /** 仅含联系方式类信息（手机号、邮箱）。 */
    PERSONAL,

    /** 含高敏感信息（证件、银行卡、密钥、密码、住址）。 */
    SENSITIVE,
}

data class PrivacyScan(val matches: List<SensitiveMatch>) {
    val hasSensitive: Boolean get() = matches.isNotEmpty()
    val maxSeverity: Int get() = matches.maxOfOrNull { it.kind.severity } ?: 0
    val level: PrivacyLevel
        get() = when {
            matches.isEmpty() -> PrivacyLevel.PUBLIC
            maxSeverity >= 2 -> PrivacyLevel.SENSITIVE
            else -> PrivacyLevel.PERSONAL
        }

    fun count(kind: SensitiveKind): Int = matches.count { it.kind == kind }

    companion object {
        val CLEAN = PrivacyScan(emptyList())
    }
}

/** 脱敏结果：[text] 可直接外发；[placeholders] 记录 占位符 → 原文，仅保存在本地，用于把回复中的占位符还原。 */
/** 一组文本的脱敏结果：[texts] 与输入一一对应，[placeholders] 为全部占位符到原文的映射。 */
data class RedactedBatch(val texts: List<String>, val placeholders: Map<String, SensitiveMatch>)

data class RedactionResult(val text: String, val placeholders: Map<String, SensitiveMatch>) {
    val redactedCount: Int get() = placeholders.size
}

/**
 * 上传前的敏感信息识别与脱敏（纯 Kotlin，无 Android 依赖）。
 *
 * 设计取舍：
 * - 规则是确定性的正则 + 关键词，不做网络请求，也不依赖模型，便于单测与复现；
 * - 只识别「格式明确」的高危形态，宁可漏报也不大面积误伤正常对话（例如普通 11 位数字不会被判为手机号，
 *   必须以 1 开头且第二位为 3–9）；
 * - 住址是关键词启发式规则，存在误报可能，因此单独计为一个种类，便于在界面中说明；
 * - 脱敏采用**整段替换**而不是部分遮挡（例如 138****8000 仍泄露号段与尾号），回复中的占位符可在本地还原。
 */
object PrivacyGuard {

    /** 占位符中的序号从 1 开始。 */
    const val PLACEHOLDER_PREFIX = "["
    const val PLACEHOLDER_SUFFIX = "]"

    private class Rule(val kind: SensitiveKind, val regex: Regex, val group: Int = 0)

    private val rules: List<Rule> = listOf(
        Rule(
            SensitiveKind.ID_CARD,
            Regex("(?<![0-9A-Za-z])[1-9]\\d{5}(?:18|19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[\\dXx](?![0-9A-Za-z])"),
        ),
        Rule(
            SensitiveKind.BANK_CARD,
            Regex("(?<!\\d)62\\d{14,17}(?!\\d)"),
        ),
        Rule(
            SensitiveKind.API_KEY,
            Regex("\\bsk-[A-Za-z0-9_-]{16,}\\b|\\bAKIA[0-9A-Z]{16}\\b|\\bghp_[A-Za-z0-9]{20,}\\b|\\bxai-[A-Za-z0-9]{20,}\\b|\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{5,}"),
        ),
        // 密码：只替换「密码 / 口令 / password」后面的取值，保留句子其余部分以便模型理解上下文。
        Rule(
            SensitiveKind.PASSWORD,
            Regex("(?:密码|口令|password|passwd|pwd)\\s*[:：=是为]\\s*([^\\s，,。；;、]{4,})"),
            group = 1,
        ),
        Rule(
            SensitiveKind.HOME_ADDRESS,
            // 形如「…省XX市XX区XX路 88 号 3 单元」；省 / 自治区可省略（直辖市），允许门牌号前后出现空格。
            Regex("(?:[\\u4e00-\\u9fa5]{2,8}(?:省|自治区))?[\\u4e00-\\u9fa5]{1,8}市[\\u4e00-\\u9fa5]{1,8}(?:区|县|旗)[\\u4e00-\\u9fa5]{1,12}(?:路|街|大道|巷|胡同)[\\u4e00-\\u9fa5A-Za-z0-9 ]{1,15}号(?:[\\u4e00-\\u9fa5A-Za-z0-9 ]{0,10}(?:小区|花园|公寓|栋|幢|单元|室|楼))?"),
        ),
        Rule(
            SensitiveKind.PHONE,
            Regex("(?<!\\d)(?:\\+?86[- ]?)?1[3-9]\\d{9}(?!\\d)"),
        ),
        Rule(
            SensitiveKind.EMAIL,
            Regex("(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?![A-Za-z])"),
        ),
    )

    /** 扫描文本，返回全部命中（按出现位置排序；同一种类内不重叠）。 */
    fun scan(text: String): PrivacyScan {
        if (text.isBlank()) return PrivacyScan.CLEAN
        val found = ArrayList<SensitiveMatch>()
        rules.forEach { rule ->
            var searchFrom = 0
            while (searchFrom <= text.length) {
                val m = rule.regex.find(text, searchFrom) ?: break
                val g = m.groups[rule.group]!!
                if (g.value.isNotEmpty()) found += SensitiveMatch(rule.kind, g.range, g.value)
                searchFrom = m.range.last + 1
            }
        }
        // 高严重度的命中优先保留；与已保留区间重叠的低位命中丢弃，避免占位符互相嵌套。
        val kept = ArrayList<SensitiveMatch>()
        found.sortedWith(compareByDescending<SensitiveMatch> { it.kind.severity }.thenBy { it.start }).forEach { candidate ->
            if (kept.none { it.range.intersects(candidate.range) }) kept += candidate
        }
        return PrivacyScan(kept.sortedBy { it.start })
    }

    /** 用占位符替换全部命中片段。占位符形如「[手机号1]」，不含任何原文信息。 */
    fun redact(text: String, scan: PrivacyScan): RedactionResult {
        val placeholders = LinkedHashMap<String, SensitiveMatch>()
        return RedactionResult(redact(text, scan, HashMap(), placeholders), placeholders)
    }

    /**
     * 对一次请求的全部文本（系统提示、历史、当前输入）统一脱敏：占位符编号跨文本连续，
     * 因此可以把同一个 [RedactedBatch.placeholders] 交回给 [restore] 一次性还原回复。
     */
    fun redactAll(texts: List<String>): RedactedBatch {
        val counters = HashMap<SensitiveKind, Int>()
        val placeholders = LinkedHashMap<String, SensitiveMatch>()
        return RedactedBatch(texts.map { redact(it, scan(it), counters, placeholders) }, placeholders)
    }

    private fun redact(text: String, scan: PrivacyScan, counters: MutableMap<SensitiveKind, Int>, placeholders: MutableMap<String, SensitiveMatch>): String {
        if (scan.matches.isEmpty()) return text
        val out = StringBuilder(text.length)
        var cursor = 0
        scan.matches.forEach { match ->
            val n = (counters[match.kind] ?: 0) + 1
            counters[match.kind] = n
            val placeholder = "$PLACEHOLDER_PREFIX${label(match.kind)}$n$PLACEHOLDER_SUFFIX"
            placeholders[placeholder] = match
            out.append(text, cursor, match.start).append(placeholder)
            cursor = match.endExclusive
        }
        out.append(text, cursor, text.length)
        return out.toString()
    }

    /** 把模型回复中的占位符还原为原文（仅在本地展示时使用）。 */
    fun restore(response: String, placeholders: Map<String, SensitiveMatch>): String {
        if (placeholders.isEmpty() || response.isEmpty()) return response
        var out = response
        // 先替换更长的占位符，避免「[手机号1]」被「[手机号10]」的前缀问题干扰。
        placeholders.keys.sortedByDescending { it.length }.forEach { key ->
            out = out.replace(key, placeholders.getValue(key).value)
        }
        return out
    }

    /** 当前语言下的种类名称（跟随应用语言设置）。 */
    fun label(kind: SensitiveKind): String = com.luma.local.util.AppLanguage.tr(kind.labelZh, kind.labelEn)

    private fun IntRange.intersects(other: IntRange): Boolean = first <= other.last && other.first <= last
}
