# S.H.A.M.I.A.

Runs open-weight language models entirely on-device on Android (MediaPipe GenAI / LiteRT). Network access is **off by default** and only used when you explicitly download a model, toggle Web Search, or configure a local Ollama server.

- **Platform**: Android (`minSdk 26`, `targetSdk 36`, `compileSdk 36`)
- **UI**: Jetpack Compose + Material 3 (dark-only in v1 for verified WCAG AA contrast)
- **Storage**: On-device only (`android:allowBackup="false"`). No analytics SDKs, no ad SDKs.
- **Built-in Fallback Notice**: `S.H.A.M.I.A. Offline Core` is a deterministic rules engine (math, notes, device intents, study plans) — **not a language model**. Download one of the primary LiteRT models for conversational AI.

---

## Captured App Screenshots (Included in Repository)

> **Note:** This headless cloud build environment has no Android emulator or ADB access, so no new live screenshots were captured here. The 3 images below are the real screenshots included in `public/assets/aistudio/` from earlier builds of S.H.A.M.I.A., documented honestly alongside the current architecture.

### A. Models Hub — Primary LiteRT Targets & Integrity Check Handling
![Models Hub screenshot showing Offline Core, SmolLM 135M, and Qwen 2.5 0.5B](public/assets/aistudio/image_d886af3d.png)

- **What is shown:** The dark-only **Models** tab on a compact phone viewport with the **S.H.A.M.I.A.** top bar (speaker TTS toggle and overflow menu), bottom navigation (`HUD`, `Tasks` with pending count badge `2`, `Phone`, `Models`, `Vault`), and model cards for **Offline Core**, **SmolLM 135M**, and **Qwen 2.5 0.5B**.
- **Visible features:** Each card displays its tier badge (`Rules Engine` vs. `Verified Target`), `Battery: Small` estimate, parameter/RAM requirements, **Use / Active** selector, **Download** trigger, and **Import .task** SAF file picker.
- **Bug context & current fix:** The amber warning visible in this earlier screenshot (`Downloaded bundle failed integrity check (corrupted header)`) motivated updates in `ModelDownloadManager.kt`: single-pass SHA-256 verification (instead of hashing multi-GB files repeatedly), header hex diagnostics, rejecting true HTML/JSON error pages without false-positiving on binary headers containing `0x7B`/`0x5B`, accurate truncation byte reporting, and canonicalized path-traversal checks.

### B. Earlier Models Catalog — Multi-Family Open-Weight Targets
![Earlier Models catalog screenshot listing Qwen 3, MiniCPM-o, GLM-4, GPT-OSS, and Gemma 3](public/assets/aistudio/image_eb479e24.png)

- **What is shown:** An earlier **Workspace & Controls → Models** drawer layout listing open-weight model entries (**Qwen 3 8B**, **Qwen 3 4B**, **MiniCPM-o 2.6 8B**, **GLM-4 9B**, **GPT-OSS 20B**, and **Gemma 3**) with `Use` / `Active` buttons and `Install Offline` triggers.
- **Current mapping:** In the latest codebase, these larger models are preserved in `ModelCatalog.kt` under an honest **Experimental** tier (`not yet verified on physical hardware`) separated from the 5 primary ungated LiteRT targets, and are intended to run via local Ollama or SAF `.task` import rather than misleadingly claiming verified phone support.

### C. Earlier Workspace & Controls — Hardware, Voice, Web Search & Ensemble
![Earlier Workspace and Controls screenshot showing hardware summary, voice selector, web search, and ensemble toggles](public/assets/aistudio/image_f7f98c08.png)

- **What is shown:** An earlier **Models** panel displaying **Device Safety & Hardware** (`RAM`, `Cores`, `OOM Protected`), **Clear Natural Voice** (`Female` / `Male` selector), **Real-Time Google Search**, **Multi-Model Ensemble (3)**, and the **Compatible Models** filter (`Show All`).
- **Current mapping:** All of these controls now live in `ModelsHubTab.kt` with cleaner Material 3 hierarchy: collapsible key-value hardware details (`Memory`, `Profile`, `Device`, `CPU`, `In RAM`), a single-line `Female` / `Male` segmented voice selector, switches for **Interaction Sound Effects**, **Web Search Grounding** (OFF by default; deduplicated to a single request per turn in `ShamiaViewModel.kt`), and **Multi-Model Ensemble**.

---

## Interface & Architecture Gallery (12 Detailed Diagrams)

### 1. Main HUD Instrument Panel (Dark-Only v1)
![Main HUD Instrument Panel](docs/images/01_hud_main.svg)

