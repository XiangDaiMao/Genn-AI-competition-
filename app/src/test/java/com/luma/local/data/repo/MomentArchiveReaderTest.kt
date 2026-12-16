package com.luma.local.data.repo

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MomentArchiveReaderTest {
    private val dirs = mutableListOf<File>()

    @After fun cleanup() {
        dirs.forEach { it.deleteRecursively() }
    }

    private fun imageDir(): File = File.createTempFile("moment-import", ".dir").let {
        it.delete()
        it.mkdirs()
        dirs += it
        it
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun dataJson(imageUri: String = "file:///old/a.jpg"): ByteArray = JSONObject().apply {
        put("version", 2)
        put("moments", JSONArray().apply {
            put(JSONObject().apply {
                put("id", 7)
                put("content", "今天下雨")
                put("images", JSONArray().apply { put(imageUri) })
            })
        })
        put("comments", JSONArray().apply {
            put(JSONObject().apply { put("id", 3); put("momentId", 7); put("content", "记得带伞") })
        })
        put("likes", JSONArray().apply {
            put(JSONObject().apply { put("id", 5); put("momentId", 7); put("roleId", 2) })
        })
    }.toString().toByteArray()

    private fun mapJson(uri: String = "file:///old/a.jpg", entry: String = "images/img_0.jpg"): ByteArray =
        JSONObject().apply { put(uri, entry) }.toString().toByteArray()

    @Test fun realZipRoundTripKeepsDataAndImageBytes() {
        val image = byteArrayOf(1, 2, 3, 4, 5)
        val archive = MomentArchiveReader.read(
            ByteArrayInputStream(zip(
                "data.json" to dataJson(),
                "image_map.json" to mapJson(),
                "images/img_0.jpg" to image,
            )),
            imageDir(),
            "token",
        )
        assertEquals(1, archive.moments.size)
        assertEquals("今天下雨", archive.moments.single().content)
        assertEquals(1, archive.comments.size)
        assertEquals(1, archive.likes.size)
        assertArrayEquals(image, archive.imagesByUri.getValue("file:///old/a.jpg").readBytes())
    }

    @Test fun corruptJsonAfterImageRemovesEveryCreatedFile() {
        val dir = imageDir()
        val error = runCatching {
            MomentArchiveReader.read(
                ByteArrayInputStream(zip(
                    "images/img_0.jpg" to byteArrayOf(9, 9),
                    "data.json" to "{not-json".toByteArray(),
                    "image_map.json" to mapJson(),
                )),
                dir,
                "token",
            )
        }.exceptionOrNull()
        assertTrue(error is IOException || error is org.json.JSONException)
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test fun unknownEntryRejectsWholeArchive() {
        val dir = imageDir()
        val error = runCatching {
            MomentArchiveReader.read(
                ByteArrayInputStream(zip(
                    "data.json" to dataJson(),
                    "image_map.json" to mapJson(entry = ""),
                    "payload.bin" to byteArrayOf(1),
                )),
                dir,
                "token",
            )
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test fun mappingToMissingImageRejectsAndCleansUp() {
        val dir = imageDir()
        val error = runCatching {
            MomentArchiveReader.read(
                ByteArrayInputStream(zip(
                    "data.json" to dataJson(),
                    "image_map.json" to mapJson(entry = "images/missing.jpg"),
                )),
                dir,
                "token",
            )
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test fun traversalInsideImagesIsRejected() {
        val dir = imageDir()
        val error = runCatching {
            MomentArchiveReader.read(
                ByteArrayInputStream(zip(
                    "data.json" to dataJson(),
                    "image_map.json" to mapJson(entry = "images/../escape.jpg"),
                    "images/../escape.jpg" to byteArrayOf(1),
                )),
                dir,
                "token",
            )
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(0, dir.listFiles()?.size ?: 0)
        assertFalse(File(dir.parentFile, "escape.jpg").exists())
    }

    @Test fun unreferencedImageEntryIsRejected() {
        val error = runCatching {
            MomentArchiveReader.read(
                ByteArrayInputStream(zip(
                    "data.json" to dataJson(),
                    "image_map.json" to "{}".toByteArray(),
                    "images/unused.jpg" to byteArrayOf(1),
                )),
                imageDir(),
                "token",
            )
        }.exceptionOrNull()
        assertTrue(error is IOException)
    }

    @Test fun duplicateEntryNamesAreRejected() {
        // 标准 ZipOutputStream 会自行拒绝重名，这里用恶意构造的 ZIP 验证读取器自身的去重。
        val duplicated = Base64.getDecoder().decode(
            "UEsDBBQAAAAAACJReF0l/GrMNQAAADUAAAAJAAAAZGF0YS5qc29ueyJtb21lbnRzIjogW3siaWQiOiAxLCAiaW1hZ2VzIjogWyJmaWxlOi8vL2EuanBnIl19XX1QSwMEFAAAAAAAIlF4XehayV8hAAAAIQAAAA4AAABpbWFnZV9tYXAuanNvbnsiZmlsZTovLy9hLmpwZyI6ICJpbWFnZXMveC5qcGcifVBLAwQUAAAAAAAiUXhdt+/cgwEAAAABAAAADAAAAGltYWdlcy94LmpwZzFQSwMEFAAAAAAAIlF4XQ2+1RoBAAAAAQAAAAwAAABpbWFnZXMveC5qcGcyUEsBAhQDFAAAAAAAIlF4XSX8asw1AAAANQAAAAkAAAAAAAAAAAAAAIABAAAAAGRhdGEuanNvblBLAQIUAxQAAAAAACJReF3oWslfIQAAACEAAAAOAAAAAAAAAAAAAACAAVwAAABpbWFnZV9tYXBqc29uUEsBAhQDFAAAAAAAIlF4Xbfv3IMBAAAAAQAAAAwAAAAAAAAAAAAAAIABqQAAAGltYWdlcy94Lmp2Z1BLAQIUAxQAAAAAACJReF0NvtUaAQAAAAEAAAAMAAAAAAAAAAAAAACAVQAAAGltYWdlcy94LmpwZ1BLAQYAAAAABAAEAOcAAAD/AAAAAA==",
        )
        val error = runCatching {
            MomentArchiveReader.read(ByteArrayInputStream(duplicated), imageDir(), "t")
        }.exceptionOrNull()
        assertTrue("duplicate must fail, got $error", error is IOException)
    }

    @Test fun missingRequiredEntriesAreRejected() {
        assertTrue(
            runCatching {
                MomentArchiveReader.read(ByteArrayInputStream(zip("data.json" to dataJson())), imageDir(), "t")
            }.exceptionOrNull() is IOException,
        )
        assertTrue(
            runCatching {
                MomentArchiveReader.read(ByteArrayInputStream(zip("image_map.json" to mapJson())), imageDir(), "t")
            }.exceptionOrNull() is IOException,
        )
    }

    @Test fun orphanCommentAndDuplicateMomentIdsAreRejected() {
        val orphan = JSONObject().apply {
            put("version", 2)
            put("moments", JSONArray().apply { put(JSONObject().put("id", 7)) })
            put("comments", JSONArray().apply { put(JSONObject().put("id", 3).put("momentId", 99)) })
            put("likes", JSONArray())
        }.toString().toByteArray()
        assertTrue(runCatching {
            MomentArchiveReader.read(
                ByteArrayInputStream(zip("data.json" to orphan, "image_map.json" to "{}".toByteArray())),
                imageDir(), "orphan",
            )
        }.exceptionOrNull() is IOException)

        val duplicate = JSONObject().apply {
            put("version", 2)
            put("moments", JSONArray().apply {
                put(JSONObject().put("id", 7)); put(JSONObject().put("id", 7))
            })
            put("comments", JSONArray())
            put("likes", JSONArray())
        }.toString().toByteArray()
        assertTrue(runCatching {
            MomentArchiveReader.read(
                ByteArrayInputStream(zip("data.json" to duplicate, "image_map.json" to "{}".toByteArray())),
                imageDir(), "duplicate",
            )
        }.exceptionOrNull() is IOException)
    }
}
