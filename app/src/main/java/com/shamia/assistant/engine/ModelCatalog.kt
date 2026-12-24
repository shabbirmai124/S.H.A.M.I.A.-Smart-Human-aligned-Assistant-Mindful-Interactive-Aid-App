package com.shamia.assistant.engine

import com.shamia.assistant.model.AmbientTrack
import com.shamia.assistant.model.OfflineVoiceModelSpec
import com.shamia.assistant.model.OpenSourceModelSpec
import com.shamia.assistant.model.VoiceModelKind

object ModelCatalog {

    /**
     * Strict 1-to-1 Open-Weight Catalog.
     * Every entry's hfRepo, ollamaTag, and hfInferenceModelId correspond strictly to that exact model
     * — zero cross-wiring or silent substitution between different models.
     */
    val CATALOG: List<OpenSourceModelSpec> = listOf(
        OpenSourceModelSpec(
            id = "offline-core",
            name = "S.H.A.M.I.A. Offline Core",
            provider = "Built-In 0 MB Local Engine",
            params = "0 MB Instant",
            sizeLabel = "0 MB Built-In",
            minRamGb = 1,
            runtimeLabel = "Built-In Local Engine",
            hfRepo = null,
            ollamaTag = null,
            cloudModelId = "",
            hfInferenceModelId = null,
            styleProfile = "Deterministic local rules for math, notes, study planning, and device intents (not a language model).",
            summary = "Offline Core — not a language model. For conversational AI, download a model.",
            isBuiltInOffline = true,
            supportsOfflineInstall = false,
            isPrimaryVerified = true
        ),
        OpenSourceModelSpec(
            id = "smollm2-360m-webgpu",
            name = "SmolLM 135M (LiteRT)",
            provider = "Hugging Face Apache 2.0 · Direct .task",
            params = "135M Q8",
            sizeLabel = "0.17 GB (175 MB)",
            minRamGb = 2,
            runtimeLabel = "On-Device LiteRT + Ollama",
            hfRepo = "litert-community/SmolLM-135M-Instruct",
            ollamaTag = "smollm:135m",
            cloudModelId = "",
            hfInferenceModelId = "HuggingFaceTB/SmolLM-135M-Instruct",
            styleProfile = "Lightweight local text generation for constrained RAM devices.",
            summary = "Primary LiteRT target (~175 MB). Requires physical-device testing for tok/s benchmarks.",
            isPrimaryVerified = true
        ),
        OpenSourceModelSpec(
            id = "qwen25-0.5b-webgpu",
            name = "Qwen 2.5 0.5B Instruct",
            provider = "Alibaba Apache 2.0 · Direct .task",
            params = "0.5B Q8",
            sizeLabel = "0.5 GB Download",
            minRamGb = 2,
            runtimeLabel = "On-Device LiteRT + Ollama",
            hfRepo = "litert-community/Qwen2.5-0.5B-Instruct",
            ollamaTag = "qwen2.5:0.5b",
            cloudModelId = "",
            hfInferenceModelId = "Qwen/Qwen2.5-0.5B-Instruct",
            styleProfile = "Fast, concise local inference for 2GB+ Android devices.",
            summary = "Primary LiteRT target (~529 MB). Ungated .task bundle download.",
            isPrimaryVerified = true
        ),
        OpenSourceModelSpec(
            id = "qwen25-1.5b-edge",
            name = "Qwen 2.5 1.5B Instruct",
            provider = "Alibaba Apache 2.0 · Direct .task",
            params = "1.5B Q8",
            sizeLabel = "1.5 GB Download",
            minRamGb = 3,
            runtimeLabel = "On-Device LiteRT + Ollama",
            hfRepo = "litert-community/Qwen2.5-1.5B-Instruct",
            ollamaTag = "qwen2.5:1.5b",
            cloudModelId = "",
            hfInferenceModelId = "Qwen/Qwen2.5-1.5B-Instruct",
            styleProfile = "Balanced local reasoning, coding help, and English tutoring.",
            summary = "Primary LiteRT target (~1.5 GB). Recommended starting model on 3GB+ RAM.",
            isPrimaryVerified = true
        ),
        OpenSourceModelSpec(
            id = "qwen25-3b-edge",
            name = "Qwen 2.5 3B Instruct",
            provider = "Alibaba Apache 2.0 · Experimental",
            params = "3B Q8",
            sizeLabel = "2.9 GB Download",
            minRamGb = 4,
            runtimeLabel = "Experimental · LiteRT + Ollama",
            hfRepo = "litert-community/Qwen2.5-3B-Instruct",
            ollamaTag = "qwen2.5:3b",
            cloudModelId = "",
            hfInferenceModelId = "Qwen/Qwen2.5-3B-Instruct",
            styleProfile = "Multi-step reasoning and writing on 4GB+ phones.",
            summary = "Experimental — heavy RAM/thermal footprint on mobile CPUs."
        ),
        OpenSourceModelSpec(
            id = "deepseek-r1-1.5b",
            name = "DeepSeek-R1 Distill 1.5B",
            provider = "DeepSeek MIT · Direct .task",
            params = "1.5B Q8",
            sizeLabel = "1.6 GB Download",
            minRamGb = 4,
            runtimeLabel = "On-Device LiteRT + Ollama",
            hfRepo = "litert-community/DeepSeek-R1-Distill-Qwen-1.5B",
            ollamaTag = "deepseek-r1:1.5b",
            cloudModelId = "",
            hfInferenceModelId = "deepseek-ai/DeepSeek-R1-Distill-Qwen-1.5B",
            styleProfile = "Step-by-step analytical reasoning and math.",
            summary = "Primary LiteRT target (~1.6 GB). Ungated .task bundle download.",
            isPrimaryVerified = true
        ),
        OpenSourceModelSpec(
            id = "phi35-mini-free",
            name = "Phi-4 Mini Instruct",
            provider = "Microsoft MIT · Direct .task",
            params = "3.8B Q4",
            sizeLabel = "2.4 GB Download",
            minRamGb = 6,
            runtimeLabel = "On-Device LiteRT + Ollama",
            hfRepo = "litert-community/Phi-4-mini-instruct",
            ollamaTag = "phi4-mini",
            cloudModelId = "",
            hfInferenceModelId = "microsoft/Phi-4-mini-instruct",
            styleProfile = "STEM reasoning and code explanations for 6GB+ devices.",
            summary = "Primary LiteRT target (~2.4 GB). Best on 6GB+ RAM smartphones.",
            isPrimaryVerified = true
        ),
        OpenSourceModelSpec(
            id = "nvidia-nemotron-mini-4b",
            name = "NVIDIA Nemotron Mini 4B Instruct",
            provider = "NVIDIA Open Model License",
            params = "4B Q4",
            sizeLabel = "2.7 GB Download",
            minRamGb = 4,
            runtimeLabel = "Local Ollama + .task Import",
            hfRepo = "nvidia/Nemotron-Mini-4B-Instruct",
            ollamaTag = "nemotron-mini",
            cloudModelId = "",
            hfInferenceModelId = "nvidia/Nemotron-Mini-4B-Instruct",
            styleProfile = "Sharp, structured, role-accurate instruction following and on-device efficiency.",
            summary = "Experimental — not yet verified on physical hardware. Load via local Ollama `nemotron-mini` or Import .task."
        ),
        OpenSourceModelSpec(
            id = "nvidia-nemotron-nano-8b",
            name = "NVIDIA Nemotron Nano 8B",
            provider = "NVIDIA Open Model License",
            params = "8B Q4",
            sizeLabel = "4.9 GB Download",
            minRamGb = 8,
            runtimeLabel = "Local Ollama + .task Import",
            hfRepo = "nvidia/Llama-3.1-Nemotron-Nano-8B-v1",
            ollamaTag = "nemotron-nano",
            cloudModelId = "",
            hfInferenceModelId = "nvidia/Llama-3.1-Nemotron-Nano-8B-v1",
            styleProfile = "Deep analytical reasoning, step-by-step math, and production-grade software engineering.",
            summary = "Experimental — not yet verified on physical hardware. Load via local Ollama `nemotron-nano` or Import .task."
        ),
        OpenSourceModelSpec(
            id = "gemma-3-free",
            name = "Gemma 3 1B · Open Weights",
            provider = "Google Open Source · LiteRT",
            params = "1B Q4",
            sizeLabel = "0.6 GB Download",
            minRamGb = 2,
            runtimeLabel = "On-Device LiteRT + Ollama",
            hfRepo = "litert-community/Gemma3-1B-IT",
            ollamaTag = "gemma3:1b",
            cloudModelId = "",
            hfInferenceModelId = "google/gemma-3-1b-it",
            styleProfile = "Warm, clear, articulate personal assistant answers.",
            summary = "Experimental — not yet verified on physical hardware. Load via Import .task or local Ollama `gemma3:1b`."
        ),
        OpenSourceModelSpec(
            id = "gemma-4-free",
            name = "Gemma 3 4B · Open Weights",
            provider = "Google Open Source",
            params = "4B Q4",
            sizeLabel = "2.6 GB Download",
            minRamGb = 4,
            runtimeLabel = "Local Ollama + .task Import",
            hfRepo = "google/gemma-3-4b-it",
            ollamaTag = "gemma3:4b",
            cloudModelId = "",
            hfInferenceModelId = "google/gemma-3-4b-it",
            styleProfile = "Constructive, articulate, high-clarity explanations and summaries.",
            summary = "Experimental — not yet verified on physical hardware. Load via local Ollama `gemma3:4b` or Import .task."
        ),
        OpenSourceModelSpec(
            id = "llama-32-free",
            name = "Llama 3.2 1B Instruct",
            provider = "Meta Open Source · LiteRT",
            params = "1.2B Q8",
            sizeLabel = "1.2 GB Download",
            minRamGb = 3,
            runtimeLabel = "On-Device LiteRT + Ollama",
            hfRepo = "litert-community/Llama-3.2-1B-Instruct",
            ollamaTag = "llama3.2:1b",
            cloudModelId = "",
            hfInferenceModelId = "meta-llama/Llama-3.2-1B-Instruct",
            styleProfile = "Natural, friendly, conversational human voice companion style.",
            summary = "Experimental — not yet verified on physical hardware. Load via Import .task or local Ollama `llama3.2:1b`."
        ),
        OpenSourceModelSpec(
            id = "llama-32-3b-free",
            name = "Llama 3.2 3B Instruct",
            provider = "Meta Open Source · LiteRT",
            params = "3.2B Q4",
            sizeLabel = "2.2 GB Download",
            minRamGb = 4,
            runtimeLabel = "On-Device LiteRT + Ollama",
            hfRepo = "litert-community/Llama-3.2-3B-Instruct",
            ollamaTag = "llama3.2:3b",
            cloudModelId = "",
            hfInferenceModelId = "meta-llama/Llama-3.2-3B-Instruct",
            styleProfile = "Thoughtful, empathetic, well-structured human reasoning and writing.",
            summary = "Experimental — not yet verified on physical hardware. Load via Import .task or local Ollama `llama3.2:3b`."
        ),
        OpenSourceModelSpec(
            id = "qwen3-4b-edge",
            name = "Qwen 3 4B (Phone Efficiency King)",
            provider = "Alibaba Apache 2.0",
            params = "4B",
            sizeLabel = "2.5 GB Download",
            minRamGb = 4,
            runtimeLabel = "Local Ollama + .task Import",
            hfRepo = "Qwen/Qwen3-4B",
            ollamaTag = "qwen3:4b",
            cloudModelId = "",
            hfInferenceModelId = "Qwen/Qwen3-4B",
            styleProfile = "Crisp, constructive, practical assistant answers with clear takeaways.",
            summary = "Experimental — not yet verified on physical hardware. Load via local Ollama `qwen3:4b` or Import .task."
        ),
        OpenSourceModelSpec(
            id = "smollm2-1.7b-edge",
            name = "SmolLM2 1.7B Instruct",
            provider = "Hugging Face Apache 2.0",
            params = "1.7B",
            sizeLabel = "1.1 GB Download",
            minRamGb = 3,
            runtimeLabel = "Local Ollama + .task Import",
            hfRepo = "HuggingFaceTB/SmolLM2-1.7B-Instruct",
            ollamaTag = "smollm2:1.7b",
            cloudModelId = "",
            hfInferenceModelId = "HuggingFaceTB/SmolLM2-1.7B-Instruct",
            styleProfile = "Compact, brisk, direct human-toned responses.",
            summary = "Experimental — not yet verified on physical hardware. Load via local Ollama `smollm2:1.7b` or Import .task."
        ),
        OpenSourceModelSpec(
            id = "qwen3-8b-chinese",
            name = "Qwen 3 8B (Open Weight)",
            provider = "Alibaba Apache 2.0",
            params = "8B",
            sizeLabel = "4.8 GB Download",
            minRamGb = 8,
            runtimeLabel = "Local Ollama + .task Import",
            hfRepo = "Qwen/Qwen3-8B",
            ollamaTag = "qwen3:8b",
            cloudModelId = "",
            hfInferenceModelId = "Qwen/Qwen3-8B",
            styleProfile = "Analytical, structured, step-by-step technical and study reasoning.",
            summary = "Experimental — not yet verified on physical hardware. Load via local Ollama `qwen3:8b` or Import .task."
        ),
        OpenSourceModelSpec(
            id = "minicpm-o-26",
            name = "MiniCPM-o 2.6 8B (Voice AI)",
            provider = "OpenBMB",
            params = "8B",
            sizeLabel = "4.9 GB Download",
            minRamGb = 8,
            runtimeLabel = "Local Ollama + .task Import",
            hfRepo = "openbmb/MiniCPM-o-2_6",
            ollamaTag = "minicpm-v:8b",
            cloudModelId = "",
            hfInferenceModelId = "openbmb/MiniCPM-o-2_6",
            styleProfile = "Natural spoken-cadence conversational replies for voice chat.",
            summary = "Experimental — not yet verified on physical hardware. Load via local Ollama `minicpm-v:8b` or Import .task."
        ),
        OpenSourceModelSpec(
            id = "glm-4-9b",
            name = "GLM-4 9B Chat (Open Weight)",
            provider = "Zhipu AI Apache 2.0",
            params = "9B",
            sizeLabel = "5.3 GB Download",
            minRamGb = 8,
            runtimeLabel = "Local Ollama + .task Import",
            hfRepo = "THUDM/glm-4-9b-chat",
            ollamaTag = "glm4:9b",
            cloudModelId = "",
            hfInferenceModelId = "THUDM/glm-4-9b-chat",
            styleProfile = "Precision structured reasoning and university syllabus breakdowns.",
            summary = "Experimental — not yet verified on physical hardware. Load via local Ollama `glm4:9b` or Import .task."
        ),
        OpenSourceModelSpec(
            id = "gpt-oss-20b-free",
            name = "GPT-OSS 20B (Open Weights)",
            provider = "OpenAI Apache 2.0",
            params = "20B MoE",
            sizeLabel = "12.5 GB Download",
            minRamGb = 12,
            runtimeLabel = "Local Ollama + .task Import",
            hfRepo = "openai/gpt-oss-20b",
            ollamaTag = "gpt-oss:20b",
            cloudModelId = "",
            hfInferenceModelId = "openai/gpt-oss-20b",
            styleProfile = "Warm, nuanced, high-depth human reasoning and problem solving.",
            summary = "Experimental — not yet verified on physical hardware. Requires 12GB+ RAM or LAN Ollama `gpt-oss:20b`."
        )
    )