- **What it shows:** The primary chat workspace (`ShamiaHudScreen.kt` + `HudConversationPane.kt`) featuring the status dial (`Tap to speak`), active model selector pill with short name and size badge, live RAM/network/status indicator, quick suggestion cards on empty state, streaming response cards, process-death-safe draft composer (`SavedStateHandle`), mic button, tonal Web Search toggle, and red Stop button.
- **Key features:** 16ms frame-paced streaming via a `CONFLATED` `Channel`, honest labeling when `Offline Core` responds, single-row top bar with TTS mute/unmute and overflow menu (`New Chat`, `Hands-Free Voice Mode`, `Profile & Name`).

### 2. Agent Loop — Expanded "Show plan" Trace
![Agent Loop Expanded Trace](docs/images/02_agent_plan_trace.svg)

- **What it shows:** The collapsible `PLAN -> ACT -> OBSERVE -> REFLECT` execution trace emitted by `AgentLoop.kt` and `AgentToolRegistry.kt`.
- **Key features:** Caps execution at **5 tool calls per turn**, supports **1 structured retry** on recoverable failures, routes math/notes/web lookups cleanly, respects `PermissionCapability.MANAGE_MEMORY` before saving agent notes, and reuses a single cached web search result per turn instead of duplicating requests.

### 3. Models Hub — 5 Primary LiteRT Targets & Experimental Tier
![Models Hub](docs/images/03_models_hub.svg)

- **What it shows:** The structured catalog screen (`ModelsHubTab.kt` + `ModelsHubExtras.kt`) separating the **5 primary ungated LiteRT targets** from experimental models and built-in `Offline Core`.
- **Key features:** Shows `Battery: Small / Medium / Large` chips, OOM-protected compatibility filtering, `Show All` toggle, 3-stream resumable chunked downloads with Pause/Resume/Reset (`ModelDownloadManager.kt` + `ModelBackgroundService.kt`), foreground service + wake lock continuity, automatic post-download RAM preloading, local `.task`/`.bin` SAF import, offline STT/TTS voice manifest downloads, custom HF repo entry, and local Ollama endpoint testing.

### 4. Vault → Memory Tab (SQLite Tier-2 Persistence)
![Memory Tab](docs/images/04_memory_tab.svg)

- **What it shows:** The persistent local memory manager (`MemoryStore.kt` + `MemoryTab.kt`) inside the **Vault** tab.
- **Key features:** Stores records strictly on-device in SQLite (`databases/shamia_memory.db`) with category tags, parameterized `LIKE` keyword search (SQL-injection safe), add/edit/delete dialogs, empty states, and JSON export support.

### 5. Vault → Executor-Layer Permission Vault
![Permission Vault](docs/images/05_permission_vault.svg)

- **What it shows:** The per-capability policy control panel (`VaultTab.kt`) governing Phone Dialer, App Launcher, Phone Hardware Controls, Music & Media, Alarms & Timers, Tasks & Notes Memory, and Voice Microphone.
- **Key features:** Enforces `Ask` / `Allow` / `Deny` directly inside `DeviceExecutor.execute()`. Direct callers cannot bypass `DENY` or unconfirmed `ASK`, and agent-triggered note creation checks `MANAGE_MEMORY` before mutating local notes or SQLite memory.

### 6. Vault → Data Controls (ZIP Export & Wipe All Data)
![Data Controls](docs/images/06_data_backup_wipe.svg)

- **What it shows:** Local backup and reset controls inside the **Vault → Data** sub-tab.
- **Key features:** Summarizes local counts (memories, tasks, notes), exports a SAF ZIP archive containing `memories.json` + `vault_data.json`, and provides a confirmation-gated **Wipe All Data** action that cancels generation, pauses active downloads so background jobs cannot write back preferences, clears SQLite + `SharedPreferences`, and resets the session cleanly.

### 7. Optional Web Search — Citations & Sanitization Pipeline
![Web Search Citations](docs/images/07_web_citations.svg)

- **What it shows:** The opt-in web grounding pipeline (`WebSearchClient.kt`), **disabled by default**.
- **Key features:** Strips `<script>`/`<style>`, decodes entities with `HtmlCompat.fromHtml(..., FROM_HTML_MODE_LEGACY)`, enforces 8s per-source / 15s total timeouts (retaining partial results), drops snippets under 40 chars or unsafe URL schemes, deduplicates normalized titles/URLs, ranks `Wikipedia > DuckDuckGo > News`, renders clickable `[1]`/`[2]` citation chips, and executes at most once per turn.

### 8. Phone Controls & AudioFocus Behavior
![Phone Controls](docs/images/08_phone_controls.svg)

