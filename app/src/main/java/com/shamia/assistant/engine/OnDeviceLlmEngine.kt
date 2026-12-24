package com.shamia.assistant.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.shamia.assistant.model.HudMessage
import com.shamia.assistant.model.OpenSourceModelSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class VerifiedLocalWeights(
    val modelId: String,
    val file: File,
    val sizeMb: Long,
    val fingerprint: String,
    val sourceLabel: String
)

data class VerifiedNativeOutput(
    val text: String,
    val backendLabel: String,
    val verifiedModelId: String,
    val weightsFileName: String,
    val weightsSizeMb: Long,
    val verificationProof: String,
    val tokensPerSec: Double = 0.0,
    val latencyMs: Long = 0L,
    val timedOut: Boolean = false
)

data class LlmRuntimeSnapshot(
    val loadedModelId: String? = null,
    val loadingModelId: String? = null,
    val backendLabel: String = "",
    val lastLoadMs: Long = 0L,
    val lastFallbackMessage: String? = null,
    val lastLoadError: String? = null
)

/**
 * On-device LLM runtime backed by MediaPipe GenAI / LiteRT.
 * Guarantees:
 * - Strict modelId allowlist regex `^[a-z0-9._-]+$` and canonicalized directory containment.
 * - OOM guard requiring available RAM >= modelBytes * 1.3 before native load.
 * - Per-request LlmInferenceSession always closed in `finally`; engine nulled on model switch.
 * - Configurable inference timeout (default 60s) with cooperative cancellation.
 * - Emits GPU->CPU fallback events for UI snackbar reporting and logging.
 */
object OnDeviceLlmEngine {

    private const val TAG = "ShamiaOnDeviceLLM"
    private const val MIN_REAL_MODEL_BYTES = 10L * 1024L * 1024L
    const val DEFAULT_INFERENCE_TIMEOUT_MS = 60_000L
    private const val MAX_TOKEN_STALL_MS = 35_000L
    const val OOM_RAM_MULTIPLIER = 1.3

    private val MODEL_ID_REGEX = Regex("^[a-z0-9._-]+$")

