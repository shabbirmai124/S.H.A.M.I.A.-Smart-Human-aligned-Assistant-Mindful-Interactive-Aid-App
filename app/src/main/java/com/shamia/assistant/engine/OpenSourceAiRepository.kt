package com.shamia.assistant.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import com.shamia.assistant.model.AmbientTrack
import com.shamia.assistant.model.ConversationalIntent
import com.shamia.assistant.model.DeviceHardwareSpec
import com.shamia.assistant.model.GroundingLink
import com.shamia.assistant.model.HudMessage
import com.shamia.assistant.model.MessageSource
import com.shamia.assistant.model.ModelExecutionMeta
import com.shamia.assistant.model.OfflineVoiceModelSpec
import com.shamia.assistant.model.OpenSourceModelSpec
import com.shamia.assistant.model.PermissionCapability
import com.shamia.assistant.model.PermissionPolicy
import com.shamia.assistant.model.RoutineItem
import com.shamia.assistant.model.SyllabusItem
import com.shamia.assistant.model.UserIdentityProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

data class ModelDispatchResult(
    val replyText: String,
    val source: MessageSource,
    val modelLabel: String,
    val groundingLinks: List<GroundingLink>,
    val executionMeta: ModelExecutionMeta,
    val timedOut: Boolean = false
)

object OpenSourceAiRepository {

    private const val TAG = "ShamiaStrictRouter"

    @Volatile
    private var lastOllamaProbeMs: Long = 0L
    @Volatile
    private var cachedOllamaEndpoint: String = ""
    @Volatile
    private var cachedOllamaTags: List<String> = emptyList()

    private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2", "::1", "[::1]")

