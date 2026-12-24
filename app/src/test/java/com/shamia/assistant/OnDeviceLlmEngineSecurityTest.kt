package com.shamia.assistant

import com.shamia.assistant.engine.OnDeviceLlmEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OnDeviceLlmEngineSecurityTest {

    @Test
    fun validatesModelIdAllowlistAgainstTraversal() {
        assertTrue(OnDeviceLlmEngine.isValidModelId("qwen25-1.5b-edge"))
        assertTrue(OnDeviceLlmEngine.isValidModelId("smollm2_360m.v1"))
        assertFalse(OnDeviceLlmEngine.isValidModelId("../secret"))
        assertFalse(OnDeviceLlmEngine.isValidModelId("/etc/passwd"))
        assertFalse(OnDeviceLlmEngine.isValidModelId("Model Upper"))
        assertFalse(OnDeviceLlmEngine.isValidModelId("a/b"))
        assertFalse(OnDeviceLlmEngine.isValidModelId(".."))
        assertFalse(OnDeviceLlmEngine.isValidModelId(""))
    }

    @Test
    fun resolveSafeModelDirContainment() {
        val tempRoot: File = Files.createTempDirectory("shamia_llm_test").toFile()
        try {
            val okDir = OnDeviceLlmEngine.resolveSafeModelDir(tempRoot, "qwen25-0.5b-webgpu")
            assertNotNull(okDir)
            assertTrue(okDir!!.canonicalPath.startsWith(File(tempRoot, "models").canonicalPath))
            assertNull(OnDeviceLlmEngine.resolveSafeModelDir(tempRoot, "../escape"))
            assertNull(OnDeviceLlmEngine.resolveSafeModelDir(tempRoot, "bad\\slash"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun oomGuardEnforces130PercentMultiplier() {
        val modelBytes = 1_000_000_000L // 1 GB
        assertFalse(OnDeviceLlmEngine.hasSufficientRamForModel(1_200_000_000L, modelBytes))
        assertTrue(OnDeviceLlmEngine.hasSufficientRamForModel(1_300_000_001L, modelBytes))
    }

    @Test
    fun noLeakedActiveSessionsAtIdle() {
        assertEquals(0, OnDeviceLlmEngine.currentActiveSessionCount())
    }

    @Test
    fun verifyModelBindingEnforcesExactDescriptorWeightsFile() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val modelId = "test-binding-exact"
        val modelDir = OnDeviceLlmEngine.resolveSafeModelDir(context.filesDir, modelId)!!
        try {
            modelDir.mkdirs()
            val expectedBytes = 11L * 1024L * 1024L
            val staleFile = File(modelDir, "old_stale.task")
            java.io.RandomAccessFile(staleFile, "rw").use { raf ->
                raf.write(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
                raf.setLength(expectedBytes)
            }
            val descriptor = org.json.JSONObject()
                .put("id", modelId)
                .put("weightsFile", "expected_bundle.task")
                .put("bytes", expectedBytes)
            File(modelDir, "model_descriptor.json").writeText(descriptor.toString())

            OnDeviceLlmEngine.invalidateCache(modelId)
            assertNull(OnDeviceLlmEngine.verifyModelBinding(context, modelId))

            val exactFile = File(modelDir, "expected_bundle.task")
            java.io.RandomAccessFile(exactFile, "rw").use { raf ->
                raf.write(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
                raf.setLength(expectedBytes)
            }
            OnDeviceLlmEngine.invalidateCache(modelId)
            val verified = OnDeviceLlmEngine.verifyModelBinding(context, modelId)
            assertNotNull(verified)
            assertEquals("expected_bundle.task", verified!!.file.name)
        } finally {
            OnDeviceLlmEngine.invalidateCache(modelId)
            modelDir.deleteRecursively()
        }
    }
}
