package com.luma.local.voice

import com.luma.local.data.db.MessageEntity

/** Room 的消息流可能晚于生成结束信号；只接受本轮新写入的完整回复。 */
internal fun voiceReplyAfter(messages: List<MessageEntity>, afterMessageId: Long): MessageEntity? =
    messages.firstOrNull {
        it.id > afterMessageId && it.role == MessageEntity.ROLE_ASSISTANT && it.isComplete
    }
