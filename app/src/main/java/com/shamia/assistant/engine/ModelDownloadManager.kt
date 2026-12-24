package com.shamia.assistant.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.shamia.assistant.model.DeviceHardwareSpec
import com.shamia.assistant.model.OpenSourceModelSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

object ModelDownloadManager {

    private const val TAG = "ShamiaTurboDownloader"
    private const val USER_AGENT = "SHAMIA-Android-OfflineAI/2.1"
    private const val TURBO_STREAMS = 3 // 3 balanced streams avoid HF XetHub/CloudFront HTTP 429 & mobile NAT socket exhaustion
    private const val CHUNK_SIZE_DEFAULT = 2L * 1024L * 1024L // 2 MB chunks for fast checkpointing & low rollback cost
    private const val IO_BUFFER_BYTES = 256 * 1024 // 256 KB socket buffer
    private const val IMPORT_BUFFER_BYTES = 512 * 1024 // 512 KB local copy buffer
    private const val MIN_REAL_MODEL_BYTES = 10L * 1024L * 1024L
    private const val MAX_VOICE_CONFIG_BYTES = 512 * 1024
    private val HF_REPO_REGEX = Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$")
    const val STORAGE_SAFETY_MARGIN_BYTES = 500L * 1024L * 1024L // 500 MB free headroom required before download

    internal fun isValidHfRepo(repo: String): Boolean {
        val trimmed = repo.trim()
        if (!HF_REPO_REGEX.matches(trimmed)) return false
        return trimmed.split("/").none { seg -> seg == "." || seg == ".." }
    }

