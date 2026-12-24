package com.shamia.assistant.engine

import androidx.core.text.HtmlCompat
import com.shamia.assistant.model.GroundingLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class WebSearchEntry(
    val title: String,
    val body: String,
    val url: String,
    /** Rank priority: 0 = Wikipedia, 1 = DuckDuckGo, 2 = News */
    val sourceRank: Int
)

object WebSearchClient {

    private const val USER_AGENT = "SHAMIA-Android/1.0 (+local-first-assistant)"
    private const val PER_SOURCE_TIMEOUT_MS = 8_000L
    private const val TOTAL_SEARCH_TIMEOUT_MS = 15_000L
    private const val MIN_BODY_LENGTH = 40

    /**
     * Decodes HTML markup and entities using Android's standard HtmlCompat parser
     * (never hand-rolled entity regex replacement).
     */
    fun decodeHtmlEntities(input: String, collapseNewlines: Boolean = true): String {
        if (input.isEmpty()) return ""
        val sanitized = input.replace(Regex("<(script|style)[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), " ")
        val parsed = runCatching {
            HtmlCompat.fromHtml(sanitized, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
        }.getOrElse {
            sanitized.replace(Regex("<[^>]+>"), " ")
        }
        return if (collapseNewlines) {
            parsed.replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()
        } else {
            parsed.replace('\u00A0', ' ')
                .lines()
                .joinToString("\n") { line -> line.replace(Regex("[ \\t]+"), " ").trimEnd() }
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
        }
    }

    fun normalizeTitle(title: String): String =
        title.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    /**
     * Pure ranking & deduplication pipeline:
     * - Drops entries whose body is shorter than 40 characters
     * - Drops entries with unsafe URL schemes
     * - Deduplicates by normalized title (keeping highest-ranked source)
     * - Orders Wikipedia (0) > DuckDuckGo (1) > News (2)
     * - Assigns 1-based inline citation numbers `[1]`, `[2]`, ...
     */
    fun rankAndDedupe(entries: List<WebSearchEntry>, maxResults: Int = 4): Pair<String, List<GroundingLink>> {
        val valid = entries
            .filter { entry ->
                entry.body.trim().length >= MIN_BODY_LENGTH &&
                    (entry.url.startsWith("https://", ignoreCase = true) ||
                        entry.url.startsWith("http://", ignoreCase = true))
            }
            .sortedBy { it.sourceRank }

        val seenTitles = mutableSetOf<String>()
        val seenUrls = mutableSetOf<String>()
        val chosen = mutableListOf<WebSearchEntry>()

        for (entry in valid) {
            val normTitle = normalizeTitle(entry.title.ifBlank { entry.body.take(40) })
            val normUrl = entry.url.trim().lowercase(Locale.US)
            if (normTitle.isNotEmpty() && !seenTitles.add(normTitle)) continue
            if (!seenUrls.add(normUrl)) continue
            chosen.add(entry)
            if (chosen.size >= maxResults) break
        }

        val links = chosen.mapIndexed { idx, e ->
            GroundingLink(
                title = e.title.ifBlank { "Source ${idx + 1}" },
                uri = e.url,
                citationIndex = idx + 1
            )
        }
        val citedText = chosen.mapIndexed { idx, e ->
            val body = e.body.trim().let {
                if (it.endsWith(".") || it.endsWith("!") || it.endsWith("?")) it else "$it."
            }
            "$body [${idx + 1}]"
        }.joinToString("\n\n")

        return citedText to links
    }

    fun cleanSearchQuery(raw: String): String {
        return raw.trim()
            .replace(
                Regex(
                    "^(?:please\\s+)?(?:can\\s+you\\s+)?(?:search(?:\\s+for)?|research|look\\s+up|find(?:\\s+out)?|tell\\s+me\\s+about|what\\s+is|what\\s+are|who\\s+is|explain|define|google(?:\\s+search)?)\\s+",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .trim('?', '.', '!', ' ')
            .ifBlank { raw.trim() }
    }

    suspend fun searchGoogleAndOpenWeb(query: String): Pair<String, List<GroundingLink>> =
        withContext(Dispatchers.IO) {
            val cleanQuery = cleanSearchQuery(query)
            if (cleanQuery.isEmpty()) return@withContext "" to emptyList()

            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val queryTokens = cleanQuery.lowercase(Locale.US)
                .split(Regex("[^a-z0-9]+"))
                .filter { it.length >= 3 }
                .toSet()

            val collected = java.util.Collections.synchronizedList(mutableListOf<WebSearchEntry>())

            withTimeoutOrNull(TOTAL_SEARCH_TIMEOUT_MS) {
                coroutineScope {
                    val wikiJob = async {
                        withTimeoutOrNull(PER_SOURCE_TIMEOUT_MS) {
                            fetchWikipedia(encoded, queryTokens)
                        }?.let { collected.addAll(it) }
                    }

                    val ddgJob = async {
                        withTimeoutOrNull(PER_SOURCE_TIMEOUT_MS) {
                            fetchDuckDuckGo(encoded, cleanQuery)
                        }?.let { collected.addAll(it) }
                    }

                    val wantsNews = Regex("\\b(news|latest|today|headline|breaking|2025|2026|update|score|match|price|weather)\\b", RegexOption.IGNORE_CASE)
                        .containsMatchIn(query)
                    val newsJob = async {
                        if (!wantsNews) return@async
                        withTimeoutOrNull(PER_SOURCE_TIMEOUT_MS) {
                            fetchNewsRss(encoded, queryTokens)
                        }?.let { collected.addAll(it) }
                    }

                    wikiJob.await()
                    ddgJob.await()
                    newsJob.await()
                }
            }

            // Return partial results even if total budget elapsed
            rankAndDedupe(collected.toList())
        }

    private fun fetchWikipedia(encoded: String, queryTokens: Set<String>): List<WebSearchEntry> {
        val out = mutableListOf<WebSearchEntry>()
        runCatching {
            val url = URL(
                "https://en.wikipedia.org/w/api.php?action=query&prop=extracts&exintro=1&explaintext=1&exsentences=4&generator=search&gsrsearch=$encoded&gsrlimit=3&format=json"
            )
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 6000
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                if (conn.responseCode == 200) {
                    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val pages = json.optJSONObject("query")?.optJSONObject("pages") ?: return@runCatching
                    val keys = pages.keys()
                    while (keys.hasNext()) {
                        val page = pages.optJSONObject(keys.next()) ?: continue
                        val title = decodeHtmlEntities(page.optString("title"))
                        val extract = decodeHtmlEntities(page.optString("extract"))
                        val pageId = page.optLong("pageid")
                        val titleLower = title.lowercase(Locale.US)
                        val extractLower = extract.lowercase(Locale.US)
                        val relevant = queryTokens.isEmpty() ||
                            queryTokens.any { tok -> titleLower.contains(tok) } ||
                            (queryTokens.size >= 2 && queryTokens.count { tok -> extractLower.contains(tok) } >= 2)
                        if (pageId > 0L && title.isNotEmpty() && extract.length >= MIN_BODY_LENGTH && relevant) {
                            out.add(
                                WebSearchEntry(
                                    title = title,
                                    body = extract,
                                    url = "https://en.wikipedia.org/?curid=$pageId",
                                    sourceRank = 0
                                )
                            )
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
        return out
    }

    private fun fetchDuckDuckGo(encoded: String, cleanQuery: String): List<WebSearchEntry> {
        val out = mutableListOf<WebSearchEntry>()
        runCatching {
            val url = URL("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 6000
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                if (conn.responseCode == 200) {
                    val ddg = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val abstractText = decodeHtmlEntities(ddg.optString("AbstractText"))
                    val abstractUrl = ddg.optString("AbstractURL").trim()
                    val heading = decodeHtmlEntities(ddg.optString("Heading"))
                    if (abstractText.length >= MIN_BODY_LENGTH &&
                        (abstractUrl.startsWith("http://", true) || abstractUrl.startsWith("https://", true))
                    ) {
                        out.add(
                            WebSearchEntry(
                                title = heading.ifEmpty { cleanQuery },
                                body = abstractText,
                                url = abstractUrl,
                                sourceRank = 1
                            )
                        )
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
        return out
    }

    private fun fetchNewsRss(encoded: String, queryTokens: Set<String>): List<WebSearchEntry> {
        val out = mutableListOf<WebSearchEntry>()
        runCatching {
            val url = URL("https://news.google.com/rss/search?q=$encoded&hl=en-US&gl=US&ceid=US:en")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 6000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Cache-Control", "no-cache")
            }
            try {
                if (conn.responseCode == 200) {
                    val xml = conn.inputStream.bufferedReader().use { it.readText() }
                    Regex("<item>([\\s\\S]*?)</item>").findAll(xml).take(4).forEach { match ->
                        val block = match.groupValues[1]
                        val rawTitle = Regex("<title>([\\s\\S]*?)</title>").find(block)?.groupValues?.get(1)
                            ?.replace(Regex("<!\\[CDATA\\[(.*?)\\]\\]>"), "$1").orEmpty()
                        val rawDesc = Regex("<description>([\\s\\S]*?)</description>").find(block)?.groupValues?.get(1)
                            ?.replace(Regex("<!\\[CDATA\\[(.*?)\\]\\]>"), "$1").orEmpty()
                        val cleanTitle = decodeHtmlEntities(rawTitle).replace(Regex("\\s+-\\s+[^-]+$"), "").trim()
                        val cleanDesc = decodeHtmlEntities(rawDesc).ifBlank { cleanTitle }
                        val rawLink = Regex("<link>([\\s\\S]*?)</link>").find(block)?.groupValues?.get(1)?.trim().orEmpty()
                        val link = decodeHtmlEntities(rawLink).trim()
                        val hasSafeScheme = link.startsWith("http://", true) || link.startsWith("https://", true)
                        val lowerTitle = cleanTitle.lowercase(Locale.US)
                        val relevant = queryTokens.isEmpty() || queryTokens.all { lowerTitle.contains(it) } ||
                            (queryTokens.size >= 2 && queryTokens.count { lowerTitle.contains(it) } >= 2)
                        if (cleanDesc.length >= MIN_BODY_LENGTH && hasSafeScheme && relevant) {
                            out.add(
                                WebSearchEntry(
                                    title = cleanTitle,
                                    body = cleanDesc,
                                    url = link,
                                    sourceRank = 2
                                )
                            )
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
        return out
    }

    fun synthesizeConstructiveAnswer(
        userQuery: String,
        searchContext: String,
        addressAs: String
    ): String {
        val cleanParagraphs = decodeHtmlEntities(searchContext, collapseNewlines = false)
            .split(Regex("\\n{2,}|\\s*\\|\\s*"))
            .map { it.trim().removePrefix("•").trim() }
            .filter { it.length >= MIN_BODY_LENGTH }
            .distinct()

        if (cleanParagraphs.isEmpty()) return ""

        val primary = cleanParagraphs.first()
        val secondary = cleanParagraphs.drop(1).firstOrNull()

        return buildString {
            append(primary)
            if (!primary.endsWith(".") && !primary.endsWith("!") && !primary.endsWith("?") && !primary.endsWith("]")) {
                append(".")
            }
            if (!secondary.isNullOrBlank() && secondary.length >= MIN_BODY_LENGTH) {
                append("\n\n")
                append(secondary)
                if (!secondary.endsWith(".") && !secondary.endsWith("!") && !secondary.endsWith("?") && !secondary.endsWith("]")) {
                    append(".")
                }
            }
        }.trim()
    }
}
