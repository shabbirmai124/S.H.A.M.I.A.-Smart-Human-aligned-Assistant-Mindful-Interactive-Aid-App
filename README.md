# S.H.A.M.I.A.

Runs open-weight language models entirely on-device on Android (MediaPipe GenAI / LiteRT). Network access is **off by default** and only used when you explicitly download a model, toggle Web Search, or configure a local Ollama server.

- **Platform**: Android (`minSdk 26`, `targetSdk 36`, `compileSdk 36`)
- **UI**: Jetpack Compose + Material 3 (dark-only in v1 for verified WCAG AA contrast)
- **Storage**: On-device only (`android:allowBackup="false"`). No analytics SDKs, no ad SDKs.
- **Built-in Fallback Notice**: `S.H.A.M.I.A. Offline Core` is a deterministic rules engine (math, notes, device intents, study plans) — **not a language model**. Download one of the primary LiteRT models for conversational AI.

---

## Interface & Architecture Gallery (12 Detailed Diagrams)

### 1. Main HUD Instrument Panel (Dark-Only v1)
Shows the status dial, active model selector, live RAM/size/battery/network telemetry strip, quick actions, streaming message bubble with `tok/s` + latency + battery chip, collapsed `"Show plan"` toggle, process-death-safe draft composer, and red Stop button.

![Main HUD Instrument Panel](docs/images/01_hud_main.svg)

### 2. Agent Loop — Expanded "Show plan" Trace
Explicit `PLAN -> ACT -> OBSERVE -> REFLECT` trace panel capped at **5 tool calls per turn** with a **single structured retry** on recoverable failures.

![Agent Loop Expanded Trace](docs/images/02_agent_plan_trace.svg)

### 3. Models Hub — 5 Primary LiteRT Targets & Experimental Tier
Distinguishes the 5 primary ungated LiteRT targets from experimental models not yet verified on physical hardware, with `Battery: Small / Medium / Large` chips, resumable chunked download progress, Pause/Reset controls, and local `.task` import.

![Models Hub](docs/images/03_models_hub.svg)

### 4. Vault → Memory Tab (SQLite Tier-2 Persistence)
Local SQLite (`databases/shamia_memory.db`) persistent memory with category tags, parameterized keyword search, inline add/edit/delete dialogs, and empty states.

![Memory Tab](docs/images/04_memory_tab.svg)

### 5. Vault → Executor-Layer Permission Vault
`ASK` / `ALLOW` / `DENY` per capability enforced directly inside `DeviceExecutor.execute()`. Direct callers cannot bypass `DENY` or unconfirmed `ASK`.

![Permission Vault](docs/images/05_permission_vault.svg)

### 6. Vault → Data Controls (ZIP Export & Wipe All Data)
Local storage summary, SAF ZIP backup export (`memories.json` + `vault_data.json`), and confirmation-gated full local wipe.

![Data Controls](docs/images/06_data_backup_wipe.svg)

### 7. Optional Web Search — Citations & Sanitization Pipeline
Disabled by default. Uses `HtmlCompat.fromHtml(..., FROM_HTML_MODE_LEGACY)`, strips `<script>`/`<style>`, enforces 8s per-source / 15s total timeouts (keeping partial results), filters bodies `< 40` chars, deduplicates normalized titles, ranks `Wikipedia > DuckDuckGo > News`, and renders `[1]`/`[2]` citation chips.

![Web Search Citations](docs/images/07_web_citations.svg)

### 8. Phone Controls & AudioFocus Behavior
Hardware toggles (Camera2 LED torch with pure-white screen-torch fallback, real OS DND readback, Wi-Fi/Bluetooth system panel intents, window brightness, countdown alarm) plus transient AudioFocus management during TTS playback.

![Phone Controls](docs/images/08_phone_controls.svg)

### 9. Tasks, Notes, Daily Routine & Syllabus Planner
Tracks pending/completed tasks, quick notes, routine blocks, and university syllabus entries persisted locally in `shared_prefs/shamia_private_vault_v1.xml`.

![Tasks and Planner](docs/images/09_tasks_planner.svg)

### 10. System Architecture (MVVM + Agent Loop + On-Device LLM)
Layered architecture showing UI → `ShamiaViewModel` (`SavedStateHandle`, 16ms `CONFLATED` `Channel` streaming token batching, `fallbackEvents`) → `AgentLoop` / `AgentToolRegistry` / `OnDeviceLlmEngine` / `MemoryStore` / `DeviceExecutor`.

![System Architecture](docs/images/10_system_architecture.svg)

### 11. Security & Trust Boundary Map
Exact manifest permissions, `modelId` allowlist regex (`^[a-z0-9._-]+$`), canonicalized `filesDir/models/<id>/` containment, `StatFs` 500 MB precheck, PK/TFL3 magic-byte & SHA-256 verification, and executor-layer Vault gate.

![Security Trust Boundary](docs/images/11_security_trust_boundary.svg)

### 12. Design System Tokens & WCAG AA Contrast
Centralized `Theme.kt` elevation hierarchy (`#06090F` -> `#0E1520` -> `#162030` -> `#1F2C40`), semantic accent discipline (violet strictly for `THINKING`, red strictly for errors/Stop), 2-family typography scale (`SansSerif` 16/24sp body, `Monospace` 11–13sp telemetry), 4/8dp grid, and `>= 48dp` touch targets.

![Design System Tokens](docs/images/12_design_system_tokens.svg)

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
