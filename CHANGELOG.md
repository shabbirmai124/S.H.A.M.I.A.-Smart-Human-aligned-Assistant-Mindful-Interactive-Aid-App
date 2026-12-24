# Changelog

All notable changes to S.H.A.M.I.A. are documented in this file.

## v1.0.0 — Production Hardening Release

### Security & Trust Boundary
- Enforced executor-layer Permission Vault gate (`DeviceExecutor.checkPermissionVault`) inside `DeviceExecutor.execute()`. Blocks `DENY` always and `ASK` whenever `userConfirmed == false`, regardless of caller.
- Added `modelId` allowlist regex (`^[a-z0-9._-]+$`) and canonical path containment under `filesDir/models/<id>/` in `OnDeviceLlmEngine`.
- Added `StatFs` 500 MB safety margin precheck, `PK`/`TFL3` magic-byte header validation for downloads/SAF imports, and SHA-256 + byte-size integrity verification in `ModelDownloadManager`.
- Added `StrictMode` thread and VM policies (disk/network on main thread, leaked closables, activity leaks) in `BuildConfig.DEBUG` builds.
- Added parameterized SQLite queries in `MemoryStore` to prevent SQL injection.
- Replaced ad-hoc HTML entity stripping in `WebSearchClient` with `HtmlCompat.fromHtml(..., FROM_HTML_MODE_LEGACY)` plus `<script>`/`<style>` removal and `http`/`https` URL allowlisting.

### Inference, Reliability & Process-Death Recovery
- Added OOM guard (`availRAM >= modelSize * 1.3`) and surfaced GPU-to-CPU fallback / OOM notices via `OnDeviceLlmEngine.fallbackEvents` snackbar.
- Added 60-second inference timeout with explicit Retry affordance on timed-out messages.
- Added `SavedStateHandle` persistence for `selected_model_id`, `chat_session_id`, and `draft_input`.
- Added 16ms frame-paced `Channel.CONFLATED` streaming token batching in `ShamiaViewModel`.
- Added transient `AudioFocusRequest` (`AUDIOFOCUS_GAIN_TRANSIENT`), ambient track pause/resume during TTS, TTS init failure banner, and `RECORD_AUDIO` denial fallback banner.
- Added safe model deletion (`deleteModelSafely`) that cancels generation and closes engine before removing files.

### Agent Loop & Persistent Memory
- Added typed JSON-schema-validated `AgentToolRegistry` (`open_dialer`, `toggle_flashlight`, `set_alarm`, `create_note`, `read_notes`, `web_search`, safe recursive-descent `calculate`, allowlisted `open_app`).
- Added `AgentLoop` (Plan → Act → Observe → Reflect) capped at 5 tool calls per turn with single-retry reflection and collapsed `"Show plan"` UI toggle.
- Added Tier-2 SQLite `MemoryStore` with Vault → Memory CRUD/search UI, ZIP backup export (`memories.json` + `vault_data.json`), and confirmation-gated Wipe All Local Data.

### Design System (Dark-Only v1)
- Centralized all colors in `Theme.kt` (zero raw `Color(0x...)` outside `Theme.kt`), added 3 distinct dark elevation tiers with 1dp outlines, verified WCAG AA contrast (`ThemeContrastTest`).
- Standardized 2-family typography (`SansSerif` prose >= 16sp, `Monospace` telemetry >= 11sp), 4/8dp spacing grid, 8/12/16dp corners, >= 48dp touch targets, haptics + red-flash pressed Stop button, lifecycle/animator-scale-aware dial animation, and TalkBack live-region announcements.
- Clearly separated the 5 primary LiteRT targets from experimental entries and labeled `offline-core` honestly as a deterministic rules engine (not a language model).

### Verification
- Added 8 Robolectric/JVM test suites under `app/src/test/java/com/shamia/assistant/`.
- Embedded 12 architecture, security, design-token, and UI diagrams in `docs/images/` and `README.md`.
- Documented explicit note that physical-device benchmarks, `.hprof` dumps, and airplane-mode hardware runs require real ARM64 hardware.