- **What it shows:** Hardware control tiles and audio focus management (`PhoneAndVaultTab.kt`, `DeviceExecutor.kt`, `VoiceAssistantEngine.kt`).
- **Key features:** Camera2 rear LED torch with full-brightness white screen-torch fallback (with navigation-bar-safe **Turn Off Torch** button), real Android DND status readback, Wi-Fi/Bluetooth system panel intents, window brightness control, countdown timers/alarms (with clean punctuation when no user nickname is set), ambient synth playback, and transient AudioFocus management during TTS playback.

### 9. Tasks, Notes, Daily Routine & Syllabus Planner
![Tasks and Planner](docs/images/09_tasks_planner.svg)

- **What it shows:** The productivity planner (`PlannerTab.kt` + `RoutineSyllabusStore.kt`).
- **Key features:** Manages pending/completed tasks (with high-priority flags and bottom-bar badge count), quick notes, daily routine blocks (`Routine`, `Class`, `Study`), and university syllabus entries persisted locally in `shared_prefs/shamia_private_vault_v1.xml`, plus one-tap study-plan generation sent to the HUD.

### 10. System Architecture (MVVM + Agent Loop + On-Device LLM)
![System Architecture](docs/images/10_system_architecture.svg)

- **What it shows:** End-to-end layered architecture connecting Jetpack Compose UI → `ShamiaViewModel` (`SavedStateHandle`, `StateFlow`, 16ms streaming channel) → `ModelBackgroundHub`/`ModelBackgroundService`, `AgentLoop`/`AgentToolRegistry`, `OnDeviceLlmEngine`, `MemoryStore`, `RoutineSyllabusStore`, `WebSearchClient`, and `DeviceExecutor`.
- **Key features:** Keeps long-running downloads and RAM preloading scoped to the foreground service lifecycle with seamless state transitions into `activePreloadJob` tracking.

### 11. Security & Trust Boundary Map
![Security Trust Boundary](docs/images/11_security_trust_boundary.svg)

- **What it shows:** Trust boundaries across manifest permissions, network opt-in, local storage, and native model loading.
- **Key features:** Enforces `modelId` and `voiceId` allowlist regex (`^[a-z0-9._-]+$`), canonicalized containment under `filesDir/models/<id>/` and `filesDir/voices/<id>/` (including cache deletion), `StatFs` 500 MB storage safety margin, single-pass SHA-256 verification, text-vs-binary header checks, OOM guard (`availRAM >= model × 1.3`), and executor-layer Vault policy enforcement.

### 12. Design System Tokens & WCAG AA Contrast
![Design System Tokens](docs/images/12_design_system_tokens.svg)

- **What it shows:** The centralized token system in `ui/theme/Theme.kt` verified by `ThemeContrastTest`.
- **Key features:** Dark-only v1 surface elevation (`#06090F` -> `#0E1520` -> `#162030` -> `#1F2C40`), strict semantic accents (violet for `THINKING`, red for errors/Stop), 2-family typography scale (`SansSerif` body + `Monospace` telemetry), 4/8dp spacing grid, `>= 48dp` interactive touch targets, and zero hardcoded `Color(0x...)` literals outside `Theme.kt`.

---

## Security Model & Exact Manifest Permissions

The following permissions are declared in `app/src/main/AndroidManifest.xml`:

