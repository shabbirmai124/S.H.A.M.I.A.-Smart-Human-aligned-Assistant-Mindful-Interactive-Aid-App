package com.shamia.assistant

import androidx.lifecycle.SavedStateHandle
import com.shamia.assistant.engine.ModelCatalog
import com.shamia.assistant.ui.ShamiaViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SavedStateAndOfflineTest {

    @Test
    fun savedStateHandlePreservesModelSessionAndDraftInput() {
        val handle = SavedStateHandle()
        handle[ShamiaViewModel.KEY_SELECTED_MODEL_ID] = "qwen25-1.5b-edge"
        handle[ShamiaViewModel.KEY_CHAT_SESSION_ID] = "session-42"
        handle[ShamiaViewModel.KEY_DRAFT_INPUT] = "Explain virtual memory"

        assertEquals("qwen25-1.5b-edge", handle.get<String>(ShamiaViewModel.KEY_SELECTED_MODEL_ID))
        assertEquals("session-42", handle.get<String>(ShamiaViewModel.KEY_CHAT_SESSION_ID))
        assertEquals("Explain virtual memory", handle.get<String>(ShamiaViewModel.KEY_DRAFT_INPUT))
    }

    @Test
    fun catalogHasFivePrimaryLiteRtTargetsAndHonestOfflineCoreLabel() {
        val offline = ModelCatalog.CATALOG.first { it.id == "offline-core" }
        assertTrue(offline.summary.contains("not a language model", ignoreCase = true))

        val primaryLiteRt = ModelCatalog.CATALOG.filter { it.isPrimaryVerified && !it.isBuiltInOffline }
        assertEquals(5, primaryLiteRt.size)

        val experimental = ModelCatalog.CATALOG.filter { !it.isPrimaryVerified }
        assertTrue(experimental.isNotEmpty())
        assertTrue(experimental.all { it.summary.contains("Experimental", ignoreCase = true) })
    }
}
