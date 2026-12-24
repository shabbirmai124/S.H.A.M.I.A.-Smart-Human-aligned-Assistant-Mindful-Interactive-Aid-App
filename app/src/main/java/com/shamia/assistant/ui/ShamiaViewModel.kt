package com.shamia.assistant.ui

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.shamia.assistant.engine.AgentLoop
import com.shamia.assistant.engine.DeviceExecutor
import com.shamia.assistant.engine.DeviceTelemetryMonitor
import com.shamia.assistant.engine.EarconKind
import com.shamia.assistant.engine.IntentEngine
import com.shamia.assistant.engine.MemoryStore
import com.shamia.assistant.engine.ModelBackgroundHub
import com.shamia.assistant.engine.ModelCatalog
import com.shamia.assistant.engine.ModelDownloadManager
import com.shamia.assistant.engine.OfflineCompanion
import com.shamia.assistant.engine.OnDeviceLlmEngine
import com.shamia.assistant.engine.OpenSourceAiRepository
import com.shamia.assistant.engine.RoutineSyllabusStore
import com.shamia.assistant.engine.ShamiaPrompts
import com.shamia.assistant.engine.ShamiaStateDelegates
import com.shamia.assistant.engine.VoiceAssistantEngine
import com.shamia.assistant.model.ActionStatus
import com.shamia.assistant.model.AlarmItem
import com.shamia.assistant.model.AppThemeMode
import com.shamia.assistant.model.ConversationalIntent
import com.shamia.assistant.model.CoreVisualState
import com.shamia.assistant.model.DeviceActionType
import com.shamia.assistant.model.HudMessage
import com.shamia.assistant.model.MessageSource
import com.shamia.assistant.model.OpenSourceModelSpec
import com.shamia.assistant.model.PendingAction
import com.shamia.assistant.model.PermissionCapability
import com.shamia.assistant.model.PermissionPolicy
import com.shamia.assistant.model.RoutineCategory
import com.shamia.assistant.model.UserIdentityProfile
import com.shamia.assistant.model.VoiceGender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ShamiaViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle
) : AndroidViewModel(application) {
    private val store = RoutineSyllabusStore(application)
    private val memoryStore = MemoryStore(application)
    private val telemetryMonitor = DeviceTelemetryMonitor(application)
    val voiceEngine = VoiceAssistantEngine(application)

    private val _ui = MutableStateFlow(ShamiaUiState(clockLabel = clockFormat()))
    val ui: StateFlow<ShamiaUiState> = _ui.asStateFlow()

    val draftInput: StateFlow<String> = savedStateHandle.getStateFlow(KEY_DRAFT_INPUT, "")

    private val idSeq = AtomicLong(1L)
    private fun nextId(prefix: String): String = "$prefix-${System.currentTimeMillis()}-${idSeq.getAndIncrement()}"

    private var generationJob: Job? = null
    private var modelSwitchJob: Job? = null
    private var streamingMessageId: String? = null
    private var lastFallbackVoiceDialog: (() -> Unit)? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val identity = store.loadIdentity()
            val hardware = OpenSourceAiRepository.detectHardware(application)
            val loadedControls = store.loadControls()
            val realDnd = DeviceExecutor.readSystemDndEnabled(application)
            val controls = if (realDnd != null) loadedControls.copy(dnd = realDnd) else loadedControls
            val restoredModelId = savedStateHandle.get<String>(KEY_SELECTED_MODEL_ID)
            val selectedModelId = restoredModelId ?: store.loadSelectedModelId()
            val customModels = store.loadCustomModels()
            val allModels = ModelCatalog.CATALOG + customModels
            val recommended = ModelDownloadManager.recommendSafeDefaultModel(hardware, allModels)
            val savedSpec = allModels.find { it.id == selectedModelId } ?: recommended
            val initialSession = savedStateHandle.get<String>(KEY_CHAT_SESSION_ID)
                ?: "session-${System.currentTimeMillis()}"
            withContext(Dispatchers.Main.immediate) {
                savedStateHandle[KEY_SELECTED_MODEL_ID] = savedSpec.id
                savedStateHandle[KEY_CHAT_SESSION_ID] = initialSession
            }
            val initialGender = VoiceGender.entries.firstOrNull { it.name == store.loadVoiceGender() } ?: VoiceGender.FEMALE
            val initialTheme = AppThemeMode.DARK
            val soundEnabled = store.loadInteractionSoundEnabled()
            voiceEngine.setInteractionSoundEnabled(soundEnabled)

            val verifiedInstalled = OnDeviceLlmEngine.scanAllInstalledModelIds(
                application,
                allModels.map { it.id }
            )
            store.saveInstalledModelIds(verifiedInstalled)
            ModelBackgroundHub.syncInitialPartials(application, allModels.map { it.id })
            val bgNow = ModelBackgroundHub.state.value
            val loadedMemories = runCatching { memoryStore.listMemories() }.getOrDefault(emptyList())

            _ui.update {
                it.copy(
                    chatSessionId = initialSession,
                    identity = identity,
                    hardware = hardware,
                    clockLabel = clockFormat(),
                    routine = store.loadRoutine(),
                    syllabus = store.loadSyllabus(),
                    tasks = store.loadTasks(),
                    notes = store.loadNotes(),
                    memoryEntries = loadedMemories,
                    controls = controls,
                    permissions = store.loadPermissions(),
                    customModels = customModels,
                    installedModelIds = verifiedInstalled + bgNow.newlyInstalledModelIds,
                    modelDownloadProgress = bgNow.downloadProgress,
                    partialDownloadPercents = bgNow.partialPercents,
                    modelDownloadErrors = bgNow.downloadErrors,
                    loadedInRamModelId = bgNow.loadedInRamModelId,
                    loadingInRamModelId = bgNow.loadingInRamModelId,
                    loadedBackendLabel = bgNow.loadedBackendLabel,
                    installedVoiceIds = store.loadInstalledVoiceIds(),
                    selectedModelId = savedSpec.id,
                    recommendedModelId = recommended.id,
                    voiceGender = initialGender,
                    themeMode = initialTheme,
                    interactionSoundEnabled = soundEnabled,
                    showAllModels = store.loadShowAllModels(),
                    ensembleEnabled = store.loadEnsembleEnabled(),
                    ensembleModelIds = store.loadEnsembleIds(),
                    useResearch = store.loadUseResearch(),
                    ollamaEndpoint = store.loadOllamaEndpoint(),
                    serverBaseUrl = store.loadServerBaseUrl(),
                    messages = listOf(buildWelcomeMessage(identity, savedSpec, initialSession))
                )
            }

            // Auto pre-warm the active installed neural model via process-scoped background service
            if (!savedSpec.isBuiltInOffline && verifiedInstalled.contains(savedSpec.id)) {
                ShamiaStateDelegates.preloadModelIntoRam(application, _ui, savedSpec.id)
            }

            voiceEngine.initTts(
                initialGender = initialGender,
                onSpeakingChanged = { isSpeaking ->
                    _ui.update { state ->
                        state.copy(
                            coreState = if (isSpeaking) CoreVisualState.SPEAKING
                            else if (state.coreState == CoreVisualState.SPEAKING) CoreVisualState.IDLE
                            else state.coreState
                        )
                    }
                },
                onSpeechDone = {
                    if (_ui.value.handsFreeVoiceMode && !_ui.value.isGenerating && _ui.value.coreState != CoreVisualState.LISTENING) {
                        viewModelScope.launch {
                            delay(350L)
                            if (_ui.value.handsFreeVoiceMode && !_ui.value.isGenerating && _ui.value.coreState != CoreVisualState.LISTENING) {
                                startVoiceCaptureInternal(lastFallbackVoiceDialog)
                            }
                        }
                    }
                },
                onTtsInitFailed = { errMsg ->
                    _ui.update {
                        it.copy(
                            ttsAvailable = false,
                            voiceReplyEnabled = false,
                            statusBanner = errMsg
                        )
                    }
                }
            )
        }

        // Surface GPU->CPU fallback and OOM guard events directly to the user
        viewModelScope.launch {
            OnDeviceLlmEngine.fallbackEvents.collect { msg ->
                _ui.update { it.copy(statusBanner = msg) }
            }
        }

        // Stay continuously synchronized with process-scoped background downloads, RAM preloading & live hardware telemetry
        viewModelScope.launch {
            var lastRamId: String? = null
            var lastInstalledCount = -1
            ModelBackgroundHub.state.collect { bg ->
                _ui.update { cur ->
                    cur.copy(
                        modelDownloadProgress = bg.downloadProgress,
                        partialDownloadPercents = bg.partialPercents,
                        modelDownloadErrors = bg.downloadErrors,
                        installedModelIds = cur.installedModelIds + bg.newlyInstalledModelIds,
                        loadedInRamModelId = bg.loadedInRamModelId,
                        loadingInRamModelId = bg.loadingInRamModelId,
                        loadedBackendLabel = bg.loadedBackendLabel
                    )
                }
                if (bg.loadedInRamModelId != lastRamId || bg.newlyInstalledModelIds.size != lastInstalledCount) {
                    lastRamId = bg.loadedInRamModelId
                    lastInstalledCount = bg.newlyInstalledModelIds.size
                    launch(Dispatchers.IO) {
                        val liveHw = OpenSourceAiRepository.detectHardware(application)
                        _ui.update { it.copy(hardware = liveHw) }
                    }
                }
            }
        }

        viewModelScope.launch {
            telemetryMonitor.telemetry.collect { snap -> _ui.update { it.copy(telemetry = snap) } }
        }

        viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                val hasActiveAlarm = _ui.value.alarms.any { it.active }
                delay(if (hasActiveAlarm) 1000L else 15_000L)
                val liveHw = OpenSourceAiRepository.detectHardware(application)
                _ui.update {
                    it.copy(
                        nowMillis = System.currentTimeMillis(),
                        clockLabel = clockFormat(),
                        hardware = liveHw
                    )
                }
            }
        }
    }

    private fun buildWelcomeMessage(
        identity: UserIdentityProfile,
        activeSpec: OpenSourceModelSpec,
        sessionId: String
    ): HudMessage {
        val addr = identity.addressAs.trim()
        val greeting = if (addr.isNotEmpty()) "Good to see you, $addr. How can I help today?"
        else "Good to see you. How can I help today?"
        return HudMessage(
            id = "welcome-$sessionId",
            isUser = false,
            sessionId = sessionId,
            modelIdForTurn = activeSpec.id,
            text = greeting,
            timestampLabel = nowLabel(),
            source = MessageSource.OFFLINE_CORE,
            modelLabel = activeSpec.shortName
        )
    }

    private fun nowLabel(): String = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
    private fun clockFormat(): String = SimpleDateFormat("EEE, MMM d · hh:mm a", Locale.getDefault()).format(Date())
    private fun appendMessage(msg: HudMessage) = _ui.update { it.copy(messages = (it.messages + msg).takeLast(80)) }

    fun clearBanner() = _ui.update { it.copy(statusBanner = null) }

    fun updateDraftInput(text: String) {
        savedStateHandle[KEY_DRAFT_INPUT] = text
    }

    fun onMicPermissionDenied() {
        _ui.update {
            it.copy(
                coreState = CoreVisualState.IDLE,
                handsFreeVoiceMode = false,
                liveTranscript = "",
                statusBanner = "Microphone permission denied. You can still type or enable it in Settings."
            )
        }
    }

    fun stopGeneration() {
        val activeMsgId = streamingMessageId
        OnDeviceLlmEngine.cancelGeneration()
        generationJob?.cancel()
        generationJob = null
        streamingMessageId = null
        voiceEngine.stopSpeaking()
        voiceEngine.stopListening()
        voiceEngine.playInteractionEarcon(EarconKind.STOPPED)
        _ui.update { state ->
            val updatedMessages = if (activeMsgId != null) {
                state.messages.map { m ->
                    if (m.id == activeMsgId) {
                        val currentText = m.text.removeSuffix(" ▍").trim()
                        val isPlaceholder = currentText.isEmpty() ||
                            currentText == "Thinking..." ||
                            currentText.startsWith("Loading ") ||
                            currentText.startsWith("Generating on ")
                        m.copy(
                            text = if (isPlaceholder) {
                                "Response stopped."
                            } else {
                                "$currentText\n\n*(Stopped)*"
                            }
                        )
                    } else m
                }
            } else state.messages
            state.copy(
                isGenerating = false,
                handsFreeVoiceMode = false,
                coreState = CoreVisualState.IDLE,
                liveTranscript = "",
                messages = updatedMessages,
                statusBanner = null
            )
        }
    }

    fun startNewChat() {
        startNewChatWithModel(_ui.value.selectedModelId)
    }

    fun startNewChatWithModel(modelId: String) {
        OnDeviceLlmEngine.cancelGeneration()
        generationJob?.cancel()
        generationJob = null
        modelSwitchJob?.cancel()
        streamingMessageId = null
        voiceEngine.stopSpeaking()
        val chosen = _ui.value.allModels.find { it.id == modelId } ?: _ui.value.selectedModel
        store.saveSelectedModelId(chosen.id)
        savedStateHandle[KEY_SELECTED_MODEL_ID] = chosen.id
        ModelBackgroundHub.cancelStalePreload(exceptModelId = chosen.id)
        val hasLocalWeights = chosen.isBuiltInOffline || OnDeviceLlmEngine.hasRealLocalWeights(getApplication(), chosen.id)
        modelSwitchJob = viewModelScope.launch(Dispatchers.IO) {
            OnDeviceLlmEngine.unloadIfDifferent(chosen.id)
            if (!chosen.isBuiltInOffline && hasLocalWeights) {
                ShamiaStateDelegates.preloadModelIntoRam(getApplication(), _ui, chosen.id)
            }
        }
        val freshSession = "session-${System.currentTimeMillis()}"
        savedStateHandle[KEY_CHAT_SESSION_ID] = freshSession
        _ui.update {
            it.copy(
                chatSessionId = freshSession,
                selectedModelId = chosen.id,
                installedModelIds = if (hasLocalWeights) it.installedModelIds + chosen.id else it.installedModelIds,
                isGenerating = false,
                coreState = CoreVisualState.IDLE,
                liveTranscript = "",
                messages = listOf(buildWelcomeMessage(it.identity, chosen, freshSession)),
                statusBanner = if (!hasLocalWeights) "${chosen.name} is not downloaded yet — open Models to download its weights." else null
            )
        }
    }

    fun selectModel(modelId: String) {
        val chosen = _ui.value.allModels.find { it.id == modelId } ?: return
        OnDeviceLlmEngine.cancelGeneration()
        generationJob?.cancel()
        generationJob = null
        modelSwitchJob?.cancel()
        streamingMessageId = null
        voiceEngine.stopSpeaking()
        store.saveSelectedModelId(chosen.id)
        savedStateHandle[KEY_SELECTED_MODEL_ID] = chosen.id
        ModelBackgroundHub.cancelStalePreload(exceptModelId = chosen.id)
        val hasLocalWeights = chosen.isBuiltInOffline || OnDeviceLlmEngine.hasRealLocalWeights(getApplication(), chosen.id)
        modelSwitchJob = viewModelScope.launch(Dispatchers.IO) {
            OnDeviceLlmEngine.unloadIfDifferent(chosen.id)
            if (!chosen.isBuiltInOffline && hasLocalWeights) {
                ShamiaStateDelegates.preloadModelIntoRam(getApplication(), _ui, chosen.id)
            }
        }
        Log.i("ShamiaModelRouter", "MODEL SWITCH -> id=${chosen.id}, name=${chosen.name}, hasLocalWeights=$hasLocalWeights")
        _ui.update { state ->
            val updatedMessages = if (state.messages.size == 1 && state.messages.first().id.startsWith("welcome-")) {
                listOf(buildWelcomeMessage(state.identity, chosen, state.chatSessionId))
            } else {
                state.messages
            }
            val switchBanner = when {
                chosen.isBuiltInOffline -> null
                !hasLocalWeights -> "${chosen.name} is not downloaded yet — download it in Models Hub for authentic responses."
                OnDeviceLlmEngine.isModelHotInRam(chosen.id) -> "${chosen.name} ready in RAM."
                else -> "Switched to ${chosen.name} — loading local weights..."
            }
            state.copy(
                selectedModelId = chosen.id,
                installedModelIds = if (hasLocalWeights) state.installedModelIds + chosen.id else state.installedModelIds,
                isGenerating = false,
                coreState = CoreVisualState.IDLE,
                messages = updatedMessages,
                statusBanner = switchBanner
            )
        }
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        val state = _ui.value
        val addr = state.identity.addressAs.trim()
        val addrSuffix = if (addr.isNotEmpty()) ", $addr" else ""
        val activeSpec = state.selectedModel
        val currentSession = state.chatSessionId

        voiceEngine.stopSpeaking()
        voiceEngine.playInteractionEarcon(EarconKind.SEND_PROMPT)

        appendMessage(
            HudMessage(
                id = nextId("u"),
                isUser = true,
                text = text,
                timestampLabel = nowLabel(),
                sessionId = currentSession,
                modelIdForTurn = activeSpec.id
            )
        )

        val lowerPrompt = text.lowercase(Locale.US)
        if (Regex("\\b(white\\s+(?:theme|mode|background|color)|light\\s+(?:theme|mode)|google\\s+white|dark\\s+(?:theme|mode))\\b").containsMatchIn(lowerPrompt)) {
            val reply = "Dark theme only in v1 to preserve verified WCAG AA contrast."
            appendMessage(HudMessage(nextId("a"), false, reply, nowLabel(), currentSession, activeSpec.id, ConversationalIntent.DEVICE_ACTION, MessageSource.OFFLINE_CORE, activeSpec.name))
            _ui.update { it.copy(statusBanner = reply) }
            if (_ui.value.voiceReplyEnabled) voiceEngine.speak(reply)
            return
        }

        val local = IntentEngine.matchLocalIntent(
            input = text,
            addressAs = addr,
            controls = state.controls,
            telemetry = state.telemetry,
            tasks = state.tasks,
            alarms = state.alarms,
            routine = state.routine,
            syllabus = state.syllabus
        )
        if (local.handled) {
            handleMemoryMutation(local.memoryMutation)
            val action = local.proposedAction
            if (action != null) {
                stageOrExecuteAction(action, local.replyText ?: "Ready$addrSuffix.")
            } else {
                val reply = local.replyText ?: "Done$addrSuffix."
                appendMessage(
                    HudMessage(
                        id = nextId("a"),
                        isUser = false,
                        text = reply,
                        timestampLabel = nowLabel(),
                        sessionId = currentSession,
                        modelIdForTurn = activeSpec.id,
                        intent = local.intent,
                        source = MessageSource.OFFLINE_CORE,
                        modelLabel = activeSpec.name
                    )
                )
                voiceEngine.playInteractionEarcon(EarconKind.REPLY_READY)
                if (_ui.value.voiceReplyEnabled) voiceEngine.speak(reply)
            }
            return
        }

        val intent = IntentEngine.detectConversationalIntent(text)
        val shouldSearch = state.useResearch
        val isolatedHistory = _ui.value.messages
            .filter {
                it.sessionId == currentSession &&
                    it.modelIdForTurn == activeSpec.id &&
                    !it.id.startsWith("welcome-") &&
                    it.text != "Response stopped." &&
                    it.text != "Thinking..."
            }
            .dropLast(1)

        generationJob?.cancel()
        val msgId = nextId("a")
        streamingMessageId = msgId

        appendMessage(
            HudMessage(
                id = msgId,
                isUser = false,
                text = "Thinking...",
                timestampLabel = nowLabel(),
                sessionId = currentSession,
                modelIdForTurn = activeSpec.id,
                intent = intent,
                source = MessageSource.OFFLINE_CORE,
                modelLabel = activeSpec.name
            )
        )
        _ui.update { it.copy(coreState = CoreVisualState.THINKING, isGenerating = true) }

        // Cancel any stale preload for a different model so the user's answer never waits behind an old model
        ModelBackgroundHub.cancelStalePreload(exceptModelId = activeSpec.id)

        generationJob = viewModelScope.launch(Dispatchers.IO) {
            val canCreateNote = IntentEngine.evaluatePermission(_ui.value.permissions, PermissionCapability.MANAGE_MEMORY) != PermissionPolicy.DENY
            val cachedWebSearch = if (shouldSearch && _ui.value.telemetry.isOnline && !_ui.value.ensembleEnabled) {
                com.shamia.assistant.engine.WebSearchClient.searchGoogleAndOpenWeb(text)
            } else null

            // Plan -> Act -> Observe -> Reflect agent loop with 5-call cap & 1-retry reflection
            val (planSteps, toolCalls) = AgentLoop.planFromPrompt(text, shouldSearch)
            val loopResult = AgentLoop.executeLoop(
                planSteps = planSteps,
                initialCalls = toolCalls,
                notesProvider = { _ui.value.notes },
                onCreateNote = { content ->
                    if (canCreateNote) {
                        addNote(content)
                        addMemory(content, "Note")
                    }
                },
                webSearchEnabled = shouldSearch,
                toolInvoker = { req ->
                    if (req.toolName == "web_search" && cachedWebSearch != null) {
                        val (summary, links) = cachedWebSearch
                        com.shamia.assistant.engine.ToolCallResult(
                            toolName = "web_search",
                            succeeded = links.isNotEmpty() || summary.isNotBlank(),
                            output = if (summary.isNotBlank()) summary else "No relevant live web results found."
                        )
                    } else {
                        com.shamia.assistant.engine.AgentToolRegistry.invokeTool(
                            request = req,
                            notesProvider = { _ui.value.notes },
                            onCreateNote = { content ->
                                if (canCreateNote) {
                                    addNote(content)
                                    addMemory(content, "Note")
                                }
                            },
                            webSearchEnabled = shouldSearch
                        )
                    }
                }
            )
            loopResult.proposedActions.forEach { proposed ->
                stageOrExecuteAction(proposed, "Agent requested ${proposed.title}.")
            }

            // 16ms frame-paced streaming token batching via CONFLATED Channel
            val tokenChannel = Channel<String>(Channel.CONFLATED)
            var streamedNatively = false
            val flushJob = launch {
                for (latestPartial in tokenChannel) {
                    if (!isActive) break
                    _ui.update { s ->
                        s.copy(
                            messages = s.messages.map { m ->
                                if (m.id == msgId) m.copy(text = "$latestPartial ▍") else m
                            }
                        )
                    }
                    delay(16L)
                }
            }

            val activeTasks = _ui.value.tasks.filter { !it.completed }.map { it.title }
            val result = if (_ui.value.ensembleEnabled) {
                OpenSourceAiRepository.runEnsembleLocalAndWeb(
                    context = getApplication(),
                    prompt = text,
                    identity = _ui.value.identity,
                    detectedIntent = intent,
                    permissions = _ui.value.permissions,
                    tasksSummary = activeTasks,
                    ollamaEndpoint = _ui.value.ollamaEndpoint,
                    serverBaseUrl = _ui.value.serverBaseUrl,
                    allModels = _ui.value.allModels,
                    ensembleModelIds = _ui.value.ensembleModelIds,
                    useResearch = shouldSearch,
                    routine = _ui.value.routine,
                    syllabus = _ui.value.syllabus,
                    isOnline = _ui.value.telemetry.isOnline
                )
            } else {
                OpenSourceAiRepository.dispatchStrictModelRequest(
                    context = getApplication(),
                    prompt = text,
                    activeSpec = activeSpec,
                    identity = _ui.value.identity,
                    detectedIntent = intent,
                    permissions = _ui.value.permissions,
                    tasksSummary = activeTasks,
                    routine = _ui.value.routine,
                    syllabus = _ui.value.syllabus,
                    sameModelHistory = isolatedHistory,
                    ollamaEndpoint = _ui.value.ollamaEndpoint,
                    serverBaseUrl = _ui.value.serverBaseUrl,
                    useResearch = shouldSearch,
                    isOnline = _ui.value.telemetry.isOnline,
                    isInstalledLocally = _ui.value.installedModelIds.contains(activeSpec.id) ||
                        OpenSourceAiRepository.isModelCachedOnDevice(getApplication(), activeSpec.id),
                    onPhaseChanged = { phaseText ->
                        if (!streamedNatively && isActive) {
                            _ui.update { s ->
                                s.copy(
                                    messages = s.messages.map { m ->
                                        if (m.id == msgId) m.copy(text = phaseText) else m
                                    }
                                )
                            }
                        }
                    },
                    onStreamToken = { partialText ->
                        streamedNatively = true
                        tokenChannel.trySend(partialText)
                    },
                    precomputedWebSearch = cachedWebSearch
                )
            }
            tokenChannel.close()
            flushJob.join()

            val baseReplyText = if (loopResult.observations.isNotEmpty() && result.executionMeta.isOfflineDeterministicFallback) {
                loopResult.observations.joinToString("\n\n") + "\n\n" + result.replyText
            } else result.replyText

            val (cleanText, extractedTip) = ShamiaPrompts.extractCoachingTip(baseReplyText)
            val fallbackTip = if (extractedTip == null && intent == ConversationalIntent.ENGLISH_TUTOR) {
                OfflineCompanion.generateReply(text, addr, _ui.value.identity.fullName, _ui.value.routine, _ui.value.syllabus, activeSpec).coachingTip
            } else extractedTip

            // Only run smooth reveal animation if tokens were not already streamed natively token-by-token
            if (!streamedNatively) {
                val words = cleanText.split(" ")
                val stepSize = (words.size / 14).coerceIn(2, 8)
                var index = stepSize
                while (index < words.size && isActive) {
                    val partial = words.take(index).joinToString(" ") + " ▍"
                    _ui.update { s ->
                        s.copy(
                            messages = s.messages.map { m ->
                                if (m.id == msgId) m.copy(text = partial, modelLabel = result.modelLabel) else m
                            }
                        )
                    }
                    delay(28L)
                    index += stepSize
                }
            }

            if (!isActive) return@launch

            streamingMessageId = null
            val freshHw = OpenSourceAiRepository.detectHardware(getApplication())
            val rt = OnDeviceLlmEngine.runtimeState.value
            _ui.update { s ->
                s.copy(
                    isGenerating = false,
                    coreState = CoreVisualState.IDLE,
                    hardware = freshHw,
                    loadedInRamModelId = rt.loadedModelId,
                    loadingInRamModelId = rt.loadingModelId,
                    loadedBackendLabel = rt.backendLabel,
                    messages = s.messages.map { m ->
                        if (m.id == msgId) {
                            m.copy(
                                text = cleanText,
                                intent = intent,
                                source = result.source,
                                modelLabel = result.modelLabel,
                                executionMeta = result.executionMeta,
                                coachingTip = fallbackTip,
                                showBreathingGuide = intent == ConversationalIntent.MENTAL_SUPPORT,
                                groundingLinks = result.groundingLinks,
                                agentTrace = loopResult.trace,
                                canRetryTimeout = result.timedOut,
                                retryPrompt = if (result.timedOut) text else null
                            )
                        } else m
                    }
                )
            }
            voiceEngine.playInteractionEarcon(EarconKind.REPLY_READY)
            if (_ui.value.voiceReplyEnabled) voiceEngine.speak(cleanText)
        }
    }

    private fun handleMemoryMutation(mutation: IntentEngine.MemoryMutation?) {
        if (IntentEngine.evaluatePermission(_ui.value.permissions, PermissionCapability.MANAGE_MEMORY) == PermissionPolicy.DENY || mutation == null) return
        when (mutation) {
            is IntentEngine.MemoryMutation.AddTask -> addTask(mutation.title, mutation.highPriority)
            IntentEngine.MemoryMutation.ClearCompletedTasks -> clearCompletedTasks()
            is IntentEngine.MemoryMutation.AddNote -> addNote(mutation.content)
        }
    }

    fun stageOrExecuteAction(action: PendingAction, promptText: String, showModalOnAsk: Boolean = false) {
        val policy = IntentEngine.evaluatePermission(_ui.value.permissions, action.capability)
        val addr = _ui.value.identity.addressAs.trim()
        val addrSuffix = if (addr.isNotEmpty()) ", $addr" else ""
        val sessionId = _ui.value.chatSessionId

        when (policy) {
            PermissionPolicy.DENY -> {
                val blockedText = "Blocked by Permission Vault (${action.capability.label} is Deny)$addrSuffix."
                appendMessage(
                    HudMessage(nextId("a"), false, blockedText, nowLabel(), sessionId, source = MessageSource.PERMISSION_GATE, pendingAction = action.copy(status = ActionStatus.BLOCKED))
                )
                _ui.update { it.copy(statusBanner = blockedText) }
            }
            PermissionPolicy.ALWAYS -> {
                val execMsg = runApprovedAction(action)
                appendMessage(HudMessage(nextId("a"), false, execMsg, nowLabel(), sessionId, source = MessageSource.PERMISSION_GATE, pendingAction = action.copy(status = ActionStatus.APPROVED)))
                _ui.update { it.copy(statusBanner = execMsg) }
                if (_ui.value.voiceReplyEnabled) voiceEngine.speak(execMsg)
            }
            PermissionPolicy.ASK -> {
                val msgId = nextId("a")
                val stagedAction = action.copy(status = ActionStatus.PENDING)
                _ui.update {
                    it.copy(
                        coreState = CoreVisualState.AWAITING_PERMISSION,
                        pendingModalAction = if (showModalOnAsk) (msgId to stagedAction) else it.pendingModalAction
                    )
                }
                appendMessage(HudMessage(msgId, false, promptText, nowLabel(), sessionId, source = MessageSource.PERMISSION_GATE, pendingAction = stagedAction))
            }
        }
    }

    private fun runApprovedAction(action: PendingAction): String {
        if (action.type == DeviceActionType.PLAY_MUSIC) {
            val idx = ModelCatalog.AMBIENT_TRACKS.indexOfFirst {
                it.mood.equals(action.targetValue, true) || it.title.contains(action.targetValue, true)
            }.takeIf { it >= 0 } ?: 0
            startTrackByIndex(idx)
        }
        if (action.type == DeviceActionType.SET_ALARM) {
            val mins = action.numericValue.coerceAtLeast(1)
            val durationMs = if (action.durationMillis > 0L) action.durationMillis else mins * 60_000L
            scheduleCountdownAlarm(mins, action.title, durationMs)
        }
        return DeviceExecutor.execute(
            context = getApplication(),
            action = action,
            currentControls = _ui.value.controls,
            policies = _ui.value.permissions,
            userConfirmed = true,
            onControlsUpdated = { updated -> store.saveControls(updated); _ui.update { it.copy(controls = updated) } },
            onBrightnessRequested = { pct -> _ui.update { it.copy(windowBrightnessPct = pct) } },
            onScreenTorchRequested = { on -> _ui.update { it.copy(screenTorchActive = on) } }
        )
    }

    fun turnOffScreenTorch() {
        val updated = _ui.value.controls.copy(flashlight = false)
        store.saveControls(updated)
        _ui.update { it.copy(screenTorchActive = false, controls = updated, statusBanner = "Torch turned OFF.") }
    }

    fun approveActionOnce(messageId: String, phoneOverride: String?) = resolvePendingAction(messageId, phoneOverride, false)
    fun alwaysAllowAction(messageId: String, phoneOverride: String?) = resolvePendingAction(messageId, phoneOverride, true)

    private fun resolvePendingAction(messageId: String, phoneOverride: String?, setAlways: Boolean) {
        val msg = _ui.value.messages.find { it.id == messageId }
        val baseAction = msg?.pendingAction ?: _ui.value.pendingModalAction?.takeIf { it.first == messageId }?.second ?: return
        val resolvedTarget = if (baseAction.type == DeviceActionType.DIAL_CONTACT) {
            val candidate = if (!phoneOverride.isNullOrBlank()) phoneOverride else baseAction.targetValue
            val valid = IntentEngine.validatePhoneNumber(candidate)
            if (valid == null) {
                _ui.update { it.copy(statusBanner = "Please enter a valid phone number (3–15 digits) before approving the call.") }
                return
            }
            valid
        } else baseAction.targetValue
        val finalAction = baseAction.copy(targetValue = resolvedTarget)
        if (setAlways) setPermissionPolicy(finalAction.capability, PermissionPolicy.ALWAYS)
        val execMsg = runApprovedAction(finalAction)
        _ui.update { state ->
            state.copy(
                coreState = CoreVisualState.IDLE,
                pendingModalAction = if (state.pendingModalAction?.first == messageId) null else state.pendingModalAction,
                statusBanner = execMsg,
                messages = state.messages.map { if (it.id == messageId) it.copy(pendingAction = finalAction.copy(status = ActionStatus.APPROVED)) else it }
            )
        }
        if (_ui.value.voiceReplyEnabled) voiceEngine.speak(execMsg)
    }

    fun denyAction(messageId: String) {
        val msg = _ui.value.messages.find { it.id == messageId }
        val action = msg?.pendingAction ?: _ui.value.pendingModalAction?.takeIf { it.first == messageId }?.second ?: return
        val addr = _ui.value.identity.addressAs.trim()
        val addrSuffix = if (addr.isNotEmpty()) ", $addr" else ""
        _ui.update { state ->
            state.copy(
                coreState = CoreVisualState.IDLE,
                pendingModalAction = if (state.pendingModalAction?.first == messageId) null else state.pendingModalAction,
                statusBanner = "Action cancelled cleanly$addrSuffix.",
                messages = state.messages.map { if (it.id == messageId) it.copy(pendingAction = action.copy(status = ActionStatus.DENIED)) else it }
            )
        }
    }

    fun scheduleCountdownAlarm(
        minutes: Int,
        label: String = "S.H.A.M.I.A. Focus Timer",
        durationMillis: Long = minutes * 60_000L
    ) {
        val safeDurationMs = durationMillis.coerceAtLeast(1_000L)
        val displayMins = ((safeDurationMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        val id = nextId("alm")
        val triggerAt = System.currentTimeMillis() + safeDurationMs
        val banner = if (safeDurationMs < 60_000L) {
            "Timer set for ${safeDurationMs / 1000L} second(s)."
        } else {
            "Alarm set for $displayMins minute(s)."
        }
        _ui.update { it.copy(alarms = listOf(AlarmItem(id, label, displayMins, triggerAt, true)) + it.alarms, statusBanner = banner) }
        viewModelScope.launch {
            delay(safeDurationMs)
            val current = _ui.value.alarms.find { it.id == id }
            if (current != null && current.active) {
                voiceEngine.playAlarmChime()
                val addr = _ui.value.identity.addressAs.trim()
                val suffix = if (addr.isNotEmpty()) ", $addr" else ""
                appendMessage(HudMessage(nextId("alm-fire"), false, "Alarm chime complete ($label)$suffix.", nowLabel(), _ui.value.chatSessionId))
                _ui.update { state -> state.copy(alarms = state.alarms.map { if (it.id == id) it.copy(active = false) else it }) }
            }
        }
    }

    fun dismissAlarm(id: String) = _ui.update { s -> s.copy(alarms = s.alarms.filterNot { it.id == id }) }

    private fun startTrackByIndex(index: Int) {
        val safeIdx = index.coerceIn(0, ModelCatalog.AMBIENT_TRACKS.lastIndex)
        val track = ModelCatalog.AMBIENT_TRACKS[safeIdx]
        voiceEngine.setAmbientVolume(_ui.value.musicVolume)
        voiceEngine.startAmbientChord(track.chordFreqs, track.bpm)
        _ui.update { it.copy(musicActive = true, musicPlaying = true, activeTrackIndex = safeIdx, statusBanner = "Playing ${track.title}") }
    }

    fun playAmbientTrack(trackId: String) {
        val idx = ModelCatalog.AMBIENT_TRACKS.indexOfFirst { it.id == trackId }
        if (idx >= 0) { if (_ui.value.activeTrackId == trackId) stopMusic() else startTrackByIndex(idx) }
    }

    fun toggleMusicPlayPause() {
        val s = _ui.value
        if (!s.musicActive) startTrackByIndex(s.activeTrackIndex)
        else if (s.musicPlaying) { voiceEngine.stopAmbientTone(); _ui.update { it.copy(musicPlaying = false) } }
        else { voiceEngine.startAmbientChord(s.activeTrack.chordFreqs, s.activeTrack.bpm); _ui.update { it.copy(musicPlaying = true) } }
    }

    fun nextAmbientTrack() = startTrackByIndex((_ui.value.activeTrackIndex + 1) % ModelCatalog.AMBIENT_TRACKS.size)
    fun stopMusic() { voiceEngine.stopAmbientTone(); _ui.update { it.copy(musicActive = false, musicPlaying = false) } }
    fun setMusicVolume(v: Float) { val vol = v.coerceIn(0.05f, 0.55f); voiceEngine.setAmbientVolume(vol); _ui.update { it.copy(musicVolume = vol) } }

    fun toggleHandsFreeVoiceAssistant(onFallbackToSystemVoiceDialog: (() -> Unit)? = null) {
        lastFallbackVoiceDialog = onFallbackToSystemVoiceDialog
        if (IntentEngine.evaluatePermission(_ui.value.permissions, PermissionCapability.MICROPHONE) == PermissionPolicy.DENY) {
            _ui.update { it.copy(statusBanner = "Microphone blocked in Permission Vault.") }
            return
        }
        val turningOn = !_ui.value.handsFreeVoiceMode
        if (!turningOn) {
            voiceEngine.stopListening()
            voiceEngine.stopSpeaking()
            voiceEngine.playInteractionEarcon(EarconKind.STOPPED)
            _ui.update {
                it.copy(
                    handsFreeVoiceMode = false,
                    coreState = CoreVisualState.IDLE,
                    liveTranscript = "",
                    statusBanner = null
                )
            }
            return
        }
        _ui.update {
            it.copy(
                handsFreeVoiceMode = true,
                voiceReplyEnabled = true,
                statusBanner = "Voice Assistant active — speak naturally."
            )
        }
        startVoiceCaptureInternal(onFallbackToSystemVoiceDialog)
    }

    fun toggleVoiceListening(onFallbackToSystemVoiceDialog: (() -> Unit)? = null) {
        lastFallbackVoiceDialog = onFallbackToSystemVoiceDialog
        if (IntentEngine.evaluatePermission(_ui.value.permissions, PermissionCapability.MICROPHONE) == PermissionPolicy.DENY) {
            _ui.update { it.copy(statusBanner = "Microphone blocked in Permission Vault.") }; return
        }
        if (_ui.value.isBusyOrSpeaking) {
            stopGeneration()
            return
        }
        if (_ui.value.coreState == CoreVisualState.LISTENING) {
            voiceEngine.stopListening()
            voiceEngine.playInteractionEarcon(EarconKind.STOPPED)
            _ui.update { it.copy(coreState = CoreVisualState.IDLE, liveTranscript = "") }
            return
        }
        startVoiceCaptureInternal(onFallbackToSystemVoiceDialog)
    }

    private fun startVoiceCaptureInternal(onFallbackToSystemVoiceDialog: (() -> Unit)?) {
        voiceEngine.stopSpeaking()
        voiceEngine.playInteractionEarcon(EarconKind.LISTEN_START)
        _ui.update { it.copy(coreState = CoreVisualState.LISTENING, liveTranscript = "Listening...") }
        voiceEngine.startListening(
            onPartial = { p -> _ui.update { it.copy(liveTranscript = p) } },
            onFinal = { f -> _ui.update { it.copy(coreState = CoreVisualState.IDLE, liveTranscript = "") }; sendMessage(f) },
            onError = { e -> _ui.update { it.copy(coreState = CoreVisualState.IDLE, liveTranscript = "", statusBanner = e) } },
            onFallbackToSystemVoiceDialog = {
                _ui.update { it.copy(coreState = CoreVisualState.IDLE, liveTranscript = "") }
                onFallbackToSystemVoiceDialog?.invoke()
            }
        )
    }

    fun toggleThemeMode() {
        _ui.update { it.copy(themeMode = AppThemeMode.DARK, statusBanner = "Dark theme only in v1.") }
    }

    fun setThemeMode(mode: AppThemeMode) {
        store.saveThemeMode(AppThemeMode.DARK.name)
        _ui.update {
            it.copy(
                themeMode = AppThemeMode.DARK,
                statusBanner = if (mode == AppThemeMode.LIGHT) "Dark theme only in v1 for WCAG AA contrast." else null
            )
        }
    }

    fun toggleVoiceReply() = _ui.update {
        val next = !it.voiceReplyEnabled
        if (!next) voiceEngine.stopSpeaking()
        it.copy(voiceReplyEnabled = next, statusBanner = if (next) "Voice reply enabled (${it.voiceGender.label})." else "Voice reply muted.")
    }

    fun toggleInteractionSound() {
        val next = !_ui.value.interactionSoundEnabled
        store.saveInteractionSoundEnabled(next)
        voiceEngine.setInteractionSoundEnabled(next)
        if (next) voiceEngine.playInteractionEarcon(EarconKind.LISTEN_START)
        _ui.update { it.copy(interactionSoundEnabled = next, statusBanner = if (next) "Voice interaction sound effects enabled." else "Voice interaction sound effects muted.") }
    }

    fun setVoiceGender(gender: VoiceGender) {
        store.saveVoiceGender(gender.name)
        voiceEngine.setVoiceGender(gender)
        val addr = _ui.value.identity.addressAs.trim()
        val greeting = if (addr.isNotEmpty()) "Hello $addr, " else "Hello, "
        _ui.update { it.copy(voiceGender = gender, statusBanner = "Voice set to ${gender.label}.") }
        if (_ui.value.voiceReplyEnabled) {
            voiceEngine.speak("${greeting}my ${gender.label.lowercase(Locale.US)} voice is ready.")
        }
    }

    fun toggleShowAllModels() {
        val next = !_ui.value.showAllModels
        store.saveShowAllModels(next)
        _ui.update { it.copy(showAllModels = next) }
    }

    fun toggleWebResearch() = _ui.update {
        val next = !it.useResearch
        store.saveUseResearch(next)
        it.copy(
            useResearch = next,
            statusBanner = if (next) "Real-Time Web Search ON — answers will synthesize live web facts." else "Local Offline Mode ON — 100% on-device answers."
        )
    }

    fun toggleEnsembleEnabled() = _ui.update { val next = !it.ensembleEnabled; store.saveEnsembleEnabled(next); it.copy(ensembleEnabled = next) }

    fun toggleInstallModel(modelId: String) =
        ShamiaStateDelegates.installOrRemoveModel(getApplication(), viewModelScope, _ui, store, modelId)

    fun pauseModelDownload(modelId: String) =
        ShamiaStateDelegates.pauseModelDownload(getApplication(), modelId)

    fun clearPartialDownload(modelId: String) =
        ShamiaStateDelegates.clearPartialModelDownload(getApplication(), _ui, modelId)

    fun preloadModelIntoRam(modelId: String) {
        val chosen = _ui.value.allModels.find { it.id == modelId } ?: return
        store.saveSelectedModelId(chosen.id)
        _ui.update { it.copy(selectedModelId = chosen.id) }
        ShamiaStateDelegates.preloadModelIntoRam(getApplication(), _ui, chosen.id)
    }

    fun importLocalModelFile(modelId: String, uri: Uri) =
        ShamiaStateDelegates.importModelTaskFile(getApplication(), viewModelScope, _ui, store, modelId, uri)

    fun toggleInstallVoiceModel(voiceId: String) =
        ShamiaStateDelegates.installOrRemoveVoice(getApplication(), viewModelScope, _ui, store, voiceId)

    fun addCustomModel(name: String, hfOrOllama: String, minRamGb: Int) {
        val cleanName = name.trim()
        val rawRepo = hfOrOllama.trim()
            .removePrefix("https://huggingface.co/")
            .removePrefix("http://huggingface.co/")
            .trim('/')
        if (cleanName.isEmpty() || rawRepo.isEmpty()) return
        val isHfRepo = rawRepo.contains("/")
        if (isHfRepo && !ModelDownloadManager.isValidHfRepo(rawRepo)) {
            _ui.update {
                it.copy(statusBanner = "Invalid Hugging Face repo. Use owner/model-name format (letters, numbers, ., _, -).")
            }
            return
        }
        val tag = if (!isHfRepo) rawRepo else rawRepo.substringAfterLast("/")
        if (!Regex("^[A-Za-z0-9._:-]+$").matches(tag)) {
            _ui.update {
                it.copy(statusBanner = "Invalid model tag. Use only letters, numbers, ., _, :, or -.")
            }
            return
        }
        val clampedRam = minRamGb.coerceIn(1, 32)
        val spec = OpenSourceModelSpec(
            id = nextId("custom"),
            name = cleanName,
            provider = "Custom Open Source",
            params = "Custom",
            sizeLabel = "${clampedRam}.0 GB Est.",
            minRamGb = clampedRam,
            chipsetNote = "Custom HF / Ollama",
            hfRepo = if (isHfRepo) rawRepo else null,
            ollamaTag = tag,
            cloudModelId = tag,
            hfInferenceModelId = if (isHfRepo) rawRepo else null,
            summary = "Added from $rawRepo. Download weights or import a .task/.bin file to run offline.",
            isCustom = true
        )
        val updated = _ui.value.customModels + spec
        store.saveCustomModels(updated)
        _ui.update {
            it.copy(
                customModels = updated,
                statusBanner = "Added $cleanName. Download weights or import a .task/.bin file to run offline."
            )
        }
    }

    fun toggleEnsembleMember(modelId: String) {
        val cur = _ui.value.ensembleModelIds.toMutableList()
        if (cur.contains(modelId)) { if (cur.size > 1) cur.remove(modelId) }
        else { if (cur.size >= 3) cur.removeAt(0); cur.add(modelId) }
        store.saveEnsembleIds(cur); _ui.update { it.copy(ensembleModelIds = cur) }
    }

    fun updateEndpointsAndTest(ollamaUrl: String, serverUrl: String) {
        val cleanO = ollamaUrl.trim()
        val cleanS = serverUrl.trim()
        if (cleanO.isNotEmpty() && !OpenSourceAiRepository.isSafeEndpointUrl(cleanO)) {
            _ui.update {
                it.copy(ollamaTestStatus = "Blocked unsafe Ollama URL. Use https:// for remote hosts or http://127.0.0.1 / localhost.")
            }
            return
        }
        if (cleanS.isNotEmpty() && !OpenSourceAiRepository.isSafeEndpointUrl(cleanS)) {
            _ui.update {
                it.copy(ollamaTestStatus = "Blocked unsafe server URL. Use https:// for remote hosts or http://127.0.0.1 / localhost.")
            }
            return
        }
        store.saveOllamaEndpoint(cleanO); store.saveServerBaseUrl(cleanS)
        _ui.update { it.copy(ollamaEndpoint = cleanO, serverBaseUrl = cleanS, ollamaTestStatus = "Testing $cleanO...") }
        viewModelScope.launch {
            val tags = OpenSourceAiRepository.testLocalEndpoint(cleanO)
            val msg = if (tags.isNotEmpty()) "Connected! Models: ${tags.take(6).joinToString(", ")}" else "No external Ollama needed — Built-in Local Hardware Engine is active."
            _ui.update { it.copy(ollamaTestStatus = msg) }
        }
    }

    fun updateIdentity(fullName: String, addressAs: String) {
        val updated = UserIdentityProfile(fullName.trim(), addressAs.trim())
        store.saveIdentity(updated)
        val greeting = if (updated.addressAs.isNotEmpty()) "Good to see you, ${updated.addressAs}. How can I help today?"
        else "Good to see you. How can I help today?"
        _ui.update { state ->
            val updatedMessages = state.messages.map { m ->
                if (m.id.startsWith("welcome-")) m.copy(text = greeting) else m
            }
            state.copy(
                identity = updated,
                messages = updatedMessages,
                statusBanner = if (updated.fullName.isNotEmpty()) "Profile saved for ${updated.fullName}." else "Profile updated."
            )
        }
    }

    fun setPermissionPolicy(cap: PermissionCapability, policy: PermissionPolicy) {
        store.savePermission(cap, policy); _ui.update { it.copy(permissions = it.permissions + (cap to policy)) }
    }

    fun addTask(title: String, highPriority: Boolean = false) = ShamiaStateDelegates.addTask(_ui, store, title, highPriority)
    fun toggleTask(id: String) = _ui.update { val n = it.tasks.map { t -> if (t.id == id) t.copy(completed = !t.completed) else t }; store.saveTasks(n); it.copy(tasks = n) }
    fun deleteTask(id: String) = _ui.update { val n = it.tasks.filterNot { t -> t.id == id }; store.saveTasks(n); it.copy(tasks = n) }
    fun clearCompletedTasks() = _ui.update { val n = it.tasks.filterNot { t -> t.completed }; store.saveTasks(n); it.copy(tasks = n) }
    fun addNote(content: String) = ShamiaStateDelegates.addNote(_ui, store, content)
    fun deleteNote(id: String) = _ui.update { val n = it.notes.filterNot { m -> m.id == id }; store.saveNotes(n); it.copy(notes = n) }
    fun addRoutine(timeLabel: String, title: String, category: RoutineCategory = RoutineCategory.STUDY) =
        ShamiaStateDelegates.addRoutine(_ui, store, timeLabel, title, category)
    fun toggleRoutine(id: String) = _ui.update { val n = it.routine.map { r -> if (r.id == id) r.copy(completed = !r.completed) else r }; store.saveRoutine(n); it.copy(routine = n) }
    fun deleteRoutine(id: String) = _ui.update { val n = it.routine.filterNot { r -> r.id == id }; store.saveRoutine(n); it.copy(routine = n) }
    fun addSyllabus(courseCode: String, courseTitle: String, topic: String, examNote: String = "") =
        ShamiaStateDelegates.addSyllabus(_ui, store, courseCode, courseTitle, topic, examNote)
    fun toggleSyllabus(id: String) = _ui.update { val n = it.syllabus.map { s -> if (s.id == id) s.copy(completed = !s.completed) else s }; store.saveSyllabus(n); it.copy(syllabus = n) }
    fun deleteSyllabus(id: String) = _ui.update { val n = it.syllabus.filterNot { s -> s.id == id }; store.saveSyllabus(n); it.copy(syllabus = n) }

    fun requestStudyPlanFromRoutineAndSyllabus() {
        val rStr = _ui.value.routine.filter { !it.completed }.joinToString("; ") { "${it.timeLabel} (${it.title})" }.ifBlank { "General Study Blocks" }
        val sStr = _ui.value.syllabus.filter { !it.completed }.joinToString("; ") { "${it.courseCode} ${it.courseTitle}: ${it.topic}" }.ifBlank { "Core Subjects" }
        sendMessage("Build a practical step-by-step study plan based on my daily routine [$rStr] and my university syllabus [$sStr].")
    }

    // Tier-2 SQLite Persistent Memory CRUD
    fun addMemory(content: String, category: String = "General") {
        val clean = content.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            memoryStore.addMemory(clean, category)
            val query = _ui.value.memorySearchQuery
            val list = if (query.isBlank()) memoryStore.listMemories() else memoryStore.searchMemories(query)
            _ui.update { it.copy(memoryEntries = list, statusBanner = "Memory saved locally.") }
        }
    }

    fun updateMemory(id: Long, content: String, category: String) {
        val clean = content.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            memoryStore.updateMemory(id, clean, category)
            val query = _ui.value.memorySearchQuery
            val list = if (query.isBlank()) memoryStore.listMemories() else memoryStore.searchMemories(query)
            _ui.update { it.copy(memoryEntries = list, statusBanner = "Memory updated.") }
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryStore.deleteMemory(id)
            val query = _ui.value.memorySearchQuery
            val list = if (query.isBlank()) memoryStore.listMemories() else memoryStore.searchMemories(query)
            _ui.update { it.copy(memoryEntries = list, statusBanner = "Memory deleted.") }
        }
    }

    fun searchMemories(query: String) {
        _ui.update { it.copy(memorySearchQuery = query) }
        viewModelScope.launch(Dispatchers.IO) {
            val list = if (query.isBlank()) memoryStore.listMemories() else memoryStore.searchMemories(query)
            _ui.update { current ->
                if (current.memorySearchQuery == query) current.copy(memoryEntries = list) else current
            }
        }
    }

    fun exportDataZipToUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val memoriesJson = memoryStore.exportAsJson()
                val vaultJson = store.exportAllAsJson()
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    ZipOutputStream(out).use { zos ->
                        zos.putNextEntry(ZipEntry("memories.json"))
                        zos.write(memoriesJson.toByteArray(Charsets.UTF_8))
                        zos.closeEntry()
                        zos.putNextEntry(ZipEntry("vault_data.json"))
                        zos.write(vaultJson.toByteArray(Charsets.UTF_8))
                        zos.closeEntry()
                    }
                } ?: error("Could not open export destination stream.")
            }
            _ui.update {
                it.copy(
                    statusBanner = res.fold(
                        onSuccess = { "Exported local backup (memories.json + vault_data.json)." },
                        onFailure = { e -> "Export failed: ${e.message}" }
                    )
                )
            }
        }
    }

    fun wipeAllData() {
        stopGeneration()
        stopMusic()
        modelSwitchJob?.cancel()
        ModelBackgroundHub.pauseAllDownloads(getApplication())
        val freshSession = "session-${System.currentTimeMillis()}"
        savedStateHandle[KEY_DRAFT_INPUT] = ""
        savedStateHandle[KEY_CHAT_SESSION_ID] = freshSession
        savedStateHandle[KEY_SELECTED_MODEL_ID] = "offline-core"
        viewModelScope.launch(Dispatchers.IO) {
            memoryStore.clearAll()
            store.wipeAllLocalData()
            val defaultIdentity = UserIdentityProfile()
            val offlineSpec = ModelCatalog.CATALOG.first()
            val preservedInstalled = _ui.value.installedModelIds + "offline-core"
            _ui.update {
                ShamiaUiState(
                    chatSessionId = freshSession,
                    identity = defaultIdentity,
                    hardware = it.hardware,
                    telemetry = it.telemetry,
                    clockLabel = clockFormat(),
                    selectedModelId = offlineSpec.id,
                    installedModelIds = preservedInstalled,
                    permissions = store.loadPermissions(),
                    messages = listOf(buildWelcomeMessage(defaultIdentity, offlineSpec, freshSession)),
                    statusBanner = "All local data, notes, tasks, and memories wiped."
                )
            }
        }
    }

    override fun onCleared() {
        modelSwitchJob?.cancel()
        generationJob?.cancel()
        OnDeviceLlmEngine.cancelGeneration()
        memoryStore.close()
        telemetryMonitor.release()
        voiceEngine.release()
        super.onCleared()
    }

    companion object {
        const val KEY_SELECTED_MODEL_ID = "selected_model_id"
        const val KEY_CHAT_SESSION_ID = "chat_session_id"
        const val KEY_DRAFT_INPUT = "draft_input"
    }
}