| Permission | Reason Used |
| --- | --- |
| `INTERNET` | Optional user-triggered model downloads, optional Web Search (OFF by default), or optional user-configured local Ollama endpoint |
| `ACCESS_NETWORK_STATE` | Displays online/offline telemetry status |
| `RECORD_AUDIO` | Requested only when you tap Mic or Hands-Free Voice; denial falls back to Android system voice intent |
| `CAMERA` | Optional Camera2 LED flashlight toggle (falls back to pure-white screen torch) |
| `POST_NOTIFICATIONS` | Foreground download progress notification on Android 13+ |
| `ACCESS_NOTIFICATION_POLICY` | Reads/toggles Do Not Disturb state when permitted by user |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` | Keeps user-initiated model downloads alive when backgrounded |
| `WAKE_LOCK` | Prevents CPU sleep mid-download |

### On-Device Storage Paths
- **Model weights**: `filesDir/models/<modelId>/` (canonicalized, allowlist-validated `^[a-z0-9._-]+$`)
- **Persistent memory**: `databases/shamia_memory.db` (SQLite)
- **Preferences, tasks, notes, routine, syllabus, vault policies**: `shared_prefs/shamia_private_vault_v1.xml`
- **Cloud backups**: Disabled (`android:allowBackup="false"`)

### Exact Network Behavior
When Web Search is OFF (default) and no model download or Ollama URL is invoked, the app makes **zero** outbound network requests.

---

## Model Catalog

### 5 Primary LiteRT Targets

| ID | Model | Approx. Size | Min RAM | Battery Tier | Source Repo |
| --- | --- | --- | --- | --- | --- |
| `smollm2-360m-webgpu` | SmolLM 135M (LiteRT) | 0.17 GB | 2 GB | Small | `litert-community/SmolLM-135M-Instruct` |
| `qwen25-0.5b-webgpu` | Qwen 2.5 0.5B Instruct | 0.5 GB | 2 GB | Small | `litert-community/Qwen2.5-0.5B-Instruct` |
| `qwen25-1.5b-edge` | Qwen 2.5 1.5B Instruct | 1.5 GB | 3 GB | Medium | `litert-community/Qwen2.5-1.5B-Instruct` |
| `deepseek-r1-1.5b` | DeepSeek-R1 Distill 1.5B | 1.6 GB | 4 GB | Medium | `litert-community/DeepSeek-R1-Distill-Qwen-1.5B` |
| `phi35-mini-free` | Phi-4 Mini Instruct | 2.4 GB | 6 GB | Large | `litert-community/Phi-4-mini-instruct` |

### Built-In Deterministic Rules Engine
- `offline-core` — 0 MB rules engine for math, notes, timers, study planning, and device intents. Clearly labeled in the UI as **not a language model**.

### Experimental Models (Not Yet Verified on Physical Hardware)
All other catalog entries (`qwen25-3b-edge`, `nvidia-nemotron-mini-4b`, `nvidia-nemotron-nano-8b`, `gemma-3-free`, `gemma-4-free`, `llama-32-free`, `llama-32-3b-free`, `qwen3-4b-edge`, `smollm2-1.7b-edge`, `qwen3-8b-chinese`, `minicpm-o-26`, `glm-4-9b`, `gpt-oss-20b-free`) are explicitly flagged as **Experimental — not yet verified on physical hardware**. Load via local Ollama or SAF `.task` import.

---

## Optional: Running Local Models via Termux + Ollama

1. Install **Termux** from F-Droid.
2. Run inside Termux:
   ```bash
   pkg update && pkg upgrade -y
   pkg install ollama -y
   ollama serve &
   ollama pull qwen2.5:1.5b
   ```
3. In S.H.A.M.I.A. → **Models** → **Local Ollama Endpoint**, keep `http://127.0.0.1:11434` and tap **Test & Save**.

---

## Engineering Verification Matrix

| Claim | Enforcement / Code Path | Automated Test |
| --- | --- | --- |
| Dark palette meets WCAG AA (`>= 4.5:1` body, `>= 3.0:1` accents) | `ui/theme/Theme.kt` | `ThemeContrastTest` |
| Executor-layer Permission Vault blocks `DENY` & unconfirmed `ASK` | `engine/DeviceExecutor.kt` | `DeviceExecutorVaultTest` |
| Path traversal rejected, OOM guard (`availRAM >= model × 1.3`), zero idle sessions | `engine/OnDeviceLlmEngine.kt` | `OnDeviceLlmEngineSecurityTest` |
| `StatFs` 500 MB safety margin, PK/TFL3 header & SHA-256 verification | `engine/ModelDownloadManager.kt` | `ModelDownloadIntegrityTest` |
| `HtmlCompat` decoding, `<script>` stripping, dedupe, ranking & `[1]`/`[2]` citations | `engine/WebSearchClient.kt` | `WebSearchClientTest` |
| Typed JSON tool schemas, safe math parser, 5-call cap, 1-retry reflection | `engine/AgentLoop.kt`, `engine/AgentToolRegistry.kt` | `AgentLoopAndRegistryTest` |
| SQLite CRUD, parameterized search (injection-safe), JSON export, full wipe | `engine/MemoryStore.kt` | `MemoryStoreTest` |
| `SavedStateHandle` keys & honest catalog tiering (5 primary + experimental) | `ui/ShamiaViewModel.kt`, `engine/ModelCatalog.kt` | `SavedStateAndOfflineTest` |
| Zero raw `Color(0x...)` outside `Theme.kt` & zero `GlobalScope` | Codebase-wide | `grep` check |

### Run Local Unit & Robolectric Tests
```bash
./gradlew :app:testDebugUnitTest
```

### Physical-Device Verification Status
This build environment is a headless cloud container without an Android emulator, ADB, or physical ARM64 phone. Consequently, the following checks **cannot** be run here and must be executed on real hardware before claiming benchmark numbers:
- Physical-device `tok/s` and thermal/battery measurements across 4 GB / 6 GB / 8 GB devices
- Live `.hprof` heap dumps during model switching and generation cancellation
- Real airplane-mode model download/resume and cold-start inference runs