    private val engineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "shamia-local-llm").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    private data class CachedBinding(
        val canonicalPath: String,
        val length: Long,
        val lastModified: Long,
        val verified: VerifiedLocalWeights
    )

    private val bindingCache = ConcurrentHashMap<String, CachedBinding>()
    private val gpuUnsupportedModels = ConcurrentHashMap.newKeySet<String>()
    private val mutex = Mutex()

    private val _runtimeState = MutableStateFlow(LlmRuntimeSnapshot())
    val runtimeState: StateFlow<LlmRuntimeSnapshot> = _runtimeState.asStateFlow()

    private val _fallbackEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val fallbackEvents: SharedFlow<String> = _fallbackEvents.asSharedFlow()

    @Volatile
    private var loadedModelId: String? = null
    @Volatile
    private var loadedModelPath: String? = null
    @Volatile
    private var activeBackendLabel: String = "CPU"
    @Volatile
    private var nativeLibUnavailable: Boolean = false
    @Volatile
    private var lastEngineInitError: String? = null
    private var llmInference: LlmInference? = null

    @Volatile
    private var activeSession: LlmInferenceSession? = null
    private val cancelledFlag = AtomicBoolean(false)
    private val generatingFlag = AtomicBoolean(false)
    private val activeSessionCount = AtomicInteger(0)
    private val lastCancelTimestampMs = AtomicLong(0L)

    @Volatile
    var inferenceTimeoutMs: Long = DEFAULT_INFERENCE_TIMEOUT_MS

    /**
     * Validates model IDs against path traversal and unexpected characters.
     */
    fun isValidModelId(modelId: String): Boolean {
        if (modelId.isBlank() || modelId.length > 96) return false
        if (modelId == "." || modelId == ".." || modelId.contains("..")) return false
        return MODEL_ID_REGEX.matches(modelId)
    }

    /**
     * Resolves a canonicalized directory strictly inside `filesDir/models/`.
     */
    fun resolveSafeModelDir(filesDir: File, modelId: String): File? {
        if (!isValidModelId(modelId)) return null
        return runCatching {
            val modelsRoot = File(filesDir, "models").canonicalFile
            val candidate = File(modelsRoot, modelId).canonicalFile
            if (candidate.path.startsWith(modelsRoot.path + File.separator)) candidate else null
        }.getOrNull()
    }

    /**
     * Pure OOM guard math: requires available system RAM >= modelSizeBytes * 1.3.
     */
    fun hasSufficientRamForModel(availRamBytes: Long, modelBytes: Long): Boolean {
        if (modelBytes <= 0L) return true
        val required = (modelBytes.toDouble() * OOM_RAM_MULTIPLIER).toLong()
        return availRamBytes >= required
    }

    fun currentActiveSessionCount(): Int = activeSessionCount.get()

    fun invalidateCache(modelId: String? = null) {
        if (modelId == null) bindingCache.clear() else bindingCache.remove(modelId)
    }

    fun computeFastFingerprint(file: File): String {
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(file.length().toString().toByteArray())
            val buf = ByteArray(128 * 1024)
            var remaining = 1024L * 1024L
            FileInputStream(file).use { fis ->
                while (remaining > 0) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val read = fis.read(buf, 0, toRead)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                    remaining -= read
                }
            }
            digest.digest().take(8).joinToString("") { "%02x".format(it) }
        }.getOrDefault("size-${file.length()}")
    }

    fun verifyModelBinding(context: Context, modelId: String): VerifiedLocalWeights? {
        if (!isValidModelId(modelId)) {
            Log.w(TAG, "Rejected unsafe modelId: $modelId")
            return null
        }
        val cached = bindingCache[modelId]
        if (cached != null) {
            val f = cached.verified.file
            if (f.isFile && f.length() == cached.length && f.lastModified() == cached.lastModified) {
                return cached.verified
            } else {
                bindingCache.remove(modelId)
            }
        }

        val modelDir = resolveSafeModelDir(context.filesDir, modelId) ?: return null
        if (!modelDir.exists() || !modelDir.isDirectory) return null
        val canonicalDir = runCatching { modelDir.canonicalPath }.getOrNull() ?: return null

        val descriptorFile = File(modelDir, "model_descriptor.json")
        val descriptor = if (descriptorFile.isFile) {
            runCatching { JSONObject(descriptorFile.readText()) }.getOrNull()
        } else null

        if (descriptor != null) {
            val boundId = descriptor.optString("id")
            if (boundId.isNotBlank() && boundId != modelId) return null
        }

        val expectedFileName = descriptor?.optString("weightsFile")?.takeIf { it.isNotBlank() }
        val candidates = modelDir.listFiles()?.filter { f ->
            f.isFile &&
                f.length() >= MIN_REAL_MODEL_BYTES &&
                (f.name.endsWith(".task", ignoreCase = true) || f.name.endsWith(".bin", ignoreCase = true))
        }.orEmpty()

        val weightsFile = if (expectedFileName != null) {
            candidates.firstOrNull { it.name == expectedFileName }
        } else {
            candidates.firstOrNull()
        } ?: return null

        val canonicalFile = runCatching { weightsFile.canonicalPath }.getOrNull() ?: return null
        if (!canonicalFile.startsWith("$canonicalDir${File.separator}")) return null

        val storedSize = descriptor?.optLong("bytes", -1L) ?: -1L
        if (storedSize > 0L && weightsFile.length() != storedSize) return null

        val fingerprint = descriptor?.optString("sha256Prefix")?.takeIf { it.isNotBlank() }
            ?: computeFastFingerprint(weightsFile)
        val sourceLabel = descriptor?.optString("hfRepo")?.takeIf { it.isNotBlank() }
            ?: descriptor?.optString("source")?.takeIf { it.isNotBlank() }
            ?: "Local Weights"

        val verified = VerifiedLocalWeights(
            modelId = modelId,
            file = weightsFile,
            sizeMb = weightsFile.length() / (1024L * 1024L),
            fingerprint = fingerprint,
            sourceLabel = sourceLabel
        )
        bindingCache[modelId] = CachedBinding(canonicalFile, weightsFile.length(), weightsFile.lastModified(), verified)
        return verified
    }

    fun scanAllInstalledModelIds(context: Context, catalogIds: List<String>): Set<String> {
        val found = mutableSetOf("offline-core")
        catalogIds.forEach { id ->
            if (id != "offline-core" && isValidModelId(id) && hasRealLocalWeights(context, id)) {
                found.add(id)
            }
        }
        val modelsRoot = File(context.filesDir, "models")
        modelsRoot.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            if (isValidModelId(dir.name) && hasRealLocalWeights(context, dir.name)) {
                found.add(dir.name)
            }
        }
        return found
    }

    fun findInstalledWeightsFile(context: Context, modelId: String): File? =
        verifyModelBinding(context, modelId)?.file

    fun hasRealLocalWeights(context: Context, modelId: String): Boolean =
        verifyModelBinding(context, modelId) != null

    fun installedWeightsSizeMb(context: Context, modelId: String): Long =
        verifyModelBinding(context, modelId)?.sizeMb ?: 0L

    fun currentLoadedModelId(): String? = loadedModelId

    fun currentLoadedBackend(): String = activeBackendLabel

    fun isModelHotInRam(modelId: String): Boolean =
        llmInference != null && loadedModelId == modelId

    fun isCancelled(): Boolean = cancelledFlag.get()

    fun cancelGeneration() {
        cancelledFlag.set(true)
        lastCancelTimestampMs.set(System.currentTimeMillis())
        runCatching {
            activeSession?.cancelGenerateResponseAsync()
        }
    }

    /**
     * Cancels any active generation and releases native handles before deleting model weights on disk.
     */
    suspend fun deleteModelSafely(context: Context, modelId: String): Boolean {
        if (!isValidModelId(modelId)) return false
        if (loadedModelId == modelId || generatingFlag.get()) {
            cancelGeneration()
        }
        mutex.withLock {
            withContext(engineDispatcher) {
                if (loadedModelId == modelId) {
                    closeInternal()
                }
            }
        }
        invalidateCache(modelId)
        val safeDir = resolveSafeModelDir(context.filesDir, modelId) ?: return false
        return runCatching { safeDir.deleteRecursively() }.getOrDefault(false)
    }

    suspend fun preloadModel(context: Context, modelId: String): Pair<Boolean, String> {
        if (!isValidModelId(modelId)) return false to "Invalid model ID '$modelId'."
        if (nativeLibUnavailable) {
            val abis = android.os.Build.SUPPORTED_ABIS.joinToString()
            val msg = "On-device LiteRT runtime unavailable on this CPU ($abis). Use an ARM64 phone or local Ollama."
            _fallbackEvents.tryEmit(msg)
            return false to msg
        }
        val verified = verifyModelBinding(context, modelId)
            ?: return false to "Model weights not found or failed verification for $modelId."
        if (llmInference != null && loadedModelId == modelId && loadedModelPath == verified.file.canonicalPath) {
            return true to activeBackendLabel
        }
        return mutex.withLock {
            withContext(engineDispatcher) {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
                try {
                    ensureLoadedStrict(context, verified)
                    true to activeBackendLabel
                } catch (t: Throwable) {
                    val errMsg = t.message?.takeIf { it.isNotBlank() } ?: "Failed to load $modelId into RAM."
                    Log.w(TAG, "Preload failed for $modelId: $errMsg", t)
                    _runtimeState.value = _runtimeState.value.copy(
                        loadingModelId = null,
                        lastLoadError = errMsg
                    )
                    _fallbackEvents.tryEmit(errMsg)
                    false to errMsg
                } finally {
                    runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT) }
                }
            }
        }
    }

    suspend fun unloadIfDifferent(targetModelId: String) = mutex.withLock {
        withContext(engineDispatcher) {
            if (loadedModelId != null && loadedModelId != targetModelId) {
                closeInternal()
            }
        }
    }

    fun releaseIfIdle() {
        if (generatingFlag.get()) return
        CoroutineScope(engineDispatcher).launch {
            if (generatingFlag.get()) return@launch
            if (mutex.tryLock()) {
                try {
                    if (!generatingFlag.get() && llmInference != null) {
                        Log.i(TAG, "Low-memory trim: releasing idle model $loadedModelId")
                        closeInternal()
                    }
                } finally {
                    mutex.unlock()
                }
            }
        }
    }

    suspend fun release() = mutex.withLock {
        withContext(engineDispatcher) {
            closeInternal()
        }
    }

    private fun closeInternal() {
        runCatching { activeSession?.cancelGenerateResponseAsync() }
        runCatching { activeSession?.close() }
        activeSession = null
        activeSessionCount.set(0)
        runCatching { llmInference?.close() }
        llmInference = null
        loadedModelId = null
        loadedModelPath = null
        activeBackendLabel = ""
        _runtimeState.value = LlmRuntimeSnapshot()
    }

    private fun tryCreateEngine(
        appContext: Context,
        modelId: String,
        canonicalPath: String,
        attempt: InferenceLoadAttempt
    ): LlmInference? {
        return try {
            val builder = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(canonicalPath)
                .setMaxTokens(attempt.maxTokens)
            if (attempt.backend != null) {
                builder.setPreferredBackend(attempt.backend)
            }
            LlmInference.createFromOptions(appContext, builder.build())
        } catch (ule: UnsatisfiedLinkError) {
            nativeLibUnavailable = true
            lastEngineInitError = "Native MediaPipe LiteRT library unavailable on this ABI (${android.os.Build.SUPPORTED_ABIS.joinToString()})."
            Log.w(TAG, lastEngineInitError!!, ule)
            null
        } catch (t: Throwable) {
            lastEngineInitError = t.message?.takeIf { it.isNotBlank() } ?: t::class.java.simpleName
            if (attempt.backend == LlmInference.Backend.GPU) {
                gpuUnsupportedModels.add(modelId)
                val msg = "GPU backend failed for $modelId; falling back to CPU."
                Log.w(TAG, msg, t)
                _fallbackEvents.tryEmit(msg)
            } else {
                Log.w(TAG, "Create engine failed for $modelId (backend=${attempt.label}, maxTokens=${attempt.maxTokens}): $lastEngineInitError")
            }
            null
        }
    }

    private fun ensureLoadedStrict(context: Context, verified: VerifiedLocalWeights): LlmInference {
        val canonicalPath = verified.file.canonicalPath
        if (llmInference != null && loadedModelId == verified.modelId && loadedModelPath == canonicalPath) {
            _runtimeState.value = _runtimeState.value.copy(
                loadedModelId = verified.modelId,
                loadingModelId = null,
                backendLabel = activeBackendLabel,
                lastLoadError = null
            )
            return llmInference!!
        }
        if (nativeLibUnavailable) {
            val abis = android.os.Build.SUPPORTED_ABIS.joinToString()
            throw IllegalStateException("Native MediaPipe runtime unavailable on this CPU ($abis). Use an ARM64 phone or local Ollama.")
        }
        val descFile = File(verified.file.parentFile, "model_descriptor.json")
        val hasStoredSha256 = descFile.isFile && runCatching {
            org.json.JSONObject(descFile.readText()).optString("sha256").length == 64
        }.getOrDefault(false)
        if (!verified.file.isFile ||
            ModelDownloadManager.isTextOrErrorPayload(verified.file) ||
            ModelDownloadManager.isAllZeroHeader(verified.file) ||
            (!ModelDownloadManager.hasValidBundleHeader(verified.file) && !hasStoredSha256)
        ) {
            val hex = ModelDownloadManager.readHeaderHexPreview(verified.file)
            throw IllegalStateException("Model file '${verified.file.name}' is corrupted (header: $hex). Delete and re-download it.")
        }

        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        // OOM guard: require available memory >= model size * 1.3 before native allocation
        if (!hasSufficientRamForModel(memInfo.availMem, verified.file.length())) {
            val availMb = memInfo.availMem / (1024L * 1024L)
            val needMb = ((verified.file.length() * OOM_RAM_MULTIPLIER) / (1024.0 * 1024.0)).toLong()
            val msg = "OOM guard: $availMb MB free RAM, need ~$needMb MB to load ${verified.file.name} safely."
            Log.w(TAG, msg)
            _fallbackEvents.tryEmit(msg)
            throw OutOfMemoryError(msg)
        }

        val gpuBannedForThisModel = HardwareOptimizer.isLikelyEmulator() || gpuUnsupportedModels.contains(verified.modelId)
        val plan = HardwareOptimizer.computeInferencePlan(appCtx, verified.file, gpuBannedForThisModel)

        if (llmInference != null) {
            closeInternal()
        }
        HardwareOptimizer.reclaimHeapIfTight(plan.availRamMb)

        _runtimeState.value = _runtimeState.value.copy(loadingModelId = verified.modelId, lastLoadError = null)
        lastEngineInitError = null
        val loadStartMs = System.currentTimeMillis()

        var engine: LlmInference? = null
        var chosenBackend = "CPU"
        var chosenMaxTokens = 512
        var hadGpuAttemptFail = false

        for (attempt in plan.attempts) {
            if (nativeLibUnavailable) break
            val created = tryCreateEngine(appCtx, verified.modelId, canonicalPath, attempt)
            if (created != null) {
                engine = created
                chosenBackend = attempt.label
                chosenMaxTokens = attempt.maxTokens
                break
            } else if (attempt.backend == LlmInference.Backend.GPU) {
                hadGpuAttemptFail = true
            }
        }

        if (engine == null) {
            val reason = lastEngineInitError?.let { " ($it)" }.orEmpty()
            val errMsg = "Unable to initialize ${verified.file.name}$reason."
            _runtimeState.value = _runtimeState.value.copy(loadingModelId = null, lastLoadError = errMsg)
            throw IllegalStateException(errMsg)
        }

        val fallbackMsg = if (hadGpuAttemptFail && chosenBackend == "CPU") {
            "GPU unavailable for ${verified.modelId} — running on CPU fallback."
        } else null

        val elapsedMs = System.currentTimeMillis() - loadStartMs
        activeBackendLabel = chosenBackend
        llmInference = engine
        loadedModelId = verified.modelId
        loadedModelPath = canonicalPath
        _runtimeState.value = LlmRuntimeSnapshot(
            loadedModelId = verified.modelId,
            loadingModelId = null,
            backendLabel = chosenBackend,
            lastLoadMs = elapsedMs,
            lastFallbackMessage = fallbackMsg,
            lastLoadError = null
        )
        Log.i(
            TAG,
            "LOADED | id=${verified.modelId} | file=${verified.file.name} | size=${verified.sizeMb}MB | backend=$chosenBackend | maxTokens=$chosenMaxTokens | freeRam=${plan.availRamMb}MB | loadMs=$elapsedMs"
        )
        return engine
    }

    suspend fun generateOfflineStream(
        context: Context,
        spec: OpenSourceModelSpec,
        systemInstruction: String,
        history: List<HudMessage>,
        userPrompt: String,
        webContext: String,
        timeoutMs: Long = inferenceTimeoutMs,
        onPhaseChanged: ((String) -> Unit)? = null,
        onPartialResponse: (accumulatedText: String) -> Unit
    ): VerifiedNativeOutput? {
        if (nativeLibUnavailable || !isValidModelId(spec.id)) return null
        val verified = verifyModelBinding(context, spec.id) ?: return null

        return mutex.withLock {
            withContext(engineDispatcher) {
                cancelledFlag.set(false)
                generatingFlag.set(true)
                val genStartMs = System.currentTimeMillis()
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT) }
                try {
                    val needsLoad = llmInference == null ||
                        loadedModelId != verified.modelId ||
                        loadedModelPath != verified.file.canonicalPath
                    if (needsLoad) {
                        onPhaseChanged?.invoke("Loading ${spec.name.substringBefore(" (")} into RAM...")
                    }

                    val engine = try {
                        ensureLoadedStrict(context, verified)
                    } catch (t: Throwable) {
                        val errMsg = t.message?.takeIf { it.isNotBlank() } ?: "Failed to load ${spec.name}."
                        Log.e(TAG, "Failed to load local model ${spec.id}: $errMsg", t)
                        _runtimeState.value = _runtimeState.value.copy(loadingModelId = null, lastLoadError = errMsg)
                        _fallbackEvents.tryEmit(errMsg)
                        null
                    } ?: return@withContext null

                    if (cancelledFlag.get()) return@withContext null
                    if (loadedModelId != spec.id || loadedModelPath != verified.file.canonicalPath) {
                        closeInternal()
                        return@withContext null
                    }

                    onPhaseChanged?.invoke("Generating (${activeBackendLabel})...")
                    val isSeq128 = verified.file.name.contains("seq128", ignoreCase = true)

                    var timedOutFlag = false

                    val cleanNaturalPrompt = buildNaturalPrompt(
                        history = history,
                        userPrompt = userPrompt,
                        webContext = webContext,
                        compactPrefill = isSeq128
                    )
                    val attempt1 = runStreamingSession(engine, spec, cleanNaturalPrompt, timeoutMs, onPartialResponse)
                    timedOutFlag = timedOutFlag || attempt1.timedOut
                    var finalReply = attempt1.text?.takeIf { isMeaningfulModelOutput(it, userPrompt) }

                    if (finalReply.isNullOrBlank() && !cancelledFlag.get() && !timedOutFlag) {
                        val formattedPrompt = buildCompactMobilePrompt(
                            spec = spec,
                            history = if (isSeq128) emptyList() else history,
                            userPrompt = if (isSeq128) userPrompt.take(220) else userPrompt,
                            webContext = if (isSeq128) "" else webContext
                        )
                        val attempt2 = runStreamingSession(engine, spec, formattedPrompt, timeoutMs, onPartialResponse)
                        timedOutFlag = timedOutFlag || attempt2.timedOut
                        finalReply = attempt2.text?.takeIf { isMeaningfulModelOutput(it, userPrompt) }
                    }

                    if (finalReply.isNullOrBlank() && !cancelledFlag.get() && !timedOutFlag && cleanNaturalPrompt != userPrompt.take(280)) {
                        val attempt3 = runStreamingSession(engine, spec, userPrompt.take(280), timeoutMs, onPartialResponse)
                        timedOutFlag = timedOutFlag || attempt3.timedOut
                        finalReply = attempt3.text?.takeIf { isMeaningfulModelOutput(it, userPrompt) }
                    }

                    if (finalReply.isNullOrBlank() && !cancelledFlag.get() && !timedOutFlag) {
                        finalReply = try {
                            val syncRaw = engine.generateResponse(userPrompt.take(280))
                            val cleaned = cleanRawTokens(syncRaw.orEmpty())
                            if (isMeaningfulModelOutput(cleaned, userPrompt)) {
                                onPartialResponse(cleaned)
                                cleaned
                            } else null
                        } catch (t: Throwable) {
                            Log.w(TAG, "Synchronous generateResponse fallback failed for ${spec.id}: ${t.message}")
                            null
                        }
                    }

                    val elapsedMs = (System.currentTimeMillis() - genStartMs).coerceAtLeast(1L)
                    if (finalReply.isNullOrBlank()) {
                        if (timedOutFlag) {
                            return@withContext VerifiedNativeOutput(
                                text = "",
                                backendLabel = "On-Device ($activeBackendLabel)",
                                verifiedModelId = spec.id,
                                weightsFileName = verified.file.name,
                                weightsSizeMb = verified.sizeMb,
                                verificationProof = "timeout=${timeoutMs}ms",
                                latencyMs = elapsedMs,
                                timedOut = true
                            )
                        }
                        null
                    } else {
                        val estTokens = (finalReply.length / 4.0).coerceAtLeast(1.0)
                        val tokPerSec = estTokens / (elapsedMs / 1000.0)
                        Log.i(TAG, "REPLY | id=${spec.id} | backend=$activeBackendLabel | chars=${finalReply.length} | tok/s=${"%.1f".format(tokPerSec)}")
                        VerifiedNativeOutput(
                            text = finalReply,
                            backendLabel = "On-Device ($activeBackendLabel)",
                            verifiedModelId = spec.id,
                            weightsFileName = verified.file.name,
                            weightsSizeMb = verified.sizeMb,
                            verificationProof = "file=${verified.file.name} · sha=${verified.fingerprint} · $activeBackendLabel",
                            tokensPerSec = tokPerSec,
                            latencyMs = elapsedMs,
                            timedOut = timedOutFlag
                        )
                    }
                } finally {
                    generatingFlag.set(false)
                }
            }
        }
    }

    private data class SessionResult(val text: String?, val timedOut: Boolean)

    private fun isMeaningfulModelOutput(reply: String, userPrompt: String): Boolean {
        val trimmed = reply.trim()
        if (trimmed.length < 3) return false
        if (!trimmed.any { it.isLetterOrDigit() }) return false
        val normReply = trimmed.lowercase().replace(Regex("\\s+"), " ").trimEnd('.', '?', '!')
        val normPrompt = userPrompt.trim().lowercase().replace(Regex("\\s+"), " ").trimEnd('.', '?', '!')
        return normReply != normPrompt
    }

    private fun runStreamingSession(
        engine: LlmInference,
        spec: OpenSourceModelSpec,
        prompt: String,
        timeoutMs: Long,
        onPartialResponse: (accumulatedText: String) -> Unit
    ): SessionResult {
        val idLower = spec.id.lowercase()
        val temp = when {
            idLower.contains("deepseek") || idLower.contains("smollm") -> 0.55f
            idLower.contains("qwen") -> 0.65f
            idLower.contains("gemma") || idLower.contains("llama") -> 0.70f
            else -> 0.62f
        }
        val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTopK(40)
            .setTopP(0.90f)
            .setTemperature(temp)
            .build()

        val session = try {
            LlmInferenceSession.createFromOptions(engine, sessionOptions)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create LlmInferenceSession for ${spec.id}", t)
            null
        } ?: return SessionResult(null, false)

        activeSession = session
        activeSessionCount.incrementAndGet()
        val buffer = StringBuilder()
        val startMs = System.currentTimeMillis()
        val lastActivityMs = AtomicLong(startMs)
        val lastEmitMs = AtomicLong(0L)
        var timedOut = false
        var cancelled = false

        return try {
            session.addQueryChunk(prompt)
            val future = session.generateResponseAsync { partialResult, done ->
                val now = System.currentTimeMillis()
                lastActivityMs.set(now)
                if (!partialResult.isNullOrEmpty() && !cancelledFlag.get()) {
                    synchronized(buffer) {
                        buffer.append(partialResult)
                    }
                    val prevEmit = lastEmitMs.get()
                    if (done || now - prevEmit >= 16L) {
                        lastEmitMs.set(now)
                        val snapshot = synchronized(buffer) { buffer.toString() }
                        val cleanedSoFar = cleanRawTokens(snapshot)
                        if (cleanedSoFar.isNotBlank()) {
                            onPartialResponse(cleanedSoFar)
                        }
                    }
                }
            }

            var futureResult: String? = null
            val safeTimeoutMs = timeoutMs.coerceAtLeast(5_000L)
            while (true) {
                if (cancelledFlag.get()) {
                    cancelled = true
                    break
                }
                val now = System.currentTimeMillis()
                if (now - startMs > safeTimeoutMs || now - lastActivityMs.get() > MAX_TOKEN_STALL_MS) {
                    timedOut = true
                    Log.w(TAG, "Inference timeout triggered (elapsed=${now - startMs}ms, idle=${now - lastActivityMs.get()}ms)")
                    break
                }
                try {
                    futureResult = future.get(60L, TimeUnit.MILLISECONDS)
                    break
                } catch (_: java.util.concurrent.TimeoutException) {
                    // Continue polling cooperatively for <200ms cancel response
                }
            }

            if (timedOut || cancelled) {
                runCatching { session.cancelGenerateResponseAsync() }
            }

            val accumulated = synchronized(buffer) { buffer.toString() }
            val finalText = cleanRawTokens(
                if (accumulated.isNotEmpty()) accumulated else futureResult.orEmpty()
            )
            SessionResult(finalText.takeIf { it.isNotBlank() }, timedOut)
        } catch (t: Throwable) {
            runCatching { session.cancelGenerateResponseAsync() }
            Log.w(TAG, "Streaming session interrupted: ${t.message}")
            val accumulated = synchronized(buffer) { buffer.toString() }
            SessionResult(cleanRawTokens(accumulated).takeIf { it.isNotBlank() }, timedOut)
        } finally {
            runCatching {
                if (timedOut || cancelled || cancelledFlag.get()) {
                    session.cancelGenerateResponseAsync()
                }
                session.close()
            }
            activeSessionCount.decrementAndGet()
            if (activeSession === session) {
                activeSession = null
            }
        }
    }

    private fun buildNaturalPrompt(
        history: List<HudMessage>,
        userPrompt: String,
        webContext: String,
        compactPrefill: Boolean = false
    ): String {
        if (compactPrefill) return userPrompt.take(300)
        val recent = history.takeLast(2)
        if (recent.isEmpty() && webContext.isBlank()) return userPrompt
        return buildString {
            recent.forEach { msg ->
                val role = if (msg.isUser) "User" else "Assistant"
                append("$role: ${CloudModelResolver.stripHeaderFromHistoryText(msg.text).take(140)}\n")
            }
            if (webContext.isNotBlank()) {
                append("Facts: ${webContext.take(400)}\n")
            }
            append("User: $userPrompt\nAssistant:")
        }
    }

    private fun buildCompactMobilePrompt(
        spec: OpenSourceModelSpec,
        history: List<HudMessage>,
        userPrompt: String,
        webContext: String
    ): String {
        val conciseSystem = "You are S.H.A.M.I.A., a concise, accurate Android assistant."
        val promptWithWeb = if (webContext.isNotBlank()) {
            "$userPrompt\n\nFacts:\n${webContext.take(600)}"
        } else {
            userPrompt
        }

        val id = spec.id.lowercase()
        val recent = history.takeLast(2)

        return when {
            id.contains("gemma") -> buildString {
                append("<start_of_turn>user\n")
                append(conciseSystem).append("\n")
                recent.forEach { msg ->
                    val role = if (msg.isUser) "User" else "Assistant"
                    append("$role: ${CloudModelResolver.stripHeaderFromHistoryText(msg.text).take(180)}\n")
                }
                append(promptWithWeb)
                append("<end_of_turn>\n<start_of_turn>model\n")
            }

            id.contains("nemotron-mini") -> buildString {
                append("<extra_id_0>System\n").append(conciseSystem).append("\n")
                recent.forEach { msg ->
                    val role = if (msg.isUser) "User" else "Assistant"
                    append("<extra_id_1>$role\n")
                    append(CloudModelResolver.stripHeaderFromHistoryText(msg.text).take(180)).append("\n")
                }
                append("<extra_id_1>User\n").append(promptWithWeb).append("\n<extra_id_1>Assistant\n")
            }

            id.contains("llama") || id.contains("nemotron-nano") -> buildString {
                append("<|begin_of_text|><|start_header_id|>system<|end_header_id|>\n\n")
                append(conciseSystem).append("<|eot_id|>")
                recent.forEach { msg ->
                    val role = if (msg.isUser) "user" else "assistant"
                    append("<|start_header_id|>$role<|end_header_id|>\n\n")
                    append(CloudModelResolver.stripHeaderFromHistoryText(msg.text).take(180)).append("<|eot_id|>")
                }
                append("<|start_header_id|>user<|end_header_id|>\n\n")
                append(promptWithWeb)
                append("<|eot_id|><|start_header_id|>assistant<|end_header_id|>\n\n")
            }

            id.contains("phi") -> buildString {
                append("<|system|>$conciseSystem<|end|>")
                recent.forEach { msg ->
                    val tag = if (msg.isUser) "user" else "assistant"
                    append("<|$tag|>${CloudModelResolver.stripHeaderFromHistoryText(msg.text).take(180)}<|end|>")
                }
                append("<|user|>$promptWithWeb<|end|><|assistant|>")
            }

            else -> buildString {
                append("<|im_start|>system\n").append(conciseSystem).append("<|im_end|>\n")
                recent.forEach { msg ->
                    val role = if (msg.isUser) "user" else "assistant"
                    append("<|im_start|>$role\n")
                    append(CloudModelResolver.stripHeaderFromHistoryText(msg.text).take(180)).append("<|im_end|>\n")
                }
                append("<|im_start|>user\n").append(promptWithWeb).append("<|im_end|>\n<|im_start|>assistant\n")
            }
        }
    }

    private fun cleanRawTokens(raw: String): String {
        return raw
            .replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "")
            .replace("<|im_end|>", "")
            .replace("<|im_start|>", "")
            .replace("<|eot_id|>", "")
            .replace("<|end|>", "")
            .replace("<end_of_turn>", "")
            .replace("<extra_id_0>", "")
            .replace("<extra_id_1>", "")
            .replace("<eos>", "")
            .trim()
    }
}