    internal fun isSafeCdnRedirectUrl(urlStr: String): Boolean {
        return runCatching {
            val parsed = URL(urlStr)
            if (!parsed.protocol.equals("https", ignoreCase = true)) return@runCatching false
            if (!parsed.userInfo.isNullOrEmpty()) return@runCatching false
            val host = parsed.host.trim().lowercase()
            if (host.isEmpty() || host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]" || host == "0.0.0.0") {
                return@runCatching false
            }
            if (host == "169.254.169.254" || host.startsWith("169.254.") || host.startsWith("10.") || host.startsWith("192.168.")) {
                return@runCatching false
            }
            val octets = host.split(".").mapNotNull { it.toIntOrNull() }
            if (octets.size == 4 && octets[0] == 172 && octets[1] in 16..31) {
                return@runCatching false
            }
            true
        }.getOrDefault(false)
    }

    private fun readTextBounded(stream: java.io.InputStream, maxBytes: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        stream.use { input ->
            while (total < maxBytes) {
                val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun hasSufficientDiskSpace(availableBytes: Long, expectedModelBytes: Long): Boolean {
        val needed = expectedModelBytes.coerceAtLeast(0L) + STORAGE_SAFETY_MARGIN_BYTES
        return availableBytes >= needed
    }

    fun readStatFsAvailableBytes(dir: File): Long {
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            android.os.StatFs(dir.absolutePath).availableBytes
        }.getOrDefault(dir.usableSpace)
    }

    fun computeSha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(128 * 1024)
        java.io.FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyFileIntegrity(file: File, expectedBytes: Long, expectedSha256: String?): Boolean {
        if (!file.isFile) return false
        if (expectedBytes > 0L && file.length() != expectedBytes) return false
        if (!expectedSha256.isNullOrBlank()) {
            val actual = runCatching { computeSha256(file) }.getOrNull() ?: return false
            if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) return false
        }
        return true
    }

    private data class DiscoveredBundle(
        val fileName: String,
        val sizeBytes: Long,
        val sha256: String?
    )

    private data class CachedDiscovery(
        val bundle: DiscoveredBundle,
        val fetchedAtMs: Long
    )

    private sealed class DiscoveryResult {
        data class Found(val bundle: DiscoveredBundle) : DiscoveryResult()
        data class Failed(val reason: String) : DiscoveryResult()
    }

    private data class ResolvedTarget(
        val finalUrl: String,
        val totalBytes: Long,
        val supportsRange: Boolean,
        val statusCode: Int
    )

    private val discoveryCache = ConcurrentHashMap<String, CachedDiscovery>()
    private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")

    fun invalidateDiscoveryCache(repo: String? = null) {
        if (repo == null) discoveryCache.clear() else discoveryCache.remove(repo)
    }

    fun isSafeForLocalInstall(spec: OpenSourceModelSpec, hardware: DeviceHardwareSpec): Boolean {
        if (spec.isBuiltInOffline) return true
        return hardware.ramGb >= spec.minRamGb && !hardware.isLowMemory
    }

    fun recommendSafeDefaultModel(
        hardware: DeviceHardwareSpec,
        models: List<OpenSourceModelSpec>
    ): OpenSourceModelSpec {
        val ram = hardware.ramGb
        val preferredId = when {
            hardware.isLowMemory || ram < 2 -> "offline-core"
            ram < 3 -> "smollm2-360m-webgpu"
            ram < 4 -> "qwen25-0.5b-webgpu"
            else -> "qwen25-0.5b-webgpu"
        }
        return models.find { it.id == preferredId }
            ?: models.firstOrNull { isSafeForLocalInstall(it, hardware) }
            ?: models.first()
    }

    /**
     * Checks if a model has saved partial chunks on disk so the UI can show "Resume (XX%)".
     */
    fun getPartialDownloadPercent(context: Context, modelId: String): Int? {
        return runCatching {
            val dir = OnDeviceLlmEngine.resolveSafeModelDir(context.filesDir, modelId) ?: return@runCatching null
            val cpFile = File(dir, "download_checkpoint.json")
            val partFile = File(dir, "model.task.part")
            if (!cpFile.isFile || !partFile.isFile) return@runCatching null
            val obj = JSONObject(cpFile.readText())
            val totalChunks = obj.optInt("totalChunks", 0)
            val completed = obj.optJSONArray("completedChunks")?.length() ?: 0
            if (totalChunks <= 0 || completed <= 0) return@runCatching null
            ((completed * 100) / totalChunks).coerceIn(1, 99)
        }.getOrNull()
    }

    fun scanAllPartialDownloadPercents(context: Context, modelIds: List<String>): Map<String, Int> {
        val result = mutableMapOf<String, Int>()
        modelIds.forEach { id ->
            getPartialDownloadPercent(context, id)?.let { pct -> result[id] = pct }
        }
        return result
    }

    /**
     * Discards a model's partial `.part` file & checkpoint so the user can reclaim storage or restart cleanly.
     */
    fun clearPartialDownload(context: Context, modelId: String) {
        runCatching {
            val dir = OnDeviceLlmEngine.resolveSafeModelDir(context.filesDir, modelId) ?: return@runCatching
            File(dir, "model.task.part").delete()
            File(dir, "download_checkpoint.json").delete()
            File(dir, "download_checkpoint.json.tmp").delete()
        }
    }

    /**
     * Deletes any stale .task/.bin weight files left behind in the model directory after a new
     * download or import completes so we never waste 2x storage or bind the wrong file.
     */
    private fun cleanupStaleWeightFiles(dir: File, keepFile: File) {
        val keepName = keepFile.name
        runCatching {
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.name != keepName) {
                    val lower = f.name.lowercase()
                    if (lower.endsWith(".task") || lower.endsWith(".bin") || lower.endsWith(".tmp")) {
                        runCatching { f.delete() }
                    }
                }
            }
        }
    }

    /**
     * Checks usable internal storage and safely clears temporary cache + orphaned partial downloads
     * from *other* inactive models (never deleting completed weights or active downloads) if free space is tight.
     */
    private fun reclaimDownloadSpaceIfNeeded(
        context: Context,
        excludeModelId: String,
        neededBytes: Long,
        protectedModelIds: Set<String> = emptySet()
    ): Long {
        val modelsRoot = File(context.filesDir, "models").apply { mkdirs() }
        var usable = readStatFsAvailableBytes(modelsRoot)
        if (usable >= neededBytes) return usable

        // 1. Clean app cacheDir temporary files
        runCatching {
            context.cacheDir?.listFiles()?.forEach { f ->
                runCatching { f.deleteRecursively() }
            }
        }
        usable = readStatFsAvailableBytes(modelsRoot)
        if (usable >= neededBytes) return usable

        // 2. Clean abandoned .part / checkpoint files from OTHER inactive models (never completed weights or active downloads)
        runCatching {
            modelsRoot.listFiles()?.forEach { modelDir ->
                if (modelDir.isDirectory &&
                    modelDir.name != excludeModelId &&
                    modelDir.name !in protectedModelIds &&
                    !ModelBackgroundHub.isDownloading(modelDir.name)
                ) {
                    val orphanPart = File(modelDir, "model.task.part")
                    val orphanCp = File(modelDir, "download_checkpoint.json")
                    if (orphanPart.exists()) {
                        Log.i(TAG, "Reclaiming storage from abandoned partial download in ${modelDir.name}")
                        orphanPart.delete()
                        orphanCp.delete()
                    }
                }
            }
        }
        return readStatFsAvailableBytes(modelsRoot)
    }

    private fun isOutOfSpaceError(t: Throwable?): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            val msg = cur.message?.lowercase().orEmpty()
            if (msg.contains("enospc") ||
                msg.contains("no space left") ||
                msg.contains("not enough space") ||
                msg.contains("disk full")
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    /**
     * Opens an HTTP GET connection and manually follows up to 8 redirects while strictly
     * preserving Range, User-Agent, and Accept-Encoding headers across cross-host CDN hops
     * (Android's default HttpURLConnection can drop Range headers or refuse cross-host redirects).
     */
    private fun openRangeConnection(
        initialUrl: String,
        rangeHeader: String?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): HttpURLConnection {
        if (!isSafeCdnRedirectUrl(initialUrl)) {
            throw SecurityException("Blocked unsafe download URL.")
        }
        var currentUrl = initialUrl
        var redirects = 0
        while (true) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Connection", "keep-alive")
                if (!rangeHeader.isNullOrBlank()) {
                    setRequestProperty("Range", rangeHeader)
                }
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308) && redirects < 8) {
                val loc = conn.getHeaderField("Location")
                if (loc.isNullOrBlank()) return conn
                conn.disconnect()
                val nextUrl = if (loc.startsWith("http://", true) || loc.startsWith("https://", true)) {
                    loc
                } else {
                    URL(URL(currentUrl), loc).toString()
                }
                if (!isSafeCdnRedirectUrl(nextUrl)) {
                    throw SecurityException("Blocked unsafe CDN redirect target.")
                }
                currentUrl = nextUrl
                redirects++
            } else {
                return conn
            }
        }
    }

    /**
     * Parses a Hugging Face Hub `/tree/main` JSON array to pick the best MediaPipe `.task` or `.bin`
     * bundle. Exposed `internal` for unit-test verification.
     */
    internal fun pickBestBundleFromHfTree(treeJson: String): Pair<String, Pair<Long, String?>>? {
        val arr = runCatching { JSONArray(treeJson) }.getOrNull() ?: return null
        val candidates = mutableListOf<DiscoveredBundle>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val type = obj.optString("type", "file")
            if (type.equals("directory", ignoreCase = true)) continue
            val path = obj.optString("path")
            val lower = path.lowercase()
            val isMediaPipeBundle = lower.endsWith(".task") || lower.endsWith(".bin")
            if (!isMediaPipeBundle) continue
            // Skip clearly non-text or desktop/browser artifacts
            if (lower.contains("wasm") || lower.contains("webgpu") || lower.contains("vision-only")) continue

            val lfsObj = obj.optJSONObject("lfs")
            val size = obj.optLong("size", 0L).takeIf { it > 0L }
                ?: lfsObj?.optLong("size", 0L)
                ?: 0L
            if (size <= MIN_REAL_MODEL_BYTES) continue

            val rawOid = lfsObj?.optString("oid").orEmpty().trim()
            val sha256 = rawOid.takeIf { SHA256_HEX_REGEX.matches(it) }
            candidates.add(DiscoveredBundle(path, size, sha256))
        }
        if (candidates.isEmpty()) return null

        val best = candidates.sortedWith(
            compareBy<DiscoveredBundle>(
                { if (it.fileName.endsWith(".task", ignoreCase = true)) 0 else 1 },
                {
                    val lower = it.fileName.lowercase()
                    when {
                        lower.contains("seq128") -> 0
                        !lower.contains("multi-prefill") -> 1
                        else -> 2
                    }
                },
                {
                    val lower = it.fileName.lowercase()
                    when {
                        lower.contains("int4") || lower.contains("q4") -> 0
                        lower.contains("int8") || lower.contains("q8") -> 1
                        else -> 2
                    }
                },
                { it.sizeBytes }
            )
        ).first()
        return best.fileName to (best.sizeBytes to best.sha256)
    }

    /**
     * Queries the official Hugging Face Hub API (recursively) to locate the fastest-downloading,
     * smallest official quantized `.task`/`.bin` bundle inside the exact model's repository.
     */
    private fun discoverTaskBundleFile(repo: String): DiscoveryResult {
        if (!isValidHfRepo(repo)) {
            return DiscoveryResult.Failed("Invalid Hugging Face repository identifier rejected.")
        }
        val cached = discoveryCache[repo]
        if (cached != null && System.currentTimeMillis() - cached.fetchedAtMs < 3_600_000L) {
            return DiscoveryResult.Found(cached.bundle)
        }
        val urls = listOf(
            "https://huggingface.co/api/models/$repo/tree/main?recursive=true",
            "https://huggingface.co/api/models/$repo/tree/main"
        )
        var lastError = "Could not reach Hugging Face API for $repo. Check internet connection."
        for (urlStr in urls) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 12000
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Accept-Encoding", "identity")
                }
                val code = conn.responseCode
                if (code == 401 || code == 403) {
                    return DiscoveryResult.Failed(
                        "Gated repository ($repo, HTTP $code). Choose an ungated LiteRT model (SmolLM 135M, Qwen 2.5, DeepSeek-R1, Phi-4) or use Import .task."
                    )
                }
                if (code == 404) {
                    return DiscoveryResult.Failed("Repository '$repo' not found on Hugging Face (HTTP 404).")
                }
                if (code != 200) {
                    lastError = "Hugging Face returned HTTP $code for $repo."
                    continue
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val picked = pickBestBundleFromHfTree(body)
                if (picked != null) {
                    val bundle = DiscoveredBundle(picked.first, picked.second.first, picked.second.second)
                    discoveryCache[repo] = CachedDiscovery(bundle, System.currentTimeMillis())
                    return DiscoveryResult.Found(bundle)
                } else {
                    return DiscoveryResult.Failed(
                        "No MediaPipe .task/.bin bundle found in '$repo'. Use local Ollama or Import .task."
                    )
                }
            } catch (e: Exception) {
                lastError = "Network error querying $repo: ${e.message ?: "offline"}"
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
        return DiscoveryResult.Failed(lastError)
    }

    /**
     * Resolves redirects once to get the direct CDN edge URL and probes HTTP Range support
     * using `Range: bytes=0-0` (more reliable than HEAD across Hugging Face & CloudFront CDNs).
     */
    private fun resolveAndProbeTarget(initialUrl: String, fallbackExpectedBytes: Long): ResolvedTarget {
        var conn: HttpURLConnection? = null
        try {
            conn = openRangeConnection(
                initialUrl = initialUrl,
                rangeHeader = "bytes=0-0",
                connectTimeoutMs = 10000,
                readTimeoutMs = 12000
            )
            val code = conn.responseCode
            val resolvedUrl = conn.url?.toString() ?: initialUrl
            val contentRange = conn.getHeaderField("Content-Range") // e.g., "bytes 0-0/554829104"
            val acceptRanges = conn.getHeaderField("Accept-Ranges")
            val rangeTotal = contentRange?.substringAfterLast("/")?.toLongOrNull()
            val contentLen = conn.contentLengthLong.takeIf { it > 1L }
            val totalBytes = rangeTotal ?: contentLen ?: fallbackExpectedBytes
            val supportsRange = (code == 206 && totalBytes > 0L) ||
                (acceptRanges?.equals("bytes", ignoreCase = true) == true && totalBytes > 0L)
            runCatching { conn.inputStream.close() }
            conn.disconnect()
            return ResolvedTarget(resolvedUrl, totalBytes, supportsRange, code)
        } catch (e: Exception) {
            runCatching { conn?.disconnect() }
            Log.w(TAG, "Probe failed, falling back to direct stream: ${e.message}")
            return ResolvedTarget(initialUrl, fallbackExpectedBytes, false, 0)
        }
    }

    suspend fun installModelOffline(
        context: Context,
        spec: OpenSourceModelSpec,
        ollamaEndpoint: String,
        onProgress: (pct: Int, status: String) -> Unit
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val base = ollamaEndpoint.trimEnd('/')
        val tag = spec.ollamaTag

        // 1. Fast probe (< 400ms) for local Termux/LAN Ollama; if running, pull directly into Ollama
        if (!tag.isNullOrBlank() && base.isNotBlank() && OpenSourceAiRepository.isSafeEndpointUrl(base)) {
            val ollamaAlive = isLocalOllamaReachableFast(base)
            if (ollamaAlive) {
                onProgress(3, "Pulling $tag (${spec.sizeLabel}) via local Ollama...")
                val pulled = try {
                    val conn = (URL("$base/api/pull").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 3000
                        readTimeout = 180000
                        setRequestProperty("Content-Type", "application/json")
                    }
                    try {
                        conn.outputStream.use {
                            it.write(JSONObject().put("model", tag).put("stream", true).toString().toByteArray())
                        }
                        if (conn.responseCode in 200..299) {
                            var startMs = System.currentTimeMillis()
                            var startDone = 0L
                            var pullError: String? = null
                            val pullCtx = currentCoroutineContext()
                            conn.inputStream.bufferedReader().useLines { lines ->
                                for (line in lines) {
                                    pullCtx.ensureActive()
                                    val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                                    val err = obj.optString("error")
                                    if (err.isNotBlank()) {
                                        pullError = err
                                        break
                                    }
                                    val total = obj.optLong("total", 0L)
                                    val done = obj.optLong("completed", 0L)
                                    val status = obj.optString("status", "Downloading $tag")
                                    if (startDone == 0L && done > 0L) {
                                        startDone = done
                                        startMs = System.currentTimeMillis()
                                    }
                                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000.0).coerceAtLeast(0.5)
                                    val speedMb = ((done - startDone).coerceAtLeast(0L) / (1024.0 * 1024.0)) / elapsedSec
                                    val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(3, 99) else 50
                                    val speedTag = if (speedMb > 0.1) " · %.1f MB/s".format(speedMb) else ""
                                    onProgress(pct, "$status$speedTag")
                                }
                            }
                            if (pullError != null) {
                                Log.w(TAG, "Ollama pull failed for $tag: $pullError")
                                false
                            } else {
                                true
                            }
                        } else {
                            false
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    Log.w(TAG, "Ollama pull interrupted for $tag: ${t.message}")
                    false
                }

                if (pulled) {
                    onProgress(100, "${spec.name} installed in local Ollama")
                    return@withContext true to "${spec.name} installed in local Ollama runtime."
                }
            }
        }

        if (spec.isBuiltInOffline) {
            onProgress(100, "${spec.name} is built in")
            return@withContext true to "${spec.name} is built in and ready."
        }

        // 2. Turbo Parallel Chunked + Resumable Download from official Hugging Face repository
        val repo = spec.hfRepo
        val dir = OnDeviceLlmEngine.resolveSafeModelDir(context.filesDir, spec.id)?.apply { mkdirs() }
            ?: return@withContext false to "Invalid model ID '${spec.id}' rejected."
        if (!repo.isNullOrBlank()) {
            onProgress(1, "Connecting to CDN for ${spec.name}...")
            val discovery = discoverTaskBundleFile(repo)
            when (discovery) {
                is DiscoveryResult.Failed -> return@withContext false to discovery.reason
                is DiscoveryResult.Found -> {
                    val bundle = discovery.bundle
                    val encodedFile = bundle.fileName.split("/").joinToString("/") {
                        URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                    }
                    val downloadUrl = "https://huggingface.co/$repo/resolve/main/$encodedFile?download=true"
                    val partFile = File(dir, "model.task.part")
                    val checkpointFile = File(dir, "download_checkpoint.json")
                    val finalFile = File(dir, bundle.fileName.substringAfterLast("/"))

                    val expectedSha = spec.expectedSha256?.takeIf { it.isNotBlank() } ?: bundle.sha256
                    val dlResult = turboDownloadFile(
                        context = context,
                        modelId = spec.id,
                        initialUrl = downloadUrl,
                        fileName = bundle.fileName,
                        partFile = partFile,
                        checkpointFile = checkpointFile,
                        finalFile = finalFile,
                        expectedBytes = bundle.sizeBytes,
                        expectedSha256 = expectedSha,
                        label = spec.name,
                        onProgress = onProgress
                    )
                    if (dlResult.first) {
                        onProgress(98, "Verifying SHA-256 & size for ${spec.name}...")
                        val authoritativeSha = spec.expectedSha256?.takeIf { it.isNotBlank() } ?: bundle.sha256
                        val expectedSize = spec.expectedBytes.takeIf { it > 0L } ?: bundle.sizeBytes
                        val actualLength = finalFile.length()
                        val sha256Full = runCatching { computeSha256(finalFile) }.getOrDefault("")
                        val sizeMatches = (expectedSize <= 0L || actualLength == expectedSize) ||
                            (bundle.sizeBytes > 0L && actualLength == bundle.sizeBytes && spec.expectedSha256.isNullOrBlank())
                        val shaMatches = authoritativeSha.isNullOrBlank() ||
                            (sha256Full.isNotBlank() && sha256Full.equals(authoritativeSha.trim(), ignoreCase = true))
                        if (!finalFile.isFile || !sizeMatches || !shaMatches) {
                            invalidateDiscoveryCache(repo)
                            runCatching { finalFile.delete() }
                            return@withContext false to "Integrity check failed (size or SHA-256 mismatch). Tap Download to retry."
                        }
                        if (isTextOrErrorPayload(finalFile) || isAllZeroHeader(finalFile)) {
                            invalidateDiscoveryCache(repo)
                            val hex = readHeaderHexPreview(finalFile)
                            runCatching { finalFile.delete() }
                            return@withContext false to "Downloaded bundle failed integrity check (header: $hex). Tap Download to retry."
                        }
                        val shaVerified = !authoritativeSha.isNullOrBlank() &&
                            sha256Full.equals(authoritativeSha.trim(), ignoreCase = true)
                        if (!hasValidBundleHeader(finalFile) && !shaVerified) {
                            invalidateDiscoveryCache(repo)
                            val hex = readHeaderHexPreview(finalFile)
                            runCatching { finalFile.delete() }
                            return@withContext false to "Downloaded file is not a valid MediaPipe/LiteRT bundle (header: $hex)."
                        }
                        cleanupStaleWeightFiles(dir, finalFile)
                        val fingerprint = sha256Full.take(16).ifBlank { OnDeviceLlmEngine.computeFastFingerprint(finalFile) }
                        val descTmp = File(dir, "model_descriptor.json.tmp")
                        val descFile = File(dir, "model_descriptor.json")
                        descTmp.writeText(
                            JSONObject()
                                .put("id", spec.id)
                                .put("name", spec.name)
                                .put("hfRepo", repo)
                                .put("source", "huggingface_turbo")
                                .put("weightsFile", finalFile.name)
                                .put("bytes", finalFile.length())
                                .put("sha256", sha256Full)
                                .put("sha256Prefix", fingerprint)
                                .put("installedAtEpochMs", System.currentTimeMillis())
                                .toString()
                        )
                        if (descFile.exists()) descFile.delete()
                        if (!descTmp.renameTo(descFile)) {
                            descTmp.copyTo(descFile, overwrite = true)
                            descTmp.delete()
                        }
                        OnDeviceLlmEngine.invalidateCache(spec.id)
                        val mb = finalFile.length() / (1024L * 1024L)
                        onProgress(100, "${spec.name} ($mb MB) ready offline")
                        return@withContext true to "${spec.name} ($mb MB · SHA-256 verified) ready offline."
                    } else {
                        if (dlResult.second.contains("HTTP 404") || dlResult.second.contains("HTTP 416")) {
                            invalidateDiscoveryCache(repo)
                        }
                        return@withContext false to dlResult.second
                    }
                }
            }
        }

        false to "No downloadable .task weights configured for ${spec.name}."
    }

    private fun isLocalOllamaReachableFast(baseUrl: String): Boolean {
        return runCatching {
            val conn = (URL("$baseUrl/api/tags").openConnection() as HttpURLConnection).apply {
                connectTimeout = 400
                readTimeout = 500
            }
            try {
                conn.responseCode == 200
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)
    }

    private suspend fun turboDownloadFile(
        context: Context,
        modelId: String,
        initialUrl: String,
        fileName: String,
        partFile: File,
        checkpointFile: File,
        finalFile: File,
        expectedBytes: Long,
        expectedSha256: String? = null,
        label: String,
        onProgress: (pct: Int, status: String) -> Unit
    ): Pair<Boolean, String> {
        val target = resolveAndProbeTarget(initialUrl, expectedBytes)
        if (target.statusCode == 401 || target.statusCode == 403) {
            return false to "Gated model on Hugging Face (${target.statusCode}). Download SmolLM 135M (175 MB) or Qwen 2.5 0.5B (529 MB), or import a local .task file."
        }
        if (target.statusCode !in listOf(0, 200, 206)) {
            return false to "Download server returned HTTP ${target.statusCode}. Check internet and tap Retry."
        }

        val totalBytes = target.totalBytes.takeIf { it > 0L } ?: expectedBytes
        if (!target.supportsRange || totalBytes < 12L * 1024L * 1024L) {
            val neededWithMargin = totalBytes + STORAGE_SAFETY_MARGIN_BYTES
            val usable = reclaimDownloadSpaceIfNeeded(context, modelId, neededWithMargin)
            if (usable < neededWithMargin) {
                val freeMb = usable / (1024L * 1024L)
                val needMb = (neededWithMargin / (1024L * 1024L)).coerceAtLeast(1L)
                return false to "Low phone storage ($freeMb MB free, need $needMb MB including 500 MB buffer). Free space or try SmolLM 135M (175 MB)."
            }
            return singleStreamFastDownload(
                urlStr = target.finalUrl,
                partFile = partFile,
                finalFile = finalFile,
                expectedBytes = totalBytes,
                expectedSha256 = expectedSha256,
                label = label,
                onProgress = onProgress
            )
        }

        // Preserve chunk size from an existing matching checkpoint so 90% partial downloads resume seamlessly without losing progress!
        val completedSet = ConcurrentHashMap.newKeySet<Int>()
        var chunkSize = CHUNK_SIZE_DEFAULT
        val canResume = partFile.isFile && partFile.length() == totalBytes && checkpointFile.isFile
        if (canResume) {
            runCatching {
                val cp = JSONObject(checkpointFile.readText())
                val savedChunkSize = cp.optLong("chunkSize", 0L)
                if (cp.optString("fileName") == fileName &&
                    cp.optLong("totalBytes") == totalBytes &&
                    savedChunkSize in (512L * 1024L)..(8L * 1024L * 1024L)
                ) {
                    chunkSize = savedChunkSize
                    val totalChunksPreview = ((totalBytes + chunkSize - 1L) / chunkSize).toInt().coerceAtLeast(1)
                    val arr = cp.optJSONArray("completedChunks") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val idx = arr.optInt(i, -1)
                        if (idx in 0 until totalChunksPreview) completedSet.add(idx)
                    }
                }
            }
        }

        val totalChunks = ((totalBytes + chunkSize - 1L) / chunkSize).toInt().coerceAtLeast(1)
        val workerCount = TURBO_STREAMS.coerceAtMost(totalChunks)
        val resumedBytes = completedSet.sumOf { idx ->
            val start = idx.toLong() * chunkSize
            val end = minOf(start + chunkSize - 1L, totalBytes - 1L)
            (end - start + 1L)
        }
        val remainingNeededBytes = (totalBytes - resumedBytes).coerceAtLeast(0L) + STORAGE_SAFETY_MARGIN_BYTES

        // Always verify & reclaim storage on BOTH fresh downloads AND resumes (sparse files allocate real blocks as chunks arrive!)
        val usableBytes = reclaimDownloadSpaceIfNeeded(context, modelId, remainingNeededBytes)
        if (usableBytes < remainingNeededBytes) {
            val freeMb = usableBytes / (1024L * 1024L)
            val needMb = (remainingNeededBytes / (1024L * 1024L)).coerceAtLeast(1L)
            return false to "Low phone storage ($freeMb MB free, need $needMb MB including 500 MB buffer). Free storage, tap Reset, or download SmolLM 135M (175 MB)."
        }

        if (completedSet.isEmpty()) {
            // Pre-allocate sparse target file once for fast parallel random-access writes
            runCatching {
                if (partFile.exists()) partFile.delete()
                if (checkpointFile.exists()) checkpointFile.delete()
                RandomAccessFile(partFile, "rw").use { raf ->
                    raf.setLength(totalBytes)
                }
            }.onFailure { err ->
                val freeMb = (partFile.parentFile?.usableSpace ?: 0L) / (1024L * 1024L)
                val needMb = (totalBytes / (1024L * 1024L)).coerceAtLeast(1L)
                return false to "Insufficient phone storage ($freeMb MB free, need $needMb MB): ${err.message ?: "Disk full"}"
            }
        }

        val pendingChunkIndices = (0 until totalChunks).filter { !completedSet.contains(it) }
        val downloadedTotal = AtomicLong(resumedBytes)
        val sessionBytes = AtomicLong(0L)
        val startTimeMs = System.currentTimeMillis()
        val lastUiUpdateMs = AtomicLong(0L)
        val lastCheckpointSaveMs = AtomicLong(0L)
        val checkpointLock = Any()
        val urlRefreshLock = Any()
        val lastUrlRefreshMs = AtomicLong(0L)
        val fatalAbortReason = AtomicReference<String?>(null)

        val activeDirectUrl = AtomicReference(target.finalUrl)

        fun refreshDirectUrlSafe(force: Boolean = false) {
            synchronized(urlRefreshLock) {
                val now = System.currentTimeMillis()
                if (!force && now - lastUrlRefreshMs.get() < 3000L) return
                val refreshed = resolveAndProbeTarget(initialUrl, totalBytes)
                if (refreshed.statusCode in listOf(200, 206)) {
                    activeDirectUrl.set(refreshed.finalUrl)
                    lastUrlRefreshMs.set(System.currentTimeMillis())
                } else {
                    // Fall back to canonical HF resolve URL so openRangeConnection resolves a fresh redirect hop
                    activeDirectUrl.set(initialUrl)
                }
            }
        }

        fun saveCheckpointLocked(force: Boolean = false) {
            synchronized(checkpointLock) {
                val now = System.currentTimeMillis()
                if (!force && now - lastCheckpointSaveMs.get() < 1200L) return
                lastCheckpointSaveMs.set(now)
                runCatching {
                    val arr = JSONArray()
                    completedSet.toList().sorted().forEach { arr.put(it) }
                    val tmp = File(checkpointFile.parentFile, "${checkpointFile.name}.tmp")
                    tmp.writeText(
                        JSONObject()
                            .put("fileName", fileName)
                            .put("totalBytes", totalBytes)
                            .put("chunkSize", chunkSize)
                            .put("totalChunks", totalChunks)
                            .put("completedChunks", arr)
                            .toString()
                    )
                    if (checkpointFile.exists()) checkpointFile.delete()
                    if (!tmp.renameTo(checkpointFile)) {
                        tmp.copyTo(checkpointFile, overwrite = true)
                        tmp.delete()
                    }
                }
            }
        }

        fun reportProgress(force: Boolean = false, modeLabel: String = "Turbo ${workerCount}x") {
            val now = System.currentTimeMillis()
            val prev = lastUiUpdateMs.get()
            if (!force && now - prev < 220L) return
            if (!force && !lastUiUpdateMs.compareAndSet(prev, now)) return

            val done = downloadedTotal.get().coerceAtMost(totalBytes)
            val pct = ((done * 100L) / totalBytes).toInt().coerceIn(1, 99)
            val doneMb = done / (1024L * 1024L)
            val totMb = (totalBytes / (1024L * 1024L)).coerceAtLeast(1L)
            val elapsedSec = ((now - startTimeMs) / 1000.0).coerceAtLeast(0.35)
            val speedBps = sessionBytes.get() / elapsedSec
            val speedMb = speedBps / (1024.0 * 1024.0)
            val remainingBytes = (totalBytes - done).coerceAtLeast(0L)
            val etaLabel = if (speedBps > 50_000.0) {
                val sec = (remainingBytes / speedBps).toLong().coerceAtLeast(1L)
                if (sec < 60L) "~${sec}s left" else "~${sec / 60}m ${sec % 60}s left"
            } else "measuring..."
            val speedStr = if (speedMb >= 0.1) "%.1f MB/s".format(speedMb) else "connecting..."
            onProgress(pct, "$modeLabel · $doneMb/$totMb MB · $speedStr · $etaLabel")
        }

        suspend fun downloadSingleChunk(
            raf: RandomAccessFile,
            buf: ByteArray,
            chunkIdx: Int,
            maxAttempts: Int,
            readTimeoutMs: Int,
            modeLabel: String,
            useCanonicalUrlFallback: Boolean = false
        ): Exception? {
            val start = chunkIdx.toLong() * chunkSize
            val end = minOf(start + chunkSize - 1L, totalBytes - 1L)
            val expectedChunkLen = end - start + 1L
            var attempt = 0
            var lastErr: Exception? = null

            while (attempt < maxAttempts) {
                currentCoroutineContext().ensureActive()
                if (fatalAbortReason.get() != null) {
                    return IllegalStateException(fatalAbortReason.get())
                }
                var writtenInAttempt = 0L
                var chunkConn: HttpURLConnection? = null
                try {
                    val reqUrl = if (useCanonicalUrlFallback && attempt >= 2) initialUrl else activeDirectUrl.get()
                    chunkConn = openRangeConnection(
                        initialUrl = reqUrl,
                        rangeHeader = "bytes=$start-$end",
                        connectTimeoutMs = 15000,
                        readTimeoutMs = readTimeoutMs
                    )
                    val code = chunkConn.responseCode
                    if (code == 400 || code == 403 || code == 410) {
                        // Signed CDN URL expired mid-download -> force-refresh edge URL across workers
                        chunkConn.disconnect()
                        refreshDirectUrlSafe(force = true)
                        attempt++
                        delay(500L * attempt)
                        continue
                    }
                    if (code == 416) {
                        // Remote bundle changed size or range mismatch -> fail fast & let user restart cleanly
                        chunkConn.disconnect()
                        return IllegalStateException("Remote model file changed on server (HTTP 416). Tap Reset & Download.")
                    }
                    if (code == 429 || code in 500..504) {
                        // CDN rate-limit or transient edge overload -> respect Retry-After & back off gracefully
                        val retryAfterSec = chunkConn.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(1L, 10L)
                        chunkConn.disconnect()
                        attempt++
                        val waitMs = if (retryAfterSec != null) retryAfterSec * 1000L else (1000L * attempt)
                        delay(waitMs)
                        continue
                    }
                    if (start > 0L && code != 206) {
                        chunkConn.disconnect()
                        refreshDirectUrlSafe(force = true)
                        lastErr = IllegalStateException("CDN returned HTTP $code instead of partial content for chunk $chunkIdx")
                        attempt++
                        delay(800L * attempt)
                        continue
                    }
                    if (code != 206 && code != 200) {
                        throw IllegalStateException("HTTP $code for chunk $chunkIdx")
                    }
                    if (code == 206) {
                        val contentRange = chunkConn.getHeaderField("Content-Range")?.trim().orEmpty()
                        if (contentRange.isNotBlank() && !contentRange.startsWith("bytes $start-", ignoreCase = true)) {
                            chunkConn.disconnect()
                            refreshDirectUrlSafe(force = true)
                            lastErr = IllegalStateException("Mismatched Content-Range ($contentRange) for chunk $chunkIdx")
                            attempt++
                            delay(800L * attempt)
                            continue
                        }
                    }
                    raf.seek(start)
                    chunkConn.inputStream.use { input ->
                        var remaining = expectedChunkLen
                        while (remaining > 0L) {
                            currentCoroutineContext().ensureActive()
                            val toRead = minOf(buf.size.toLong(), remaining).toInt()
                            val read = input.read(buf, 0, toRead)
                            if (read == -1) break
                            raf.write(buf, 0, read)
                            writtenInAttempt += read
                            remaining -= read
                            downloadedTotal.addAndGet(read.toLong())
                            sessionBytes.addAndGet(read.toLong())
                            reportProgress(modeLabel = modeLabel)
                        }
                    }
                    chunkConn.disconnect()
                    if (writtenInAttempt == expectedChunkLen) {
                        completedSet.add(chunkIdx)
                        saveCheckpointLocked()
                        return null
                    } else {
                        // Short read / socket dropped mid-chunk -> roll back counters & retry cleanly
                        downloadedTotal.addAndGet(-writtenInAttempt)
                        sessionBytes.addAndGet(-writtenInAttempt)
                        lastErr = IllegalStateException("Connection dropped ($writtenInAttempt/$expectedChunkLen bytes) on chunk $chunkIdx")
                        attempt++
                        if (attempt >= 2) refreshDirectUrlSafe(force = true)
                        delay(700L * attempt)
                    }
                } catch (ce: CancellationException) {
                    runCatching { chunkConn?.disconnect() }
                    throw ce
                } catch (e: Exception) {
                    runCatching { chunkConn?.disconnect() }
                    if (writtenInAttempt > 0L) {
                        downloadedTotal.addAndGet(-writtenInAttempt)
                        sessionBytes.addAndGet(-writtenInAttempt)
                    }
                    if (isOutOfSpaceError(e)) {
                        val freeMb = (partFile.parentFile?.usableSpace ?: 0L) / (1024L * 1024L)
                        val leftMb = ((totalBytes - downloadedTotal.get()).coerceAtLeast(1L) / (1024L * 1024L)).coerceAtLeast(1L)
                        val diskMsg = "Phone storage full ($freeMb MB free, need $leftMb MB more). Free storage, tap Reset, or use Qwen 2.5 0.5B (529 MB) / SmolLM 135M (175 MB)."
                        fatalAbortReason.compareAndSet(null, diskMsg)
                        return IllegalStateException(diskMsg, e)
                    }
                    lastErr = e
                    attempt++
                    if (attempt == 2) {
                        // Refresh CDN URL in case the signed edge host expired or reset
                        refreshDirectUrlSafe(force = true)
                    }
                    if (attempt < maxAttempts) {
                        delay(850L * attempt)
                    }
                }
            }
            return lastErr ?: IllegalStateException("Failed chunk $chunkIdx after $maxAttempts attempts")
        }

        if (resumedBytes > 0L) {
            reportProgress(force = true)
        } else {
            onProgress(2, "Turbo ${workerCount}x · Starting ${totalBytes / (1024L * 1024L)} MB download...")
        }

        return try {
            val queueCursor = AtomicInteger(0)
            val lastFailureRef = AtomicReference<Exception?>(null)

            // Pass 1: Fault-isolated 3x Turbo parallel download (a single transient chunk failure NEVER aborts healthy workers!)
            coroutineScope {
                val workers = (0 until workerCount).map {
                    async(Dispatchers.IO) {
                        val buf = ByteArray(IO_BUFFER_BYTES)
                        RandomAccessFile(partFile, "rw").use { raf ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                if (fatalAbortReason.get() != null) break
                                val pos = queueCursor.getAndIncrement()
                                if (pos >= pendingChunkIndices.size) break
                                val chunkIdx = pendingChunkIndices[pos]
                                val err = downloadSingleChunk(
                                    raf = raf,
                                    buf = buf,
                                    chunkIdx = chunkIdx,
                                    maxAttempts = 4,
                                    readTimeoutMs = 30000,
                                    modeLabel = "Turbo ${workerCount}x"
                                )
                                if (err != null) {
                                    lastFailureRef.set(err)
                                    Log.w(TAG, "Chunk $chunkIdx deferred to recovery pass: ${err.message}")
                                }
                            }
                        }
                    }
                }
                workers.awaitAll()
            }

            fatalAbortReason.get()?.let { diskMsg ->
                saveCheckpointLocked(force = true)
                return false to diskMsg
            }

            // Pass 2: Automatic gentle single-stream recovery pass for any chunks deferred by CDN expiry/throttling or Wi-Fi blips
            val remainingToRecover = (0 until totalChunks).filter { !completedSet.contains(it) }
            if (remainingToRecover.isNotEmpty()) {
                saveCheckpointLocked(force = true)
                refreshDirectUrlSafe(force = true)
                delay(1200L)
                val buf = ByteArray(IO_BUFFER_BYTES)
                RandomAccessFile(partFile, "rw").use { raf ->
                    for (chunkIdx in remainingToRecover) {
                        currentCoroutineContext().ensureActive()
                        if (fatalAbortReason.get() != null) break
                        val err = downloadSingleChunk(
                            raf = raf,
                            buf = buf,
                            chunkIdx = chunkIdx,
                            maxAttempts = 6,
                            readTimeoutMs = 45000,
                            modeLabel = "Stabilizing",
                            useCanonicalUrlFallback = true
                        )
                        if (err != null) {
                            throw err
                        }
                    }
                }
            }

            fatalAbortReason.get()?.let { diskMsg ->
                saveCheckpointLocked(force = true)
                return false to diskMsg
            }

            // Flush OS write buffers to flash before integrity check & atomic rename
            runCatching { RandomAccessFile(partFile, "rw").use { it.fd.sync() } }

            // Verify exact size and repair chunk 0 if a CDN blip/sparse hole left an all-zero header
            if (completedSet.size != totalChunks || partFile.length() != totalBytes) {
                throw lastFailureRef.get() ?: IllegalStateException("Incomplete download (${completedSet.size}/$totalChunks chunks)")
            }
            if (isAllZeroHeader(partFile) || isTextOrErrorPayload(partFile)) {
                Log.w(TAG, "Header anomaly detected after download (${readHeaderHexPreview(partFile)}); re-fetching chunk 0 for $label")
                refreshDirectUrlSafe(force = true)
                val repairBuf = ByteArray(IO_BUFFER_BYTES)
                RandomAccessFile(partFile, "rw").use { raf ->
                    downloadSingleChunk(
                        raf = raf,
                        buf = repairBuf,
                        chunkIdx = 0,
                        maxAttempts = 4,
                        readTimeoutMs = 30000,
                        modeLabel = "Verifying",
                        useCanonicalUrlFallback = true
                    )
                    raf.fd.sync()
                }
            }
            if (isTextOrErrorPayload(partFile) || isAllZeroHeader(partFile)) {
                val hex = readHeaderHexPreview(partFile)
                runCatching { checkpointFile.delete() }
                runCatching { partFile.delete() }
                return false to "Downloaded bundle failed integrity check (header: $hex). Tap Download to retry."
            }
            val shaVerified = !expectedSha256.isNullOrBlank() &&
                verifyFileIntegrity(partFile, totalBytes, expectedSha256)
            if (finalFile.name.endsWith(".task", ignoreCase = true) && !hasValidBundleHeader(partFile) && !shaVerified) {
                val hex = readHeaderHexPreview(partFile)
                runCatching { checkpointFile.delete() }
                runCatching { partFile.delete() }
                return false to "Downloaded bundle failed integrity check (header: $hex). Tap Download to retry."
            }

            // Finalize atomic move
            runCatching { checkpointFile.delete() }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            true to "Downloaded successfully"
        } catch (ce: CancellationException) {
            saveCheckpointLocked(force = true)
            val savedPct = ((completedSet.size * 100) / totalChunks).coerceIn(0, 99)
            Log.i(TAG, "Download paused for $label at $savedPct% (${completedSet.size}/$totalChunks chunks saved)")
            throw ce
        } catch (e: Exception) {
            saveCheckpointLocked(force = true)
            if (isOutOfSpaceError(e)) {
                val freeMb = (partFile.parentFile?.usableSpace ?: 0L) / (1024L * 1024L)
                return false to "Phone storage full ($freeMb MB free). Free space, tap Reset, or download a smaller model like Qwen 2.5 0.5B (529 MB)."
            }
            val savedPct = ((completedSet.size * 100) / totalChunks).coerceIn(0, 99)
            Log.w(TAG, "Download interrupted at $savedPct% (checkpoint saved): ${e.message}")
            val resumeHint = if (savedPct > 0) " Progress ($savedPct%) saved — tap Resume anytime." else ""
            false to "Download paused: ${e.message ?: "Network error"}.$resumeHint"
        }
    }

    private suspend fun singleStreamFastDownload(
        urlStr: String,
        partFile: File,
        finalFile: File,
        expectedBytes: Long,
        expectedSha256: String? = null,
        label: String,
        onProgress: (pct: Int, status: String) -> Unit
    ): Pair<Boolean, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = openRangeConnection(
                initialUrl = urlStr,
                rangeHeader = null,
                connectTimeoutMs = 12000,
                readTimeoutMs = 40000
            )
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return false to "Download failed (HTTP $code)."
            }
            val serverContentLength = conn.contentLengthLong.takeIf { it > 0L }
            val totalBytes = serverContentLength ?: expectedBytes
            val buffer = ByteArray(IO_BUFFER_BYTES)
            var downloaded = 0L
            val startMs = System.currentTimeMillis()
            var lastUiMs = 0L

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastUiMs >= 220L) {
                            lastUiMs = now
                            val dlMb = downloaded / (1024L * 1024L)
                            val totMb = (totalBytes / (1024L * 1024L)).coerceAtLeast(1L)
                            val elapsedSec = ((now - startMs) / 1000.0).coerceAtLeast(0.35)
                            val speedMb = (downloaded / (1024.0 * 1024.0)) / elapsedSec
                            val pct = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(1, 99) else 50
                            onProgress(pct, "Downloading $label · $dlMb/$totMb MB · %.1f MB/s".format(speedMb))
                        }
                    }
                    output.fd.sync()
                }
            }
            conn.disconnect()
            val actualLen = partFile.length()
            if (serverContentLength != null && actualLen != serverContentLength) {
                runCatching { partFile.delete() }
                return false to "Download truncated ($actualLen/$serverContentLength bytes). Tap Download to retry."
            }
            if (isTextOrErrorPayload(partFile) || isAllZeroHeader(partFile)) {
                val hex = readHeaderHexPreview(partFile)
                runCatching { partFile.delete() }
                return false to "Downloaded bundle failed integrity check (header: $hex). Tap Download to retry."
            }
            val shaVerified = !expectedSha256.isNullOrBlank() &&
                verifyFileIntegrity(partFile, actualLen, expectedSha256)
            if (!expectedSha256.isNullOrBlank() && !shaVerified) {
                runCatching { partFile.delete() }
                return false to "Downloaded bundle failed SHA-256 integrity check. Tap Download to retry."
            }
            if (finalFile.name.endsWith(".task", ignoreCase = true) && !hasValidBundleHeader(partFile) && !shaVerified) {
                val hex = readHeaderHexPreview(partFile)
                runCatching { partFile.delete() }
                return false to "Downloaded bundle failed integrity check (header: $hex). Tap Download to retry."
            }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            true to "Downloaded successfully"
        } catch (ce: CancellationException) {
            runCatching { conn?.disconnect() }
            throw ce
        } catch (e: Exception) {
            runCatching { conn?.disconnect() }
            runCatching { partFile.delete() }
            if (isOutOfSpaceError(e)) {
                val freeMb = (partFile.parentFile?.usableSpace ?: 0L) / (1024L * 1024L)
                return false to "Phone storage full ($freeMb MB free). Free space or try a smaller model."
            }
            false to "Download interrupted: ${e.message ?: "Network error"}"
        }
    }

    suspend fun importLocalTaskFile(
        context: Context,
        spec: OpenSourceModelSpec,
        sourceUri: Uri,
        onProgress: (pct: Int, status: String) -> Unit
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val dir = OnDeviceLlmEngine.resolveSafeModelDir(context.filesDir, spec.id)?.apply { mkdirs() }
            ?: return@withContext false to "Invalid model ID '${spec.id}' rejected."
        val displayName = queryUriDisplayName(context, sourceUri).lowercase()
        val ext = if (displayName.endsWith(".bin")) ".bin" else ".task"
        val tmpFile = File(dir, "${spec.id}$ext.tmp")
        val target = File(dir, "${spec.id}$ext")
        try {
            val totalBytes = queryUriSizeBytes(context, sourceUri)
            if (totalBytes > 0L) {
                val needed = totalBytes + STORAGE_SAFETY_MARGIN_BYTES
                val usable = reclaimDownloadSpaceIfNeeded(context, spec.id, needed)
                if (usable < needed) {
                    val freeMb = usable / (1024L * 1024L)
                    val needMb = (needed / (1024L * 1024L)).coerceAtLeast(1L)
                    return@withContext false to "Low phone storage ($freeMb MB free, need $needMb MB including 500 MB buffer). Free space before importing."
                }
            }
            onProgress(5, "Fast-copying local weights for ${spec.name}...")
            val startMs = System.currentTimeMillis()
            var lastUiMs = 0L

            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(IMPORT_BUFFER_BYTES)
                    var copied = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (now - lastUiMs >= 200L) {
                            lastUiMs = now
                            val copiedMb = copied / (1024L * 1024L)
                            val pct = if (totalBytes > 0L) ((copied * 95L) / totalBytes).toInt().coerceIn(5, 96) else 55
                            val sec = ((now - startMs) / 1000.0).coerceAtLeast(0.25)
                            val speedMb = (copied / (1024.0 * 1024.0)) / sec
                            onProgress(pct, "Fast Import · $copiedMb MB · %.0f MB/s".format(speedMb))
                        }
                    }
                    output.fd.sync()
                }
            } ?: return@withContext false to "Unable to read selected file."

            if (tmpFile.length() < MIN_REAL_MODEL_BYTES) {
                tmpFile.delete()
                return@withContext false to "Selected file is too small to be a valid .task/.bin model bundle."
            }
            if (isTextOrErrorPayload(tmpFile) || !hasValidBundleHeader(tmpFile)) {
                tmpFile.delete()
                return@withContext false to "Selected file is not a valid MediaPipe .task (PK zip) or TFLite (TFL3) bundle."
            }
            onProgress(98, "Computing SHA-256 checksum for ${spec.name}...")
            val sha256Full = runCatching { computeSha256(tmpFile) }.getOrDefault("")
            val fingerprint = sha256Full.take(16).ifBlank { OnDeviceLlmEngine.computeFastFingerprint(tmpFile) }

            if (target.exists()) target.delete()
            if (!tmpFile.renameTo(target)) {
                tmpFile.copyTo(target, overwrite = true)
                tmpFile.delete()
            }
            cleanupStaleWeightFiles(dir, target)

            val descTmp = File(dir, "model_descriptor.json.tmp")
            val descFile = File(dir, "model_descriptor.json")
            descTmp.writeText(
                JSONObject()
                    .put("id", spec.id)
                    .put("name", spec.name)
                    .put("hfRepo", spec.hfRepo ?: "")
                    .put("source", "local_import")
                    .put("weightsFile", target.name)
                    .put("bytes", target.length())
                    .put("sha256", sha256Full)
                    .put("sha256Prefix", fingerprint)
                    .put("installedAtEpochMs", System.currentTimeMillis())
                    .toString()
            )
            if (descFile.exists()) descFile.delete()
            if (!descTmp.renameTo(descFile)) {
                descTmp.copyTo(descFile, overwrite = true)
                descTmp.delete()
            }
            OnDeviceLlmEngine.invalidateCache(spec.id)
            val mb = target.length() / (1024L * 1024L)
            onProgress(100, "${spec.name} imported ($mb MB)")
            true to "${spec.name} ($mb MB · verified) imported & ready offline."
        } catch (ce: CancellationException) {
            runCatching { tmpFile.delete() }
            throw ce
        } catch (e: Exception) {
            runCatching { tmpFile.delete() }
            false to "Import failed: ${e.message}"
        }
    }

    private fun queryUriDisplayName(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx) else ""
                } else ""
            }.orEmpty()
        }.getOrDefault("")
    }

    private fun queryUriSizeBytes(context: Context, uri: Uri): Long {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else -1L
                } else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun resolveSafeVoiceDir(filesDir: File, voiceId: String): File? {
        if (!OnDeviceLlmEngine.isValidModelId(voiceId)) return null
        return runCatching {
            val voicesRoot = File(filesDir, "voices").canonicalFile
            val candidate = File(voicesRoot, voiceId).canonicalFile
            if (candidate.path.startsWith(voicesRoot.path + File.separator)) candidate else null
        }.getOrNull()
    }

    fun removeOfflineCache(context: Context, modelId: String) {
        OnDeviceLlmEngine.invalidateCache(modelId)
        val safeDir = OnDeviceLlmEngine.resolveSafeModelDir(context.filesDir, modelId) ?: return
        runCatching {
            safeDir.deleteRecursively()
        }
    }

    suspend fun installVoiceModelOffline(
        context: Context,
        voice: com.shamia.assistant.model.OfflineVoiceModelSpec,
        onProgress: (pct: Int, status: String) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        if (!isValidHfRepo(voice.hfRepo)) return@withContext false
        val dir = resolveSafeVoiceDir(context.filesDir, voice.id)?.apply { mkdirs() }
            ?: return@withContext false
        onProgress(20, "Fetching ${voice.name} manifest...")
        val cachedConfig = runCatching {
            val url = URL("https://huggingface.co/${voice.hfRepo}/raw/main/config.json")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 4500
                readTimeout = 6000
            }
            try {
                if (conn.responseCode == 200) {
                    val text = readTextBounded(conn.inputStream, MAX_VOICE_CONFIG_BYTES)
                    if (text.isBlank()) return@runCatching false
                    File(dir, "config.json").writeText(text)
                    true
                } else {
                    false
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)

        if (!cachedConfig) {
            return@withContext false
        }
        File(dir, "voice_descriptor.json").writeText(
            JSONObject()
                .put("id", voice.id)
                .put("name", voice.name)
                .put("hfRepo", voice.hfRepo)
                .put("kind", voice.kind.name)
                .toString()
        )
        onProgress(100, "${voice.name} manifest cached (ONNX runtime required)")
        true
    }

    fun isTextOrErrorPayload(file: File): Boolean {
        return runCatching {
            if (!file.isFile || file.length() < 8L) return@runCatching true
            val header = ByteArray(32)
            val read = RandomAccessFile(file, "r").use { raf -> raf.read(header) }
            if (read < 4) return@runCatching true
            // Real binary weights frequently contain NUL bytes or non-printable control bytes;
            // only classify as an HTML/XML/JSON error page when the header is readable text.
            val looksLikeText = (0 until read).all { idx ->
                val b = header[idx].toInt() and 0xFF
                b == 9 || b == 10 || b == 13 || b in 32..126 || b >= 0xC2
            }
            if (!looksLikeText) return@runCatching false
            val ascii = String(header, 0, read, Charsets.UTF_8).trimStart().lowercase()
            ascii.startsWith("<html") || ascii.startsWith("<!doc") || ascii.startsWith("<?xml") || ascii.startsWith("{") || ascii.startsWith("[")
        }.getOrDefault(false)
    }

    fun isAllZeroHeader(file: File): Boolean {
        return runCatching {
            if (!file.isFile || file.length() < 16L) return@runCatching true
            val header = ByteArray(16)
            val read = RandomAccessFile(file, "r").use { raf -> raf.read(header) }
            if (read < 8) return@runCatching true
            (0 until read).all { header[it].toInt() == 0 }
        }.getOrDefault(false)
    }

    fun readHeaderHexPreview(file: File, count: Int = 4): String {
        return runCatching {
            if (!file.isFile || file.length() <= 0L) return@runCatching "empty"
            val buf = ByteArray(count.coerceIn(1, 16))
            val read = RandomAccessFile(file, "r").use { it.read(buf) }
            if (read <= 0) "empty" else (0 until read).joinToString(" ") { "%02X".format(buf[it].toInt() and 0xFF) }
        }.getOrDefault("unreadable")
    }

    fun hasValidBundleHeader(file: File): Boolean {
        return runCatching {
            if (!file.isFile || file.length() < 16L) return@runCatching false
            val header = ByteArray(16)
            RandomAccessFile(file, "r").use { raf ->
                val read = raf.read(header)
                if (read < 8) return@runCatching false
            }
            if ((0 until 16).all { header[it].toInt() == 0 }) return@runCatching false

            val b0 = header[0].toInt() and 0xFF
            val b1 = header[1].toInt() and 0xFF
            val b2 = header[2].toInt() and 0xFF
            val b3 = header[3].toInt() and 0xFF
            // Standard ZIP / ZIP64 archive (PK\x03\x04, PK\x05\x06, PK\x07\x08) used by MediaPipe .task bundles
            val isZip = (b0 == 0x50 && b1 == 0x4B && ((b2 == 0x03 && b3 == 0x04) || (b2 == 0x05 && b3 == 0x06) || (b2 == 0x07 && b3 == 0x08)))
            // TFLite FlatBuffer ("TFL3" at offset 4..7)
            val isTflite = (header[4].toInt() == 'T'.code &&
                header[5].toInt() == 'F'.code &&
                header[6].toInt() == 'L'.code &&
                header[7].toInt() == '3'.code)
            // LiteRT-LM container ("LITERTLM" or "RTLM" at offset 0)
            val magic8 = String(header, 0, 8, Charsets.US_ASCII)
            val isLiteRtLm = magic8 == "LITERTLM" || magic8.startsWith("RTLM")
            if (isZip || isTflite || isLiteRtLm) return@runCatching true

            // Explicitly reject HTML/XML/JSON error pages accidentally saved as weights
            val ascii = String(header, Charsets.UTF_8).trimStart().lowercase()
            if (ascii.startsWith("<html") || ascii.startsWith("<!doc") || ascii.startsWith("<?xml") || ascii.startsWith("{") || ascii.startsWith("[")) {
                Log.w(TAG, "Rejected text/HTML error payload instead of model weights: ${ascii.take(12)}")
                return@runCatching false
            }
            Log.w(TAG, "Unexpected .task header bytes: %02X %02X %02X %02X".format(b0, b1, b2, b3))
            false
        }.getOrDefault(false)
    }

    fun removeVoiceCache(context: Context, voiceId: String) {
        val safeDir = resolveSafeVoiceDir(context.filesDir, voiceId) ?: return
        runCatching {
            safeDir.deleteRecursively()
        }
    }
}
