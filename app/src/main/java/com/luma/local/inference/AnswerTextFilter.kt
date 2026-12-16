package com.luma.local.inference

/**
 * Splits answer text from tagged reasoning as it streams. Keep a partial delimiter
 * between chunks so even a split opening tag never reaches the UI or the database.
 */
internal class AnswerTextFilter {
    private var suffix = ""
    private var closing: String? = null
    private val thinkingBuffer = StringBuilder()

    fun takeThinking(): String {
        if (thinkingBuffer.isEmpty()) return ""
        val out = thinkingBuffer.toString()
        thinkingBuffer.setLength(0)
        return out
    }

    fun accept(chunk: String): String {
        val text = suffix + chunk
        val answer = StringBuilder()
        var cursor = 0
        while (cursor < text.length) {
            val end = closing
            val candidates = if (end == null) tags.keys else listOf(end)
            val marker = candidates.mapNotNull { tag ->
                text.indexOf(tag, cursor, ignoreCase = true).takeIf { it >= 0 }?.let { it to tag }
            }.minByOrNull { it.first }
            if (marker == null) {
                val remaining = text.substring(cursor)
                val hold = candidates.maxOf { tag ->
                    (minOf(tag.length - 1, remaining.length) downTo 1).firstOrNull { size ->
                        remaining.regionMatches(remaining.length - size, tag, 0, size, ignoreCase = true)
                    } ?: 0
                }
                if (end == null) {
                    answer.append(remaining, 0, remaining.length - hold)
                } else {
                    thinkingBuffer.append(remaining, 0, remaining.length - hold)
                }
                suffix = remaining.takeLast(hold)
                return answer.toString()
            }
            val (index, tag) = marker
            if (end == null) {
                answer.append(text, cursor, index)
            } else {
                thinkingBuffer.append(text, cursor, index)
            }
            closing = if (end == null) tags.getValue(tag) else null
            cursor = index + tag.length
        }
        suffix = ""
        return answer.toString()
    }

    fun finish(): String {
        if (closing != null && suffix.isNotEmpty()) {
            thinkingBuffer.append(suffix)
            suffix = ""
            return ""
        }
        val tail = if (closing == null && suffix.length == 1) suffix else ""
        suffix = ""
        return tail
    }

    private companion object {
        val tags = mapOf(
            "<think>" to "</think>",
            "<|channel>thought" to "<channel|>",
            "[THINK]" to "[/THINK]",
        )
    }
}

internal fun answerText(raw: String): String {
    val filter = AnswerTextFilter()
    return filter.accept(raw) + filter.finish()
}

internal fun splitThinkingAndAnswer(raw: String): Pair<String, String> {
    val filter = AnswerTextFilter()
    val answer = filter.accept(raw) + filter.finish()
    val thinking = filter.takeThinking().trim()
    return thinking to answer
}
