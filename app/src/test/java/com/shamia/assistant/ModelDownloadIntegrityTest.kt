package com.shamia.assistant

import com.shamia.assistant.engine.ModelDownloadManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelDownloadIntegrityTest {

    @Test
    fun acceptsPkAndTfl3HeadersAndRejectsHtmlOrShortFiles() {
        val dir = Files.createTempDirectory("shamia_hdr_test").toFile()
        try {
            val pkFile = File(dir, "ok.task").apply {
                writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(64))
            }
            assertTrue(ModelDownloadManager.hasValidBundleHeader(pkFile))

            val tflFile = File(dir, "ok.tflite").apply {
                writeBytes(byteArrayOf(0, 0, 0, 0, 'T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte()) + ByteArray(64))
            }
            assertTrue(ModelDownloadManager.hasValidBundleHeader(tflFile))

            val liteRtLmFile = File(dir, "ok.litertlm").apply {
                writeBytes("LITERTLM".toByteArray(Charsets.US_ASCII) + ByteArray(64))
            }
            assertTrue(ModelDownloadManager.hasValidBundleHeader(liteRtLmFile))

            val rtlmFile = File(dir, "ok.task").apply {
                writeBytes("RTLM".toByteArray(Charsets.US_ASCII) + ByteArray(64))
            }
            assertTrue(ModelDownloadManager.hasValidBundleHeader(rtlmFile))

            val zeroFile = File(dir, "zeros.task").apply { writeBytes(ByteArray(64)) }
            assertTrue(ModelDownloadManager.isAllZeroHeader(zeroFile))
            assertFalse(ModelDownloadManager.hasValidBundleHeader(zeroFile))
            org.junit.Assert.assertEquals("00 00 00 00", ModelDownloadManager.readHeaderHexPreview(zeroFile))

            val htmlFile = File(dir, "err.html").apply {
                writeText("<!DOCTYPE html><html><body>404 Not Found</body></html>")
            }
            assertFalse(ModelDownloadManager.hasValidBundleHeader(htmlFile))
            assertTrue(ModelDownloadManager.isTextOrErrorPayload(htmlFile))

            val jsonErrFile = File(dir, "err.json").apply {
                writeText("{\"error\":\"Repository gated\"}")
            }
            assertTrue(ModelDownloadManager.isTextOrErrorPayload(jsonErrFile))

            val binaryBraceFile = File(dir, "bin_brace.bin").apply {
                writeBytes(byteArrayOf('{'.code.toByte(), 0x00, 0x00, 0x00, 'T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte()) + ByteArray(64))
            }
            assertFalse(ModelDownloadManager.isTextOrErrorPayload(binaryBraceFile))
            assertTrue(ModelDownloadManager.hasValidBundleHeader(binaryBraceFile))

            val tinyFile = File(dir, "tiny.bin").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            assertFalse(ModelDownloadManager.hasValidBundleHeader(tinyFile))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun diskPrecheckEnforces500MbHeadroom() {
        val modelBytes = 1_000_000_000L
        val safety = ModelDownloadManager.STORAGE_SAFETY_MARGIN_BYTES
        assertFalse(ModelDownloadManager.hasSufficientDiskSpace(0L, modelBytes))
        assertFalse(ModelDownloadManager.hasSufficientDiskSpace(modelBytes + safety - 1L, modelBytes))
        assertTrue(ModelDownloadManager.hasSufficientDiskSpace(modelBytes + safety, modelBytes))
    }

    @Test
    fun verifyFileIntegrityChecksSizeAndSha256() {
        val dir = Files.createTempDirectory("shamia_sha_test").toFile()
        try {
            val file = File(dir, "payload.bin").apply { writeText("hello-shamia-integrity") }
            val actualSha = ModelDownloadManager.computeSha256(file)
            assertTrue(ModelDownloadManager.verifyFileIntegrity(file, file.length(), actualSha))
            assertFalse(ModelDownloadManager.verifyFileIntegrity(file, file.length() + 1L, actualSha))
            assertFalse(ModelDownloadManager.verifyFileIntegrity(file, file.length(), "0".repeat(64)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pickBestBundleFromHfTreeHandlesNestedPathsLfsMetadataAndFiltering() {
        val validSha = "a1b2c3d4".repeat(8)
        val json = """
            [
              {"type": "directory", "path": "nested", "size": 999999999},
              {"type": "file", "path": "model.safetensors", "size": 500000000},
              {"type": "file", "path": "browser/qwen_webgpu_q4.task", "size": 200000000},
              {"type": "file", "path": "wasm/qwen_wasm.bin", "size": 150000000},
              {"type": "file", "path": "mobile/qwen_q8_multi-prefill.task", "size": 600000000},
              {"type": "file", "path": "mobile/qwen_q4_seq128.task", "lfs": {"size": 310000000, "oid": "$validSha"}},
              {"type": "file", "path": "mobile/qwen_q4_seq128.bin", "size": 250000000}
            ]
        """.trimIndent()

        val picked = ModelDownloadManager.pickBestBundleFromHfTree(json)
        org.junit.Assert.assertNotNull(picked)
        org.junit.Assert.assertEquals("mobile/qwen_q4_seq128.task", picked!!.first)
        org.junit.Assert.assertEquals(310_000_000L, picked.second.first)
        org.junit.Assert.assertEquals(validSha, picked.second.second)
    }

    @Test
    fun pickBestBundleFromHfTreeReturnsNullWhenOnlyUnsupportedOrTinyFilesExist() {
        val json = """
            [
              {"type": "file", "path": "config.json", "size": 1200},
              {"type": "file", "path": "weights.safetensors", "size": 900000000},
              {"type": "file", "path": "tiny.task", "size": 1024}
            ]
        """.trimIndent()
        org.junit.Assert.assertNull(ModelDownloadManager.pickBestBundleFromHfTree(json))
    }
}