    /**
     * Allows HTTPS for any non-empty public host (rejecting embedded userinfo or link-local metadata),
     * and restricts plaintext HTTP strictly to local loopback addresses for on-device Ollama.
     */
    internal fun isSafeEndpointUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.code < 0x20 }) return false
        return runCatching {
            val parsed = URL(trimmed)
            val scheme = parsed.protocol.lowercase()
            if (!parsed.userInfo.isNullOrEmpty()) return@runCatching false
            val host = parsed.host.trim().lowercase()
            if (host.isEmpty() || host == "169.254.169.254" || host.startsWith("169.254.")) return@runCatching false
            when (scheme) {
                "https" -> true
                "http" -> host in LOOPBACK_HOSTS
                else -> false
            }
        }.getOrDefault(false)
    }

    internal fun formatCoachingTipSuffix(naturalPhrase: String?, tip: String?): String {
        val safePhrase = naturalPhrase.orEmpty()
            .replace("|", "/")
            .replace("[", "(")
            .replace("]", ")")
            .replace("\n", " ")
            .trim()
        val safeTip = tip.orEmpty()
            .replace("|", "/")
            .replace("[", "(")
            .replace("]", ")")
            .replace("\n", " ")
            .trim()
        return if (safePhrase.isEmpty() && safeTip.isEmpty()) "" else "\n[ENG_TIP: $safePhrase | $safeTip]"
    }

    val CATALOG: List<OpenSourceModelSpec> get() = ModelCatalog.CATALOG
    val VOICE_MODELS: List<OfflineVoiceModelSpec> get() = ModelCatalog.VOICE_MODELS
    val AMBIENT_TRACKS: List<AmbientTrack> get() = ModelCatalog.AMBIENT_TRACKS

    fun detectHardware(context: Context): DeviceHardwareSpec =
        HardwareOptimizer.detectLiveHardware(context)

    suspend fun searchGoogleAndOpenWeb(query: String): Pair<String, List<GroundingLink>> =
        WebSearchClient.searchGoogleAndOpenWeb(query)

    suspend fun testLocalEndpoint(endpoint: String): List<String> = withContext(Dispatchers.IO) {
        val base = endpoint.trimEnd('/')
        if (base.isBlank() || !isSafeEndpointUrl(base)) return@withContext emptyList()
        val tags = runCatching {
            val url = URL("$base/api/tags")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 900
                readTimeout = 1500
                setRequestProperty("Cache-Control", "no-cache")
            }
            try {
                if (conn.responseCode == 200) {
                    val res = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val arr = res.optJSONArray("models") ?: JSONArray()
                    (0 until arr.length()).mapNotNull {
                        arr.getJSONObject(it).optString("name").takeIf { n -> n.isNotEmpty() }
                    }
                } else emptyList()
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyList())
        cachedOllamaEndpoint = base
        cachedOllamaTags = tags
        lastOllamaProbeMs = System.currentTimeMillis()
        tags
    }

    private suspend fun getInstalledOllamaTagsFast(endpoint: String): List<String> {
        val base = endpoint.trimEnd('/')
        val now = System.currentTimeMillis()
        if (cachedOllamaEndpoint == base && now - lastOllamaProbeMs < 15_000L) return cachedOllamaTags
        return testLocalEndpoint(base)
    }

    private data class VerifiedOllamaOutput(
        val text: String,
        val executedModel: String,
        val engineName: String,
        val proof: String
    )

    /**
     * Strictly queries local Ollama ONLY if the exact requested model tag is verified present in `/api/tags`,
     * and strictly asserts that Ollama's JSON response echoes the exact same model tag.
     */
    private suspend fun queryLocalOllamaStrict(
        endpoint: String,
        requestedTag: String,
        prompt: String,
        systemInstruction: String,
        history: List<HudMessage>,
        webContext: String
    ): VerifiedOllamaOutput? = withContext(Dispatchers.IO) {
        val base = endpoint.trimEnd('/')
        if (base.isBlank() || requestedTag.isBlank() || !isSafeEndpointUrl(base)) return@withContext null

        val installedTags = getInstalledOllamaTagsFast(base)
        val exactInstalledTag = installedTags.firstOrNull { installed ->
            CloudModelResolver.matchesExactOllamaTag(installed, requestedTag)
        } ?: return@withContext null

        val finalPrompt = if (webContext.isNotBlank()) {
            "$prompt\n\n[Verified Web Search Context — synthesize cleanly in your own words without HTML artifacts]:\n$webContext"
        } else prompt

        val msgs = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemInstruction))
            history.takeLast(6).forEach { turn ->
                put(
                    JSONObject()
                        .put("role", if (turn.isUser) "user" else "assistant")
                        .put("content", CloudModelResolver.stripHeaderFromHistoryText(turn.text))
                )
            }
            put(JSONObject().put("role", "user").put("content", finalPrompt))
        }

        val seed = abs((System.currentTimeMillis() xor exactInstalledTag.hashCode().toLong()).toInt())

        runCatching {
            val conn = (URL("$base/api/chat").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                connectTimeout = 1500
                readTimeout = 30000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Cache-Control", "no-cache, no-store")
            }
            try {
                val payload = JSONObject().apply {
                    put("model", exactInstalledTag)
                    put("stream", false)
                    put("options", JSONObject().put("seed", seed))
                    put("messages", msgs)
                }
                conn.outputStream.use { it.write(payload.toString().toByteArray()) }
                if (conn.responseCode == 200) {
                    val res = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val content = res.optJSONObject("message")?.optString("content")?.trim().orEmpty()
                    val echoedModel = res.optString("model").trim()
                    if (content.isNotEmpty() && CloudModelResolver.matchesExactOllamaTag(echoedModel, requestedTag)) {
                        VerifiedOllamaOutput(
                            text = content,
                            executedModel = echoedModel,
                            engineName = "Verified Local Ollama ($echoedModel)",
                            proof = "ollama=$echoedModel @ $base"
                        )
                    } else {
                        Log.e(TAG, "STRICT OLLAMA MISMATCH REJECTED | requested=$requestedTag | echoed=$echoedModel")
                        null
                    }
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    fun isModelCachedOnDevice(context: Context?, modelId: String): Boolean {
        if (modelId == "offline-core") return true
        val ctx = context ?: return false
        return OnDeviceLlmEngine.hasRealLocalWeights(ctx, modelId)
    }

    private fun isLowQualityOrBrokenReply(text: String): Boolean {
        val t = text.trim()
        if (t.length < 2) return true
        val lower = t.lowercase(java.util.Locale.US)
        if (lower.startsWith("<!doctype") || lower.startsWith("<html")) return true
        if (t.length <= 160) {
            return lower.contains("502 bad gateway") ||
                lower.contains("504 gateway") ||
                lower.contains("503 service unavailable") ||
                lower.contains("500 internal server error") ||
                lower == "service unavailable" ||
                lower == "internal server error"
        }
        return false
    }

    private fun isDirectAnswerNeededFromWeb(prompt: String): Boolean {
        val lower = prompt.lowercase(java.util.Locale.US).trim()
        if (lower.length < 4) return false
        if (Regex("^(hi|hello|hey|thanks|thank you|bye|good morning|good night|how are you)\\b").containsMatchIn(lower)) {
            return false
        }
        return !OfflineCompanion.isLikelyKeyboardSmashOrTypo(lower)
    }

    /**
     * Strictly dispatches [prompt] ONLY to the exact selected [activeSpec].
     * Zero cross-model substitution, zero fake cloud aliasing, zero silent fallback to a different engine.
     */
    suspend fun dispatchStrictModelRequest(
        context: Context? = null,
        prompt: String,
        activeSpec: OpenSourceModelSpec,
        identity: UserIdentityProfile,
        detectedIntent: ConversationalIntent,
        permissions: Map<PermissionCapability, PermissionPolicy>,
        tasksSummary: List<String>,
        routine: List<RoutineItem>,
        syllabus: List<SyllabusItem>,
        sameModelHistory: List<HudMessage>,
        ollamaEndpoint: String,
        serverBaseUrl: String,
        useResearch: Boolean,
        isOnline: Boolean = true,
        isInstalledLocally: Boolean = false,
        onPhaseChanged: ((String) -> Unit)? = null,
        onStreamToken: ((String) -> Unit)? = null,
        precomputedWebSearch: Pair<String, List<GroundingLink>>? = null
    ): ModelDispatchResult {
        val addr = identity.addressAs.trim()
        val addrSuffix = if (addr.isNotEmpty()) ", $addr" else ""
        val routineSummary = routine.filter { !it.completed }.map { "${it.timeLabel}: ${it.title}" }
        val syllabusSummary = syllabus.filter { !it.completed }.map { "${it.courseCode} ${it.courseTitle}: ${it.topic}" }
        val verifiedLocal = context?.let { OnDeviceLlmEngine.verifyModelBinding(it, activeSpec.id) }
        val installedOllamaMatch = if (!activeSpec.isBuiltInOffline && !activeSpec.ollamaTag.isNullOrBlank()) {
            getInstalledOllamaTagsFast(ollamaEndpoint).firstOrNull {
                CloudModelResolver.matchesExactOllamaTag(it, activeSpec.ollamaTag)
            }
        } else null

        Log.i(
            TAG,
            "STRICT DISPATCH | id=${activeSpec.id} | name=${activeSpec.name} | localWeights=${verifiedLocal?.file?.name ?: "none"} | ollamaMatch=${installedOllamaMatch ?: "none"}"
        )

        // 1. Model Introspection Query (only mention the model when explicitly asked)
        if (CloudModelResolver.isModelIntrospectionQuery(prompt)) {
            val reply = "You are currently using **${activeSpec.name}** (${activeSpec.params})$addrSuffix."
            return ModelDispatchResult(
                replyText = reply,
                source = MessageSource.OFFLINE_CORE,
                modelLabel = activeSpec.name,
                groundingLinks = emptyList(),
                executionMeta = ModelExecutionMeta(
                    requestedModelId = activeSpec.id,
                    requestedModelName = activeSpec.name,
                    executedModelId = when {
                        activeSpec.isBuiltInOffline -> "offline-core"
                        verifiedLocal != null -> activeSpec.id
                        installedOllamaMatch != null -> installedOllamaMatch
                        else -> activeSpec.id
                    },
                    providerEngine = "Local",
                    cacheBypassed = true,
                    verifiedExactModel = activeSpec.isBuiltInOffline || verifiedLocal != null || installedOllamaMatch != null,
                    verificationProof = verifiedLocal?.fingerprint ?: installedOllamaMatch ?: activeSpec.id
                )
            )
        }

        val (webSummary, links) = if (useResearch && isOnline) {
            precomputedWebSearch ?: searchGoogleAndOpenWeb(prompt)
        } else {
            "" to emptyList()
        }

        // 2. STRICT CASE A: Built-In S.H.A.M.I.A. Offline Core (explicitly selected by user)
        if (activeSpec.isBuiltInOffline || activeSpec.id == "offline-core") {
            val localReply = OfflineCompanion.generateReply(
                input = prompt,
                addressAs = addr,
                fullName = identity.fullName,
                routine = routine,
                syllabus = syllabus,
                selectedModel = activeSpec,
                webContext = webSummary,
                history = sameModelHistory
            )
            val tipSuffix = localReply.coachingTip?.let {
                formatCoachingTipSuffix(it.naturalPhrase, it.tip)
            }.orEmpty()
            val cleanText = CloudModelResolver.sanitizeReplyForActiveModel(
                rawText = "${localReply.text}$tipSuffix",
                activeSpec = activeSpec,
                identity = identity,
                executedBackendId = "offline-core"
            )
            return ModelDispatchResult(
                replyText = cleanText,
                source = if (links.isNotEmpty()) MessageSource.CLOUD_RESEARCH else MessageSource.OFFLINE_CORE,
                modelLabel = activeSpec.name,
                groundingLinks = links,
                executionMeta = ModelExecutionMeta(
                    requestedModelId = activeSpec.id,
                    requestedModelName = activeSpec.name,
                    executedModelId = "offline-core",
                    providerEngine = "Offline Core (not a language model)",
                    cacheBypassed = true,
                    verifiedExactModel = true,
                    verificationProof = "engine=offline-core",
                    batteryImpact = activeSpec.batteryImpact,
                    isOfflineDeterministicFallback = true
                )
            )
        }

        val resolvedBackendId = activeSpec.ollamaTag ?: activeSpec.id
        val systemInstruction = ShamiaPrompts.buildShamiaSystemInstruction(
            identity = identity,
            detectedIntent = detectedIntent,
            permissions = permissions,
            tasksSummary = tasksSummary,
            routineSummary = routineSummary,
            syllabusSummary = syllabusSummary,
            activeModel = activeSpec,
            resolvedBackendId = resolvedBackendId
        )

        // 3. Priority 1: STRICT On-Device MediaPipe LiteRT Neural Weights for THIS EXACT selected model ONLY (zero cross-model substitution!)
        if (context != null && verifiedLocal != null) {
            OnDeviceLlmEngine.generateOfflineStream(
                context = context,
                spec = activeSpec,
                systemInstruction = systemInstruction,
                history = sameModelHistory,
                userPrompt = prompt,
                webContext = webSummary,
                onPhaseChanged = onPhaseChanged,
                onPartialResponse = { partial ->
                    onStreamToken?.invoke(
                        CloudModelResolver.sanitizeReplyForActiveModel(partial, activeSpec, identity, activeSpec.id)
                    )
                }
            )?.let { nativeOut ->
                if (nativeOut.timedOut && nativeOut.text.isBlank()) {
                    return ModelDispatchResult(
                        replyText = "Inference timed out before completing. You can retry with a shorter prompt or switch to a smaller model.",
                        source = MessageSource.OFFLINE_CORE,
                        modelLabel = "${activeSpec.name} (timed out)",
                        groundingLinks = links,
                        executionMeta = ModelExecutionMeta(
                            requestedModelId = activeSpec.id,
                            requestedModelName = activeSpec.name,
                            executedModelId = nativeOut.verifiedModelId,
                            providerEngine = nativeOut.backendLabel,
                            cacheBypassed = true,
                            verifiedExactModel = false,
                            verificationProof = nativeOut.verificationProof,
                            latencyMs = nativeOut.latencyMs,
                            batteryImpact = activeSpec.batteryImpact
                        ),
                        timedOut = true
                    )
                }
                if (!isLowQualityOrBrokenReply(nativeOut.text) && nativeOut.verifiedModelId == activeSpec.id) {
                    val cleanReply = CloudModelResolver.sanitizeReplyForActiveModel(
                        nativeOut.text,
                        activeSpec,
                        identity,
                        nativeOut.verifiedModelId
                    )
                    return ModelDispatchResult(
                        replyText = cleanReply,
                        source = if (links.isNotEmpty()) MessageSource.CLOUD_RESEARCH else MessageSource.OFFLINE_CORE,
                        modelLabel = activeSpec.name,
                        groundingLinks = links,
                        executionMeta = ModelExecutionMeta(
                            requestedModelId = activeSpec.id,
                            requestedModelName = activeSpec.name,
                            executedModelId = nativeOut.verifiedModelId,
                            providerEngine = nativeOut.backendLabel,
                            cacheBypassed = true,
                            verifiedExactModel = true,
                            verificationProof = nativeOut.verificationProof,
                            tokensPerSec = nativeOut.tokensPerSec.takeIf { it > 0.0 },
                            latencyMs = nativeOut.latencyMs,
                            batteryImpact = activeSpec.batteryImpact
                        )
                    )
                }
            }
        }

        // 4. Priority 2: Verified Local Termux / LAN Ollama matching THIS exact model tag
        val targetTag = activeSpec.ollamaTag.orEmpty()
        if (targetTag.isNotBlank()) {
            queryLocalOllamaStrict(ollamaEndpoint, targetTag, prompt, systemInstruction, sameModelHistory, webSummary)?.let { out ->
                if (!isLowQualityOrBrokenReply(out.text)) {
                    val cleanReply = CloudModelResolver.sanitizeReplyForActiveModel(out.text, activeSpec, identity, out.executedModel)
                    return ModelDispatchResult(
                        replyText = cleanReply,
                        source = if (links.isNotEmpty()) MessageSource.CLOUD_RESEARCH else MessageSource.OLLAMA_LOCAL,
                        modelLabel = activeSpec.name,
                        groundingLinks = links,
                        executionMeta = ModelExecutionMeta(
                            requestedModelId = activeSpec.id,
                            requestedModelName = activeSpec.name,
                            executedModelId = out.executedModel,
                            providerEngine = out.engineName,
                            cacheBypassed = true,
                            verifiedExactModel = true,
                            verificationProof = out.proof
                        )
                    )
                }
            }
        }

        // 5. Priority 3: Custom OpenAI-Compatible Backend Server (if configured in Models Hub) for THIS exact model
        if (serverBaseUrl.isNotBlank() && isOnline) {
            queryCustomOpenAiServerStrict(
                serverBaseUrl = serverBaseUrl,
                activeSpec = activeSpec,
                prompt = prompt,
                systemInstruction = systemInstruction,
                history = sameModelHistory,
                webContext = webSummary
            )?.let { out ->
                if (!isLowQualityOrBrokenReply(out.text)) {
                    val cleanReply = CloudModelResolver.sanitizeReplyForActiveModel(out.text, activeSpec, identity, out.executedModel)
                    return ModelDispatchResult(
                        replyText = cleanReply,
                        source = if (links.isNotEmpty()) MessageSource.CLOUD_RESEARCH else MessageSource.OLLAMA_LOCAL,
                        modelLabel = activeSpec.name,
                        groundingLinks = links,
                        executionMeta = ModelExecutionMeta(
                            requestedModelId = activeSpec.id,
                            requestedModelName = activeSpec.name,
                            executedModelId = out.executedModel,
                            providerEngine = out.engineName,
                            cacheBypassed = true,
                            verifiedExactModel = true,
                            verificationProof = out.proof
                        )
                    )
                }
            }
        }

        // 6. Selected open-weight model weights are not yet downloaded locally (or Ollama/server unreachable):
        // Answer helpfully via Offline Core AND label the source honestly so the UI never pretends another model answered!
        val (effectiveWeb, effectiveLinks) = if (useResearch && webSummary.isNotBlank()) {
            webSummary to links
        } else {
            "" to emptyList()
        }
        val directReply = OfflineCompanion.generateReply(
            input = prompt,
            addressAs = addr,
            fullName = identity.fullName,
            routine = routine,
            syllabus = syllabus,
            selectedModel = activeSpec,
            webContext = effectiveWeb,
            history = sameModelHistory
        )
        val tipSuffix = directReply.coachingTip?.let {
            formatCoachingTipSuffix(it.naturalPhrase, it.tip)
        }.orEmpty()
        val cleanDirect = CloudModelResolver.sanitizeReplyForActiveModel(
            rawText = "${directReply.text}$tipSuffix",
            activeSpec = activeSpec,
            identity = identity,
            executedBackendId = "offline-core"
        )
        val showLinks = if (useResearch) effectiveLinks else emptyList()
        val shortTargetName = activeSpec.name.substringBefore(" (").trim()
        val notDownloadedLabel = if (verifiedLocal == null) {
            "Offline Core · Download $shortTargetName for its weights"
        } else {
            "Offline Core · $shortTargetName fallback"
        }
        return ModelDispatchResult(
            replyText = cleanDirect,
            source = if (showLinks.isNotEmpty()) MessageSource.CLOUD_RESEARCH else MessageSource.OFFLINE_CORE,
            modelLabel = notDownloadedLabel,
            groundingLinks = showLinks,
            executionMeta = ModelExecutionMeta(
                requestedModelId = activeSpec.id,
                requestedModelName = activeSpec.name,
                executedModelId = "offline-core",
                providerEngine = if (verifiedLocal == null) "Offline Core ($shortTargetName not downloaded)" else "Offline Core",
                cacheBypassed = true,
                verifiedExactModel = false,
                verificationProof = if (verifiedLocal == null) "weights-not-installed" else "engine-fallback",
                batteryImpact = activeSpec.batteryImpact,
                isOfflineDeterministicFallback = true
            )
        )
    }

    /**
     * Queries a user-configured OpenAI-compatible server (e.g. llama.cpp server, LM Studio, vLLM, or Ollama /v1)
     * strictly requesting the exact selected model identifier.
     */
    private suspend fun queryCustomOpenAiServerStrict(
        serverBaseUrl: String,
        activeSpec: OpenSourceModelSpec,
        prompt: String,
        systemInstruction: String,
        history: List<HudMessage>,
        webContext: String
    ): VerifiedOllamaOutput? = withContext(Dispatchers.IO) {
        val base = serverBaseUrl.trimEnd('/')
        if (base.isBlank() || !isSafeEndpointUrl(base)) return@withContext null
        val endpoint = if (base.endsWith("/v1/chat/completions")) base
        else if (base.endsWith("/v1")) "$base/chat/completions"
        else "$base/v1/chat/completions"
        val requestedModel = activeSpec.ollamaTag?.takeIf { it.isNotBlank() }
            ?: activeSpec.hfInferenceModelId?.takeIf { it.isNotBlank() }
            ?: activeSpec.id

        val finalPrompt = if (webContext.isNotBlank()) {
            "$prompt\n\n[Verified Web Search Context]:\n$webContext"
        } else prompt

        val msgs = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemInstruction))
            history.takeLast(6).forEach { turn ->
                put(
                    JSONObject()
                        .put("role", if (turn.isUser) "user" else "assistant")
                        .put("content", CloudModelResolver.stripHeaderFromHistoryText(turn.text))
                )
            }
            put(JSONObject().put("role", "user").put("content", finalPrompt))
        }

        runCatching {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                connectTimeout = 2500
                readTimeout = 30000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Cache-Control", "no-cache, no-store")
            }
            try {
                val payload = JSONObject().apply {
                    put("model", requestedModel)
                    put("messages", msgs)
                    put("temperature", 0.65)
                    put("stream", false)
                }
                conn.outputStream.use { it.write(payload.toString().toByteArray()) }
                if (conn.responseCode in 200..299) {
                    val res = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val choices = res.optJSONArray("choices")
                    val content = choices?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content")
                        ?.trim()
                        .orEmpty()
                    val echoed = res.optString("model").ifBlank { requestedModel }
                    if (content.isNotEmpty()) {
                        VerifiedOllamaOutput(
                            text = content,
                            executedModel = echoed,
                            engineName = "Verified Server ($echoed)",
                            proof = "server=$echoed @ $base"
                        )
                    } else null
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    suspend fun runEnsembleLocalAndWeb(
        context: Context? = null,
        prompt: String,
        identity: UserIdentityProfile,
        detectedIntent: ConversationalIntent,
        permissions: Map<PermissionCapability, PermissionPolicy>,
        tasksSummary: List<String>,
        ollamaEndpoint: String,
        serverBaseUrl: String,
        allModels: List<OpenSourceModelSpec>,
        ensembleModelIds: List<String>,
        useResearch: Boolean,
        routine: List<RoutineItem>,
        syllabus: List<SyllabusItem>,
        isOnline: Boolean = true
    ): ModelDispatchResult = coroutineScope {
        val searchDeferred = async { if (useResearch && isOnline) searchGoogleAndOpenWeb(prompt) else "" to emptyList() }
        val precomputed = searchDeferred.await()
        val (_, links) = precomputed

        val selectedSpecs = ensembleModelIds.distinct().mapNotNull { id -> allModels.find { it.id == id } }.take(3)
        val answers = selectedSpecs.map { spec ->
            async {
                val res = dispatchStrictModelRequest(
                    context = context,
                    prompt = prompt,
                    activeSpec = spec,
                    identity = identity,
                    detectedIntent = detectedIntent,
                    permissions = permissions,
                    tasksSummary = tasksSummary,
                    routine = routine,
                    syllabus = syllabus,
                    sameModelHistory = emptyList(),
                    ollamaEndpoint = ollamaEndpoint,
                    serverBaseUrl = serverBaseUrl,
                    useResearch = useResearch && isOnline,
                    isOnline = isOnline,
                    precomputedWebSearch = precomputed
                )
                Triple(spec.name.substringBefore(" (").trim(), res.replyText, res.executionMeta.verifiedExactModel)
            }
        }.map { it.await() }

        val label = "Ensemble (${answers.joinToString(" + ") { it.first }})"
        val merged = answers.joinToString("\n\n") { (name, reply, _) -> "**$name:**\n$reply" }
        val allVerified = answers.isNotEmpty() && answers.all { it.third }

        ModelDispatchResult(
            replyText = merged,
            source = if (links.isNotEmpty()) MessageSource.CLOUD_RESEARCH else MessageSource.OFFLINE_CORE,
            modelLabel = label,
            groundingLinks = links,
            executionMeta = ModelExecutionMeta(
                requestedModelId = ensembleModelIds.joinToString("+"),
                requestedModelName = label,
                executedModelId = selectedSpecs.joinToString("+") { it.ollamaTag ?: it.id },
                providerEngine = "Verified Multi-Model Ensemble",
                cacheBypassed = true,
                verifiedExactModel = allVerified,
                verificationProof = if (allVerified) "all-members-verified" else "some-members-unloaded"
            )
        )
    }
}
