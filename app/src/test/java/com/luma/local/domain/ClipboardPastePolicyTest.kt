package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardPastePolicyTest {
    @Test fun `空剪贴板不产生内容`() {
        assertTrue(ClipboardPastePolicy.normalize(null, emptyList()).isEmpty)
        assertTrue(ClipboardPastePolicy.normalize("  \n", listOf("", "  ")).isEmpty)
    }

    @Test fun `纯文本保留原有草稿并换行追加`() {
        assertEquals("原草稿\n粘贴文本", ClipboardPastePolicy.mergeDraft("原草稿", "粘贴文本"))
        assertEquals("粘贴文本", ClipboardPastePolicy.mergeDraft("", "粘贴文本"))
        assertEquals("原草稿\n", ClipboardPastePolicy.mergeDraft("原草稿\n", ""))
    }

    @Test fun `多张图片去重并限制四张`() {
        val pasted = ClipboardPastePolicy.normalize("", listOf("/1", "/1", "/2", " ", "/3", "/4", "/5"))
        assertEquals(listOf("/1", "/2", "/3", "/4"), pasted.imageUris)
        assertFalse(pasted.isEmpty)
    }

    @Test fun `文本和图片可同时粘贴`() {
        val pasted = ClipboardPastePolicy.normalize("看图", listOf("content://img/1"))
        assertEquals("看图", pasted.text)
        assertEquals(listOf("content://img/1"), pasted.imageUris)
    }
}
