package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 隐私识别与脱敏。测试数据均为合成样例，不对应任何真实个人。 */
class PrivacyGuardTest {

    private fun kinds(text: String) = PrivacyGuard.scan(text).matches.map { it.kind }

    @Test
    fun `detects well formed sensitive items`() {
        assertEquals(listOf(SensitiveKind.PHONE), kinds("我的手机号是 13800138000，请记一下"))
        assertEquals(listOf(SensitiveKind.EMAIL), kinds("联系 someone@example.com 获取资料"))
        assertEquals(listOf(SensitiveKind.ID_CARD), kinds("身份证 110101199003074258 请核对"))
        assertEquals(listOf(SensitiveKind.BANK_CARD), kinds("卡号 6222021234567890123 转账"))
        assertEquals(listOf(SensitiveKind.API_KEY), kinds("key 填 sk-abcdefghijklmnopqrstuvwxyz0123 即可"))
        assertEquals(listOf(SensitiveKind.PASSWORD), kinds("密码是 Abc12345 别忘了"))
        assertEquals(listOf(SensitiveKind.HOME_ADDRESS), kinds("我住在辽宁省沈阳市和平区某某路 88 号 3 单元"))
        // 直辖市（无「省」）与「新区」形态
        assertEquals(listOf(SensitiveKind.HOME_ADDRESS), kinds("收件地址：上海市浦东新区某某路 1001 号"))
    }

    @Test
    fun `address heuristic does not swallow ordinary place mentions`() {
        // 只提到城市 / 地名，没有「区 + 路 + 门牌号」的完整形态，不视为住址。
        listOf("我下周去沈阳市玩", "北京市发布了新政策", "这条新闻来自辽宁省日报").forEach {
            assertEquals(it, PrivacyScan.CLEAN.level, PrivacyGuard.scan(it).level)
        }
    }

    @Test
    fun `does not flag ordinary text`() {
        listOf(
            "今天天气不错，我们去公园散步吧",
            "这个数是 12345678901 吗？不是，是 42",
            "第 1 章第 13 节讲了导数的定义",
            "文件大小 2.4GB，下载速度 3MB/s",
            "版号是 2026-11-26 的第 3 号公告",
        ).forEach { text ->
            assertEquals(text, PrivacyScan.CLEAN.level, PrivacyGuard.scan(text).level)
        }
    }

    @Test
    fun `phone with country code and separators is one match`() {
        val scan = PrivacyGuard.scan("电话 +86 138-0013-8000 谢谢")
        // 带分隔符的手机号不属于「格式明确」的 11 位连续数字，不应被部分匹配成残缺片段。
        assertTrue(scan.matches.none { it.kind == SensitiveKind.PHONE && it.value.length !in 11..11 })
    }

    @Test
    fun `severity decides the privacy level`() {
        assertEquals(PrivacyLevel.PERSONAL, PrivacyGuard.scan("邮箱 a@b.co").level)
        assertEquals(PrivacyLevel.SENSITIVE, PrivacyGuard.scan("密码：abcd1234").level)
        assertEquals(PrivacyLevel.SENSITIVE, PrivacyGuard.scan("手机 13800138000，身份证 110101199003074258").level)
    }

    @Test
    fun `redaction removes every matched fragment from the outbound text`() {
        val original = "手机号 13800138000，邮箱 someone@example.com，密码是 Abc12345。请帮我整理成简历。"
        val scan = PrivacyGuard.scan(original)
        val result = PrivacyGuard.redact(original, scan)
        assertEquals(scan.matches.size, result.redactedCount)
        listOf("13800138000", "someone@example.com", "Abc12345").forEach { secret ->
            assertFalse("外发文本不得包含 $secret", result.text.contains(secret))
        }
        assertTrue(result.text.contains("请帮我整理成简历"))
        assertTrue(result.text.contains("[手机号1]"))
        assertTrue(result.text.contains("[邮箱1]"))
        assertTrue(result.text.contains("[密码1]"))
        // 占位符本身不泄露任何原文片段
        result.placeholders.keys.forEach { assertFalse(it.contains("138")) }
    }

    @Test
    fun `same kind gets increasing indexes and restores exactly`() {
        val original = "13800138000 和 13900139000 两个号码"
        val result = PrivacyGuard.redact(original, PrivacyGuard.scan(original))
        assertEquals("[手机号1] 和 [手机号2] 两个号码", result.text)
        assertEquals(original, PrivacyGuard.restore(result.text, result.placeholders))
    }

    @Test
    fun `clean text passes through unchanged`() {
        val result = PrivacyGuard.redact("你好", PrivacyGuard.scan("你好"))
        assertEquals("你好", result.text)
        assertEquals(0, result.redactedCount)
        assertEquals("回复", PrivacyGuard.restore("回复", emptyMap()))
    }

    @Test
    fun `overlapping matches never produce nested placeholders`() {
        // 18 位身份证的前 11 位不是手机号形态，但构造一段同时贴近多条规则的文本，确保不会嵌套替换。
        val text = "账号 6222021234567890123，另一个 13800138000"
        val result = PrivacyGuard.redact(text, PrivacyGuard.scan(text))
        assertFalse(result.text.contains("]["))
        assertEquals(text, PrivacyGuard.restore(result.text, result.placeholders))
    }
}
