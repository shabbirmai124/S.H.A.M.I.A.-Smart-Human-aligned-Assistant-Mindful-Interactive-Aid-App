package com.shamia.assistant

import com.shamia.assistant.engine.WebSearchClient
import com.shamia.assistant.engine.WebSearchEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebSearchClientTest {

    @Test
    fun decodeHtmlEntitiesUsesHtmlCompatAndStripsScripts() {
        val raw = "<p>A &amp; B &quot;test&quot; &#x1F600;</p><script>alert(1)</script>"
        val decoded = WebSearchClient.decodeHtmlEntities(raw)
        assertTrue(decoded.contains("A & B \"test\""))
        assertTrue(decoded.contains("\uD83D\uDE00"))
        assertFalse(decoded.contains("alert(1)"))
    }

    @Test
    fun rankAndDedupeFiltersShortBodiesRanksSourcesAndAddsCitations() {
        val entries = listOf(
            WebSearchEntry(
                title = "News Duplicate",
                body = "This is a news snippet that is definitely longer than forty characters in total.",
                url = "https://news.example.com/dup",
                sourceRank = 2
            ),
            WebSearchEntry(
                title = "Short Entry",
                body = "Too short.",
                url = "https://example.com/short",
                sourceRank = 0
            ),
            WebSearchEntry(
                title = "Unsafe Scheme",
                body = "This javascript url snippet is definitely longer than forty characters long.",
                url = "javascript:alert(1)",
                sourceRank = 0
            ),
            WebSearchEntry(
                title = "News-Duplicate!",
                body = "Wikipedia article about the same topic with well over forty characters of clean facts.",
                url = "https://en.wikipedia.org/wiki/Topic",
                sourceRank = 0
            ),
            WebSearchEntry(
                title = "DuckDuckGo Entry",
                body = "DuckDuckGo instant answer providing additional context exceeding forty characters.",
                url = "https://duckduckgo.com/topic",
                sourceRank = 1
            )
        )

        val (summary, links) = WebSearchClient.rankAndDedupe(entries)
        assertEquals(2, links.size)
        assertEquals("https://en.wikipedia.org/wiki/Topic", links[0].uri)
        assertEquals(1, links[0].citationIndex)
        assertEquals("https://duckduckgo.com/topic", links[1].uri)
        assertEquals(2, links[1].citationIndex)
        assertTrue(summary.contains("[1]"))
        assertTrue(summary.contains("[2]"))
    }
}
