package com.luma.local.voice

/**
 * ASR 回调存活判定（纯逻辑，便于 JVM 单测）。
 *
 * 三者必须同时成立：通话仍在进行、回调所属会话令牌仍是当前令牌、
 * 触发回调的识别器实例仍是当前实例。取消/重启识别器会递增令牌并换实例，
 * 因此旧识别器的迟到 onResults / onError 一律失效。
 */
object VoiceCallbackGate {
    fun isCurrent(
        callbackToken: Int,
        currentToken: Int,
        recognizerMatches: Boolean,
        callActive: Boolean,
    ): Boolean = callActive && callbackToken == currentToken && recognizerMatches
}