    val VOICE_MODELS: List<OfflineVoiceModelSpec> = listOf(
        OfflineVoiceModelSpec(
            id = "whisper-tiny-en",
            name = "Whisper Tiny.en (Offline Mic)",
            kind = VoiceModelKind.STT,
            provider = "OpenAI MIT · Offline STT",
            sizeLabel = "0.05 GB (45 MB) Download",
            minRamGb = 1,
            hfRepo = "onnx-community/whisper-tiny.en",
            summary = "Fast offline English voice transcription."
        ),
        OfflineVoiceModelSpec(
            id = "whisper-base-en",
            name = "Whisper Base.en (HD Mic)",
            kind = VoiceModelKind.STT,
            provider = "OpenAI MIT · Offline STT",
            sizeLabel = "0.09 GB (85 MB) Download",
            minRamGb = 2,
            hfRepo = "onnx-community/whisper-base.en",
            summary = "Clear offline voice transcription for diverse accents."
        ),
        OfflineVoiceModelSpec(
            id = "whisper-small-en",
            name = "Whisper Small.en (Pro Accuracy)",
            kind = VoiceModelKind.STT,
            provider = "OpenAI MIT · Offline STT",
            sizeLabel = "0.24 GB (240 MB) Download",
            minRamGb = 4,
            hfRepo = "onnx-community/whisper-small.en",
            summary = "High-accuracy offline voice recognition."
        ),
        OfflineVoiceModelSpec(
            id = "kokoro-82m-tts",
            name = "Kokoro 82M (Offline Voice)",
            kind = VoiceModelKind.TTS,
            provider = "Apache 2.0 · Offline TTS",
            sizeLabel = "0.09 GB (85 MB) Download",
            minRamGb = 2,
            hfRepo = "onnx-community/Kokoro-82M-v1.0-ONNX",
            summary = "Natural clear neural voice output (Female & Male)."
        )
    )

    val AMBIENT_TRACKS: List<AmbientTrack> = listOf(
        AmbientTrack(
            id = "track-obsidian-focus",
            title = "Obsidian Atelier Resonance",
            artist = "Local Synth",
            mood = "Focus",
            bpm = 64,
            baseFreqHz = 146.83,
            chordFreqs = listOf(146.83, 220.0, 261.63, 329.63)
        ),
        AmbientTrack(
            id = "track-midnight-drive",
            title = "Midnight Telemetry Pulse",
            artist = "Local Synth",
            mood = "Energize",
            bpm = 78,
            baseFreqHz = 130.81,
            chordFreqs = listOf(130.81, 196.0, 246.94, 293.66)
        ),
        AmbientTrack(
            id = "track-calm-horizon",
            title = "Calm Horizon Breathing",
            artist = "Local Synth",
            mood = "Calm",
            bpm = 52,
            baseFreqHz = 110.0,
            chordFreqs = listOf(110.0, 164.81, 220.0, 246.94)
        )
    )
}
