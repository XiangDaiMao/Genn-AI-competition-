package com.luma.local.data.repo

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MomentImportFilesTest {
    private val dirs = mutableListOf<File>()

    @After fun cleanup() {
        dirs.forEach { it.deleteRecursively() }
    }

    private fun dir(): File = File.createTempFile("moment-files", ".dir").let {
        it.delete(); it.mkdirs(); dirs += it; it
    }

    @Test fun onlyStaleFilesDirectlyInsideImageDirAreDeleted() {
        val dir = dir()
        val keep = File(dir, "imported_new.jpg").apply { writeText("new") }
        val stale = File(dir, "imported_old.jpg").apply { writeText("old") }
        val outside = File(dir.parentFile, "imported_outside.jpg").apply { writeText("keep me") }
        val nested = File(dir, "sub/imported_nested.jpg").apply {
            parentFile?.mkdirs(); writeText("keep me")
        }
        val deletions = MomentImportFiles.staleFiles(listOf(keep, stale, outside, nested), listOf(keep), dir)
        assertEquals(listOf(stale.canonicalFile), deletions)
        assertTrue(keep.exists())
        assertTrue(outside.exists())
        assertTrue(nested.exists())
    }
}
