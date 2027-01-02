# Hindsight Memory Provider (v0.0.9 — Phase 1 Implemented, PR #126)

> **Status:** **Phase 1 implemented** on `feat/v0.0.9-hindsight-memory` (**PR #126**, `Refs #119`). Phase 2 (**Recall / Reflect** search view) remains planned for a follow-up PR.

## Goal
Use a **self-hosted Hindsight** instance as the primary long-term memory provider (`retain`, `recall`, `reflect`) once local audio transcription and LLM extraction are proven reliable.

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

## Verification Status (2027-01-01)
- `cargo test --manifest-path desktop/Cargo.toml -p workstation-core` → **PASS (37/37 in 0.32s)** (including `hindsight` 8/8)
- `cargo test --manifest-path desktop/Cargo.toml --lib hindsight_command_tests` → **PASS (2/2 in 0.06s)**
- `cargo clippy --manifest-path desktop/Cargo.toml --all-targets -- -D warnings` → **PASS (0 warnings)**
- `cd desktop && npm run build && node --test tests/*.test.mjs` → **PASS (36/36 in 820.59ms, `vite build` 1.79s)**
- `ruff check backend release tests && python3 -m unittest tests/unit/test_ui_qa_gate.py -v` → **PASS (8/8 in 0.029s)**
- Native macOS `.dmg` / Windows `.exe` WebView & live self-hosted Hindsight server → **NOT EXECUTED (OS/hardware gap)**
- QA scorecard rows: `UX-MEM-01`..`UX-MEM-04` in [UI_QA_CHECKLIST.md](../standards/UI_QA_CHECKLIST.md)
- QA log: `.agents/qa_logs/v0.0.9_hindsight_qa_20261231.md`

## Remaining Work / Follow-Up
- **Phase 2 PR:** Recall/Reflect search view (`POST .../recall` & `POST .../reflect`).
- **Live server validation:** Verify Phase 1 against a running self-hosted Hindsight instance (confirming `id`/`operation_id` receipt field and auth behavior).
- **Non-blocking hardening follow-ups:** Cross-process claim file for concurrent retains, extracting `renderMemoryTab` out of `settings_modal.js` (sharing Clear-Key logic with AI tab), and surfacing `attempt_count` + unknown states in `storage.rs`.

## Issue #135 Cleanup (PR #137 — AI Notes, Memory & Local Tools)
- Simplified **AI Notes** tab to one Summarization `.settings-card`, normalized `oMLX (Apple Silicon)` / `Ollama` / `LM Studio` / `Custom` preset detection, collapsed `Advanced (Address & API key)` when switching to any known preset, and replaced the duplicate Memory summary card with a single-line `Configure Memory…` link that moves focus to the **Memory** tab button.
- Wrapped the **Memory** tab API key + `Clear Key` inside `Advanced (API key)` (collapsed when unset; expanded when a key is saved so `Saved for this address` + `Clear Key` remain visible).
- Added the **Local Tools & Updates** card under **Updates & Privacy** backed by a single JS implementation (`desktop/src/local_tools.js`; removed unused Rust `upstream_updates.rs` duplicate). Explicitly opt-in, fetches **only configured tools**, skips drafts and prereleases, and validates release URLs against `https://github.com/`.
- QA scorecard rows: `UX-MEM-02`, `UX-AI-01`, `UX-UPD-01` in [UI_QA_CHECKLIST.md](../standards/UI_QA_CHECKLIST.md).
- QA log: `.agents/qa_logs/issue_135_qa_20270101.md`.
