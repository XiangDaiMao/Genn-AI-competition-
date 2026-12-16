package com.luma.local.voice

/**
 * 通话轮次的纯规则：判断一次识别结果是否应该提交。
 *
 * 识别器（尤其是系统端侧识别）可能在结果回调后再次回传同一句话，
 * 或把上一轮的半句当成新一轮输入。这里只做与平台无关的判定，
 * 方便单测覆盖，界面只负责调用。
 */
object VoiceTurnPolicy {
    /** 同一句话在这个窗口内重复到达，视为重复回调。 */
    const val DUPLICATE_WINDOW_MS = 1_800L

    /** 空白不提交。 */
    fun normalize(text: String): String = text.trim()

    /**
     * @param previousText 上一次成功提交的文本
     * @param previousAt 上一次成功提交的时间（elapsedRealtime）
     * @param now 当前时间（elapsedRealtime）
     */
    fun shouldSubmit(
        text: String,
        previousText: String,
        previousAt: Long,
        now: Long,
    ): Boolean {
        val clean = normalize(text)
        if (clean.isEmpty()) return false
        val duplicate = clean == previousText && now - previousAt in 0 until DUPLICATE_WINDOW_MS
        return !duplicate
    }
}
