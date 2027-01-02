# Hindsight Memory Provider (v0.0.9 — Phase 1 & Phase 2 Implemented)

> **Status:** **Phase 1 implemented** (**PR #126**, `Refs #119`). **Phase 2 (canonical audio metadata mapping, Recall / Reflect search, and Original Audio resolution)** implemented on `feat/hindsight-audio-metadata-search`.

## Goal
Use a **self-hosted Hindsight** instance as the primary long-term memory provider (`retain`, `recall`, `reflect`) with full audio metadata mapping so users can search across uploaded & processed recordings and jump directly back to the exact original audio file and timestamp offset.

## Privacy & Transport Constraints (Implemented)
- Aligns with [INTENT.md](INTENT.md) and [CODE_STANDARDS.md](../standards/CODE_STANDARDS.md):
  - Default endpoint: local/self-hosted (`http://127.0.0.1:8888`).
  - Shared `http_policy.rs` enforces that `http://` is permitted **only** on loopback, RFC1918 LAN, Tailscale (`100.64.0.0/10`, `*.ts.net`), or `*.local`; public cleartext `http://` fails closed.
  - `https://` required for public hosts.
  - Optional bearer token stored in app-private `hindsight_config.json` (`0o600`), scoped to origin, never returned raw over IPC (`has_api_key: bool` only), and never committed.
  - Redirects disabled (`Policy::none()`), error bodies redacted (`[REDACTED]`), and streaming body reads propagate chunk errors with size caps (8 KiB error / 256 KiB 2xx).
  - External PostgreSQL/pgvector Hindsight server remains outside the Tauri installer (zero new crates or bundled runtimes).

## Architecture & Seams (Delivered in Phase 1)
1. **Config & validation (`HindsightConfig` in `hindsight.rs`):** `enabled: false`, `base_url`, `bank_id` (validated strictly), optional `api_key`, `auto_retain: false`, `include_transcript: true`, `include_summary: true`, `timeout_secs: 30`; atomic `0o600` load/save; fail-loud refusal to overwrite or discard secrets when existing config is corrupt (`save_hindsight_config_in_dir`, `build_hindsight_probe_config`).
2. **Memory extraction (`extract_session_memory`):** validates `session_id` with `storage::is_safe_segment`, builds deterministic payload from `Archive/<session_id>/summary.txt` and/or `transcript.json`, and computes `payload_sha256`.
3. **HTTP client (`HindsightClient` implementing `MemoryProvider`):** `GET /health` probe and `POST /v1/default/banks/{bank_id}/memories` retain with error-body secret redaction and strict chunk-stream error propagation.
4. **Pipeline & retry state (`hindsight_status.json`):** idempotent skip on matching `(payload_sha256, bank_id, base_url_origin)`, atomic writes on success/failure leaving `Archive/` untouched, and shared `ActiveJobGuard` on `memory:{session_id}` between `maybe_auto_retain` and manual retain.
5. **Desktop UI (Quiet Instrument):** 5th **Memory** Settings tab (`enabled`, `base_url`, `bank_id`, collapsible `Advanced (API key)` + `Clear Key` expanded when saved, content toggles, `auto_retain`, `Test Connection`, `Save`), zero clutter when disabled, Inspector status pill (`Indexed` / `Pending` / `Sync failed`), `Save to Memory` / `Retry Sync` / `Re-index` action with `Indexing…` duplicate-click guard, `Needs Retry` integration, and `role="alert"` error recovery.

## Verification Status — Phase 2 (2027-01-02)
- `cargo clippy --manifest-path desktop/Cargo.toml --all-targets -- -D warnings` → **PASS (0 warnings, 7.81s)**
- `cargo test --manifest-path desktop/Cargo.toml -p workstation-core` → **PASS (88/88 in 0.79s, 0 doc-tests)**
- `cargo test --manifest-path desktop/Cargo.toml --lib` → **PASS (3/3 `hindsight_command_tests` in 0.07s + 88/88 `workstation-core` in 0.79s)**
- `cd desktop && npm run build && node --test tests/*.test.mjs` → **PASS (`vite build` 1.75s, `dist/index.html 0.99 kB`, `dist/assets/index-D7gHvVot.css 22.74 kB`, `dist/assets/index-CfP5PqZM.js 137.57 kB`; 66/66 JS tests in 14 suites)**
- `ruff check backend release tests && python3 -m unittest discover -s tests -v` → **PASS (ruff exit 0; 116/116 Python tests in 26.728s, including `UiQaGateTest`)**
- Android Gradle (`android/` untouched) → **NOT EXECUTED (unchanged module)**
- Native macOS `.dmg` / Windows `.exe` WebView & live self-hosted Hindsight server → **NOT EXECUTED (OS/hardware gap)**
- QA scorecard rows: `UX-MEM-01`..`UX-MEM-06` in [UI_QA_CHECKLIST.md](../standards/UI_QA_CHECKLIST.md)
- QA log: `.agents/qa_logs/hindsight_audio_metadata_qa_20270102.md`

### Phase 1 Historical Verification (2027-01-01, PR #126)
- `workstation-core` `37/37`, `hindsight_command_tests` `2/2`, `clippy` 0 warnings, JS `36/36`, `test_ui_qa_gate.py` `8/8` (QA log: `.agents/qa_logs/v0.0.9_hindsight_qa_20261231.md`).

## Phase 2 Architecture & Seams (Audio Metadata Mapping + Recall / Reflect)
1. **Canonical audio metadata (`metadata.rs` / `audio_metadata.json`):** atomically written on phone upload (`receiver.rs`), manual Desktop import (`import_audio_file`), and transcription completion (`processor.rs`), merging Android companion JSON (`start`, `end`, `duration`, `pauseCount`, `codec`, `container`, `audioSource`, `sampleRateHz`, `channels`, `bitrateBps`, `networkName`, `orientationMode`, `batteryImpact`), streaming SHA-256 digests, cumulative multi-part offsets, `transcript.json` metadata (`language`, `audio_duration_s`, `part_offsets`), optional `phone_manifest.json` hints, normalized tags, and deterministic `hindsight_document_id` (`audio-lifelog:<session_id>`). Never overwrites existing capture provenance during reprocessing; fails loud on corrupt JSON.
2. **Fast non-hashing listing & local metadata search (`storage.rs`, `store.js`):** `list_sessions` attaches `AudioMetadataSummary` without hashing audio bytes; local search matches uploaded & processed sessions by `network_name`, `orientation_mode`, `codec`, `language`, `recorded_at`, `audio_filenames`, `primary_audio_sha256`, `hindsight_document_id`, and `tags`.
3. **Compliant Hindsight `retain`, `recall`, and `reflect` (`hindsight.rs`):** `retain` sends deterministic `document_id`, ISO-8601 `timestamp` (omitted if unknown), `tags`, and string-only `metadata` (`BTreeMap<String, String>`), plus `## Recording Metadata` and timestamped/part-tagged transcript lines. `recall` calls `POST /v1/default/banks/{bank_id}/memories/recall` (with `include.chunks`) and `reflect` calls `POST /v1/default/banks/{bank_id}/reflect` (with `include.facts`), both reusing capped streaming reads (boolean truncation flag), redirect refusal, and secret redaction.
4. **Original Audio Resolver (`hindsight_search.rs`):** maps hits and `reflect` `based_on` citations back to local `Archive`/`Processing`/`Incoming` sessions using strict priority (`session_id` → `document_id` → `context` → `tag` → `remote_id` → `audio_sha256`), validates all names with `is_safe_segment`, parses `[MM:SS]`/`[HH:MM:SS]` and `[part_xxx.opus]` hints into `(filename, part_offset_s)`, verifies on-disk SHA-256 lazily with per-query caching (`verified` / `mismatch` / `unverified` / `missing`), and never fabricates missing local audio.
5. **Desktop UI (`memory_search.js`, `components/memory_hit.js`, `inspector.js`):** 4th sidebar view **Ask Memory** with Recall/Reflect toggle, collapsible `Filters` (`Location / Wi-Fi`, `Tag`, `Search depth`), duplicate-submit guard, integrity badges (icon dot + text), Reflect synthesized answer, and `Play at M:SS` / `Open Original Audio` jumps that switch multi-part audio selection and seek the waveform player directly to the offset.

## Remaining Work / Follow-Up
- **Live server validation:** Verify retain, recall, and reflect against a running self-hosted Hindsight instance (confirming `id`/`operation_id` receipt field, `chunks` map, and `based_on` shape).
- **Non-blocking hardening follow-ups:** Cross-process claim file for concurrent retains, extracting `renderMemoryTab` out of `settings_modal.js` (sharing Clear-Key logic with AI tab), and surfacing `attempt_count` + unknown states in `storage.rs`.

## Issue #135 Cleanup (PR #137 — AI Notes, Memory & Local Tools)
- Simplified **AI Notes** tab to one Summarization `.settings-card`, normalized `oMLX (Apple Silicon)` / `Ollama` / `LM Studio` / `Custom` preset detection, collapsed `Advanced (Address & API key)` when switching to any known preset, and replaced the duplicate Memory summary card with a single-line `Configure Memory…` link that moves focus to the **Memory** tab button.
- Wrapped the **Memory** tab API key + `Clear Key` inside `Advanced (API key)` (collapsed when unset; expanded when a key is saved so `Saved for this address` + `Clear Key` remain visible).
- Added the **Local Tools & Updates** card under **Updates & Privacy** backed by a single JS implementation (`desktop/src/local_tools.js`; removed unused Rust `upstream_updates.rs` duplicate). Explicitly opt-in, fetches **only configured tools**, skips drafts and prereleases, and validates release URLs against `https://github.com/`.
- QA scorecard rows: `UX-MEM-02`, `UX-AI-01`, `UX-UPD-01` in [UI_QA_CHECKLIST.md](../standards/UI_QA_CHECKLIST.md).
- QA log: `.agents/qa_logs/issue_135_qa_20270101.md`.
