package com.luma.local.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    @Test
    fun paragraphLinesAreMergedWithSpace() {
        val blocks = MarkdownParser.parse("第一行\n第二行\n\n新的段落")
        assertEquals(2, blocks.size)
        assertEquals(MdBlock.Paragraph("第一行 第二行"), blocks[0])
        assertEquals(MdBlock.Paragraph("新的段落"), blocks[1])
    }

    @Test
    fun headingsKeepLevel() {
        val blocks = MarkdownParser.parse("# 一级\n\n### 三级标题")
        assertEquals(MdBlock.Heading(1, "一级"), blocks[0])
        assertEquals(MdBlock.Heading(3, "三级标题"), blocks[1])
    }

    @Test
    fun bulletsAndOrderedList() {
        val blocks = MarkdownParser.parse("- 苹果\n  - 青苹果\n1. 第一\n2. 第二")
        assertEquals(MdBlock.Bullet("苹果", 0), blocks[0])
        assertEquals(MdBlock.Bullet("青苹果", 1), blocks[1])
        assertEquals(MdBlock.Ordered(1, "第一", 0), blocks[2])
        assertEquals(MdBlock.Ordered(2, "第二", 0), blocks[3])
    }

    @Test
    fun closedCodeBlockKeepsLanguageAndBody() {
        val blocks = MarkdownParser.parse("```kotlin\nval a = 1\nprintln(a)\n```")
        val code = blocks.single() as MdBlock.Code
        assertEquals("kotlin", code.language)
        assertEquals("val a = 1\nprintln(a)", code.code)
        assertTrue(code.closed)
    }

    @Test
    fun unclosedCodeBlockMarksStreaming() {
        val markdown = "说明文字\n\n```python\nfor i in range(3):"
        val blocks = MarkdownParser.parse(markdown)
        assertEquals(MdBlock.Paragraph("说明文字"), blocks[0])
        val code = blocks[1] as MdBlock.Code
        assertEquals("python", code.language)
        assertEquals("for i in range(3):", code.code)
        assertEquals(false, code.closed)
    }

    @Test
    fun quoteMergesMultipleLinesAndDividerDetected() {
        val blocks = MarkdownParser.parse("> 第一句\n> 第二句\n\n---")
        assertEquals(MdBlock.Quote("第一句 第二句"), blocks[0])
        assertEquals(MdBlock.Divider, blocks[1])
    }

    @Test
    fun codeBlockContentIsNotParsedAsMarkdown() {
        val blocks = MarkdownParser.parse("```\n# 不是标题\n- 不是列表\n```")
        val code = blocks.single() as MdBlock.Code
        assertEquals("# 不是标题\n- 不是列表", code.code)
        assertEquals("", code.language)
    }

    @Test
    fun crlfIsNormalized() {
        val blocks = MarkdownParser.parse("a\r\nb")
        assertEquals(MdBlock.Paragraph("a b"), blocks.single())
    }
}
