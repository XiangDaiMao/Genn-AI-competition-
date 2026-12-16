package com.luma.local.data.db

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageAttachmentsTest {
    @Test fun `旧消息回退到单图字段`() {
        val message = MessageEntity(conversationId = 1, role = "user", content = "", createdAt = 0, attachmentUri = "/a.jpg")
        assertEquals(listOf("/a.jpg"), message.attachmentPaths())
    }

    @Test fun `新消息按换行读取多图并过滤空项重复项`() {
        val message = MessageEntity(
            conversationId = 1, role = "user", content = "", createdAt = 0,
            attachmentUri = "/a.jpg", attachmentUris = "/a.jpg\n/b.jpg\n\n/b.jpg\n/c.jpg",
        )
        assertEquals(listOf("/a.jpg", "/b.jpg", "/c.jpg"), message.attachmentPaths())
    }

    @Test fun `编码最多保留四张`() {
        val encoded = encodeAttachmentPaths(listOf("/1", "/2", " ", "/3", "/4", "/5"))
        assertEquals("/1\n/2\n/3\n/4", encoded)
        assertEquals(4, encoded.split('\n').size)
    }
}
