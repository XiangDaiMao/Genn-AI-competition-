package com.luma.local.ui.components

/** 轻量的 Markdown 块级解析器，只覆盖聊天常用的基础语法。 */
sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Bullet(val text: String, val depth: Int) : MdBlock
    data class Ordered(val number: Int, val text: String, val depth: Int) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val language: String, val code: String, val closed: Boolean) : MdBlock
    data object Divider : MdBlock
}

object MarkdownParser {

    private val heading = Regex("^(#{1,6})\\s+(.*)$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val ordered = Regex("^(\\s*)(\\d{1,3})[.)]\\s+(.*)$")

    fun parse(markdown: String): List<MdBlock> {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val blocks = mutableListOf<MdBlock>()
        val paragraph = StringBuilder()

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                blocks += MdBlock.Paragraph(paragraph.toString().trim())
                paragraph.clear()
            }
        }

        var inCode = false
        var codeLanguage = ""
        val codeBuffer = StringBuilder()
        var index = 0

        while (index < lines.size) {
            val line = lines[index]
            val trimmed = line.trim()

            if (inCode) {
                if (trimmed.startsWith("```")) {
                    blocks += MdBlock.Code(codeLanguage, codeBuffer.toString().trimEnd('\n'), true)
                    codeBuffer.clear()
                    codeLanguage = ""
                    inCode = false
                } else {
                    if (codeBuffer.isNotEmpty()) codeBuffer.append('\n')
                    codeBuffer.append(line)
                }
                index++
                continue
            }

            when {
                trimmed.startsWith("```") -> {
                    flushParagraph()
                    inCode = true
                    codeLanguage = trimmed.removePrefix("```").trim()
                }

                trimmed.isEmpty() -> flushParagraph()

                heading.matches(line) -> {
                    flushParagraph()
                    val match = heading.find(line)!!
                    blocks += MdBlock.Heading(
                        level = match.groupValues[1].length,
                        text = match.groupValues[2].trim(),
                    )
                }

                trimmed == "---" || trimmed == "***" || trimmed == "___" -> {
                    flushParagraph()
                    blocks += MdBlock.Divider
                }

                trimmed.startsWith(">") -> {
                    flushParagraph()
                    val quoteLines = mutableListOf<String>()
                    while (index < lines.size && lines[index].trim().startsWith(">")) {
                        quoteLines += lines[index].trim().removePrefix(">").trim()
                        index++
                    }
                    blocks += MdBlock.Quote(quoteLines.joinToString(" "))
                    continue
                }

                bullet.matches(line) -> {
                    flushParagraph()
                    val match = bullet.find(line)!!
                    blocks += MdBlock.Bullet(
                        text = match.groupValues[2].trim(),
                        depth = match.groupValues[1].length / 2,
                    )
                }

                ordered.matches(line) -> {
                    flushParagraph()
                    val match = ordered.find(line)!!
                    blocks += MdBlock.Ordered(
                        number = match.groupValues[2].toIntOrNull() ?: 1,
                        text = match.groupValues[3].trim(),
                        depth = match.groupValues[1].length / 2,
                    )
                }

                else -> {
                    if (paragraph.isNotEmpty()) paragraph.append(' ')
                    paragraph.append(trimmed)
                }
            }
            index++
        }

        if (inCode) {
            blocks += MdBlock.Code(codeLanguage, codeBuffer.toString().trimEnd('\n'), false)
        } else {
            flushParagraph()
        }
        return blocks
    }
}
