package com.shamia.assistant.engine

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.sin

enum class EarconKind {
    LISTEN_START,
    SEND_PROMPT,
    REPLY_READY,
    STOPPED
}

class VoiceAssistantEngine(private val context: Context) {

    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    @Volatile
    private var ttsInitFailed = false
    @Volatile
    private var pendingSpeakText: String? = null
    private var speakingChangedCallback: ((Boolean) -> Unit)? = null
    private var speechDoneCallback: (() -> Unit)? = null
    private var ttsInitFailedCallback: ((String) -> Unit)? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private val listeningGeneration = AtomicInteger(0)
    private var currentVoiceGender: com.shamia.assistant.model.VoiceGender =
        com.shamia.assistant.model.VoiceGender.FEMALE
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var ambientJob: Job? = null
    private var lastAmbientChords: List<Double> = emptyList()
    private var lastAmbientBpm: Int = 64
    @Volatile
    private var ambientPausedForTts = false
    @Volatile
    private var ambientVolume: Float = 0.25f
    @Volatile
    private var interactionSoundEnabled: Boolean = true

    private fun requestTransientAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        stopSpeaking()
                    }
                }
                .build()
            focusRequest = req
            am.requestAudioFocus(req)
        }
    }

    private fun abandonTransientAudioFocus() {
        val am = audioManager ?: return
        val req = focusRequest ?: return
        runCatching { am.abandonAudioFocusRequest(req) }
        focusRequest = null
    }

    fun initTts(
        initialGender: com.shamia.assistant.model.VoiceGender = com.shamia.assistant.model.VoiceGender.FEMALE,
        onSpeakingChanged: (Boolean) -> Unit,
        onSpeechDone: (() -> Unit)? = null,
        onTtsInitFailed: ((String) -> Unit)? = null
    ) {
        currentVoiceGender = initialGender
        speakingChangedCallback = onSpeakingChanged
        speechDoneCallback = onSpeechDone
        ttsInitFailedCallback = onTtsInitFailed
        runCatching { tts?.shutdown() }
        ttsReady = false
        ttsInitFailed = false
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale.US)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.UK)
                }
                ttsReady = true
                ttsInitFailed = false
                applyVoiceProfile(currentVoiceGender)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        mainHandler.post { speakingChangedCallback?.invoke(true) }
                    }

                    override fun onDone(utteranceId: String?) {
                        abandonTransientAudioFocus()
                        resumeAmbientAfterTtsIfNeeded()
                        mainHandler.post {
                            speakingChangedCallback?.invoke(false)
                            speechDoneCallback?.invoke()
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        abandonTransientAudioFocus()
                        resumeAmbientAfterTtsIfNeeded()
                        mainHandler.post { speakingChangedCallback?.invoke(false) }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        abandonTransientAudioFocus()
                        resumeAmbientAfterTtsIfNeeded()
                        mainHandler.post { speakingChangedCallback?.invoke(false) }
                    }
                })
                pendingSpeakText?.let { queued ->
                    pendingSpeakText = null
                    speak(queued)
                }
            } else {
                ttsReady = false
                ttsInitFailed = true
                pendingSpeakText = null
                mainHandler.post {
                    ttsInitFailedCallback?.invoke("Text-to-Speech unavailable on this device — voice output disabled.")
                }
            }
        }
    }

    private fun resumeAmbientAfterTtsIfNeeded() {
        if (ambientPausedForTts) {
            ambientPausedForTts = false
            startAmbientChord(lastAmbientChords, lastAmbientBpm)
        }
    }

    fun setInteractionSoundEnabled(enabled: Boolean) {
        interactionSoundEnabled = enabled
    }

    fun playInteractionEarcon(kind: EarconKind) {
        if (!interactionSoundEnabled) return
        val notes: List<Pair<Double, Int>> = when (kind) {
            EarconKind.LISTEN_START -> listOf(440.0 to 70, 659.25 to 95)
            EarconKind.SEND_PROMPT -> listOf(528.0 to 55)
            EarconKind.REPLY_READY -> listOf(523.25 to 65, 659.25 to 85)
            EarconKind.STOPPED -> listOf(460.0 to 60, 330.0 to 80)
        }
        audioScope.launch {
            val sampleRate = 22050
            for ((freq, durationMs) in notes) {
                val count = ((sampleRate * durationMs) / 1000.0).toInt().coerceAtLeast(256)
                val buf = ShortArray(count)
                for (i in 0 until count) {
                    val progress = i.toDouble() / count
                    val env = sin(PI * progress)
                    val sample = (sin(2.0 * PI * freq * i / sampleRate) * 4200 * env).toInt()
                    buf[i] = sample.coerceIn(-32767, 32767).toShort()
                }
                val track = runCatching {
                    AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(buf.size * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                }.getOrNull() ?: continue
                try {
                    if (track.state == AudioTrack.STATE_INITIALIZED) {
                        runCatching {
                            track.write(buf, 0, buf.size)
                            track.play()
                        }
                        delay(durationMs.toLong() + 15L)
                    }
                } finally {
                    runCatching { track.stop() }
                    runCatching { track.release() }
                }
            }
        }
    }

    fun setVoiceGender(gender: com.shamia.assistant.model.VoiceGender) {
        currentVoiceGender = gender
        if (ttsReady) {
            applyVoiceProfile(gender)
        }
    }

    private fun applyVoiceProfile(gender: com.shamia.assistant.model.VoiceGender) {
        val engine = tts ?: return
        val voices = runCatching { engine.voices }.getOrNull().orEmpty()
        val englishVoices = voices.filter { v ->
            v.locale?.language.equals("en", ignoreCase = true)
        }.sortedWith(
            compareBy<android.speech.tts.Voice> { it.isNetworkConnectionRequired }
                .thenByDescending { it.quality }
        )
        val preferredTokens = if (gender == com.shamia.assistant.model.VoiceGender.FEMALE) {
            listOf("female", "#female", "f00", "sfg", "gba", "gbc", "tpf", "iom", "iob")
        } else {
            listOf("male", "#male", "m00", "iol", "rjs", "gbb", "gbd", "tpd", "iod")
        }
        val matched = englishVoices.firstOrNull { voice ->
            val n = voice.name.lowercase(Locale.US)
            preferredTokens.any { token -> n.contains(token) } &&
                !(gender == com.shamia.assistant.model.VoiceGender.MALE && n.contains("female"))
        } ?: englishVoices.firstOrNull()
        if (matched != null) {
            runCatching { engine.voice = matched }
        }
        runCatching {
            if (gender == com.shamia.assistant.model.VoiceGender.FEMALE) {
                engine.setPitch(1.04f)
            } else {
                engine.setPitch(0.88f)
            }
            engine.setSpeechRate(0.95f)
        }
    }

    fun speak(text: String) {
        val clean = text
            .replace(Regex("```[\\s\\S]*?```"), " code block ")
            .replace(Regex("\\[(?:Active )?Model:[^\\]]+\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[ENG_TIP:[^\\]]+\\]"), "")
            .replace(Regex("\\[COACH_TIP\\][\\s\\S]*?\\[/COACH_TIP\\]"), "")
            .replace(Regex("[*_`#•]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (clean.isEmpty() || ttsInitFailed) return
        if (!ttsReady) {
            pendingSpeakText = clean
            if (tts == null) {
                initTts(currentVoiceGender, speakingChangedCallback ?: {}, speechDoneCallback, ttsInitFailedCallback)
            }
            return
        }
        if (ambientJob?.isActive == true) {
            ambientPausedForTts = true
            stopAmbientTone()
        }
        requestTransientAudioFocus()
        val status = runCatching {
            tts?.speak(clean.take(900), TextToSpeech.QUEUE_FLUSH, null, "shamia_${System.currentTimeMillis()}")
                ?: TextToSpeech.ERROR
        }.getOrDefault(TextToSpeech.ERROR)
        if (status == TextToSpeech.ERROR) {
            abandonTransientAudioFocus()
            resumeAmbientAfterTtsIfNeeded()
            mainHandler.post { speakingChangedCallback?.invoke(false) }
        }
    }

    fun stopSpeaking() {
        pendingSpeakText = null
        runCatching { tts?.stop() }
        abandonTransientAudioFocus()
        resumeAmbientAfterTtsIfNeeded()
        mainHandler.post { speakingChangedCallback?.invoke(false) }
    }

    fun startListening(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit,
        onFallbackToSystemVoiceDialog: (() -> Unit)? = null
    ) {
        val generation = listeningGeneration.incrementAndGet()
        mainHandler.post {
            if (listeningGeneration.get() != generation) return@post
            runCatching {
                if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                    if (onFallbackToSystemVoiceDialog != null) {
                        onFallbackToSystemVoiceDialog()
                    } else {
                        onError("Install or enable Google Speech Services to use voice input.")
                    }
                    return@post
                }
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}

                        override fun onPartialResults(partialResults: Bundle?) {
                            if (listeningGeneration.get() != generation) return
                            val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val partial = list?.firstOrNull().orEmpty()
                            if (partial.isNotBlank()) onPartial(partial)
                        }

                        override fun onResults(results: Bundle?) {
                            if (listeningGeneration.get() != generation) return
                            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val best = list?.firstOrNull().orEmpty().trim()
                            if (best.isNotEmpty()) onFinal(best) else onError("No speech detected—tap the mic to try again.")
                        }

                        override fun onError(error: Int) {
                            if (listeningGeneration.get() != generation) return
                            // If inline SpeechRecognizer service fails on device/emulator, automatically launch Android's System Voice Dialog
                            val shouldFallback = error == SpeechRecognizer.ERROR_CLIENT ||
                                error == SpeechRecognizer.ERROR_SERVER ||
                                error == SpeechRecognizer.ERROR_NETWORK ||
                                error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                                error == 12 || // ERROR_LANGUAGE_NOT_SUPPORTED
                                error == 13    // ERROR_LANGUAGE_UNAVAILABLE
                            if (shouldFallback && onFallbackToSystemVoiceDialog != null) {
                                onFallbackToSystemVoiceDialog()
                                return
                            }
                            val msg = when (error) {
                                SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error."
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Grant Microphone permission in Android Settings."
                                SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that clearly—tap the mic or core to speak again."
                                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard—tap the mic whenever you're ready."
                                else -> "Tap the mic again to speak."
                            }
                            onError(msg)
                        }
                    })
                }

                // Do NOT force EXTRA_PREFER_OFFLINE=true so voice recognition works reliably across all Android phones & emulators
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                }
                speechRecognizer?.startListening(intent)
            }.onFailure {
                if (listeningGeneration.get() != generation) return@onFailure
                if (onFallbackToSystemVoiceDialog != null) {
                    onFallbackToSystemVoiceDialog()
                } else {
                    onError("Could not start microphone listener on this device.")
                }
            }
        }
    }

    fun stopListening() {
        listeningGeneration.incrementAndGet()
        mainHandler.post {
            runCatching { speechRecognizer?.stopListening() }
            runCatching { speechRecognizer?.cancel() }
        }
    }

    fun setAmbientVolume(volume: Float) {
        ambientVolume = volume.coerceIn(0.05f, 0.55f)
    }

    fun startAmbientChord(chordFreqs: List<Double>, bpm: Int = 64) {
        stopAmbientTone()
        val freqs = if (chordFreqs.isNotEmpty()) chordFreqs else listOf(146.83, 220.0, 261.63, 329.63)
        lastAmbientChords = freqs
        lastAmbientBpm = bpm
        val beatMs = (60_000L / bpm.coerceIn(45, 110))
        ambientJob = audioScope.launch {
            val sampleRate = 22050
            val chunkSamples = sampleRate / 2
            val buffer = ShortArray(chunkSamples)
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(chunkSamples * 2)

            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull() ?: return@launch

            try {
                if (track.state != AudioTrack.STATE_INITIALIZED) return@launch
                runCatching { track.play() }
                var sampleOffset = 0L
                var step = 0
                while (isActive) {
                    val activeArp = freqs[step % freqs.size]
                    val root = freqs.first()
                    val fifth = freqs.getOrElse(1) { root * 1.5 }
                    val vol = ambientVolume * 2200.0
                    for (i in 0 until chunkSamples) {
                        val t = (sampleOffset + i).toDouble() / sampleRate
                        val pad = 0.45 * sin(2.0 * PI * root * t) +
                            0.30 * sin(2.0 * PI * fifth * t) +
                            0.25 * sin(2.0 * PI * activeArp * t)
                        val shimmer = 0.85 + 0.15 * sin(2.0 * PI * 0.25 * t)
                        buffer[i] = (pad * shimmer * vol).toInt().coerceIn(-32767, 32767).toShort()
                    }
                    sampleOffset += chunkSamples
                    step += 1
                    runCatching { track.write(buffer, 0, buffer.size) }
                    if (!isActive) break
                }
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }
    }

    fun stopAmbientTone() {
        ambientJob?.cancel()
        ambientJob = null
    }

    fun playAlarmChime() {
        audioScope.launch {
            val sampleRate = 22050
            val notes = listOf(523.25, 659.25, 783.99)
            for (freq in notes) {
                val count = (sampleRate * 0.28).toInt()
                val buf = ShortArray(count)
                for (i in 0 until count) {
                    val env = 1.0 - (i.toDouble() / count)
                    buf[i] = (sin(2.0 * PI * freq * i / sampleRate) * 7500 * env).toInt().toShort()
                }
                val track = runCatching {
                    AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(buf.size * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                }.getOrNull() ?: continue
                try {
                    if (track.state == AudioTrack.STATE_INITIALIZED) {
                        runCatching {
                            track.write(buf, 0, buf.size)
                            track.play()
                        }
                        delay(320)
                    }
                } finally {
                    runCatching { track.stop() }
                    runCatching { track.release() }
                }
            }
        }
    }

    fun release() {
        listeningGeneration.incrementAndGet()
        ambientPausedForTts = false
        stopAmbientTone()
        abandonTransientAudioFocus()
        audioScope.cancel()
        val sr = speechRecognizer
        speechRecognizer = null
        mainHandler.post { runCatching { sr?.destroy() } }
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
        pendingSpeakText = null
    }
}
