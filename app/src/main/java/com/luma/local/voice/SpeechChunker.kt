package com.luma.local.voice

/**
 * 把一段回复切成适合播报的短句。
 *
 * 目的不是做文本处理，而是让 TTS 尽快出声、避免单句撞到引擎长度上限，
 * 同时保留句末标点，让停顿听起来自然。
 */
object SpeechChunker {
    /** 单句上限：句子过长时按标点或硬切分。 */
    const val CHUNK_CHARS = 160

    /** 低于这个长度不单独成句，避免一句一停的机械感。 */
    const val MIN_SENTENCE_CHARS = 24

    private const val BOUNDARIES = "。！？!?；;\n"

    fun split(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val sentences = mutableListOf<String>()
        val buf = StringBuilder()
        for (ch in trimmed) {
            buf.append(ch)
            val boundary = ch in BOUNDARIES
            if ((boundary && buf.length >= MIN_SENTENCE_CHARS) || buf.length >= CHUNK_CHARS) {
                val sentence = buf.toString().trim()
                if (sentence.isNotEmpty()) sentences += sentence
                buf.clear()
            }
        }
        val tail = buf.toString().trim()
        if (tail.isNotEmpty()) {
            if (sentences.isNotEmpty() && tail.length + sentences.last().length <= CHUNK_CHARS) {
                sentences[sentences.lastIndex] = sentences.last() + tail
            } else {
                sentences += tail
            }
        }
        return sentences
    }
}
