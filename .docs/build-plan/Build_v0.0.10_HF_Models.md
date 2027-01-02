# Hugging Face Transcription Model Catalog & Download Manager (v0.0.10 — PR #138)

> **Status:** **Implemented (catalog, download manager, IPC, Settings UI)** on `feat/134-hf-transcription-models` (**PR #138**, `Closes #134`). Native `transcribe-rs` inference wiring and live Parakeet SHA-256 verification remain follow-up work.

## Goal
Provide a quiet, monochrome, offline-first local transcription model catalog and verified Hugging Face download manager in Desktop **Settings → Transcription**, while keeping the existing **Transcribe** action (`backend/verify_audio.py` / `faster-whisper`) safe and functional until native `transcribe-rs` inference is wired.

## Engine Split (Explicit Contract)
- **Active Transcribe profile (today):** Bounded `faster-whisper` selector (`tiny`, `base`, `small`, `medium`, default `base`). Validated in `process_session_command` before spawning `verify_audio.py`; GGML catalog IDs are explicitly rejected.
- **Upcoming native engine catalog (managed in-app):** Curated Hugging Face GGML/ONNX entries (`whisper-tiny`, `whisper-base`, `whisper-small`, `whisper-large-v3-turbo-q5_0`, default `whisper-large-v3-q5_0` badged **Default (native engine)**, and `parakeet-tdt-0.6b-v3-int8` with `hashes_verified: false` / fail-closed `Checksum pending`).

## Architecture & Seams
1. **`desktop/crates/workstation-core/src/models.rs`:**
   - Static catalog validation (`validate_catalog`), HTTPS `huggingface.co` allowlist, legacy selection migration, atomic `transcription_model.json` persistence (explicit `null` preserved).
   - `HardwareProbe` seam + pure `recommend_model` rules.
   - `ModelManager` state machine with single-active-download lock, combined free-space check (+64 MiB safety margin), `.backups/` swap recovery outside `.tmp/`, per-read + overall download timeout (`DOWNLOAD_TOTAL_TIMEOUT`), lost-wakeup-safe `Notify` cancel handling, streaming SHA-256 verification, atomic directory rename, ref-counted `TranscribingGuard`, poison-safe/fail-closed lock handling, and `delete_model` refusal while downloading or transcribing.
2. **Tauri IPC (`desktop/src-tauri/src/lib.rs`):** `list_transcription_models`, `select_transcription_model`, `download_transcription_model`, `cancel_transcription_model_download`, `delete_transcription_model`, `verify_transcription_model`, plus `transcription-model-progress` event sink.
3. **Desktop UI (`desktop/src/core/model_catalog.js`, `desktop/src/views/settings_modal.js`):** Bounded `faster-whisper` selector, catalog cards with `role="meter"` accuracy bars, `role="progressbar"` in-place progress patching, two-step Delete confirm, focus restoration across structural re-renders, and retryable error state on fetch failure.

## Verification Status (2027-01-02)
- `cargo test --manifest-path desktop/Cargo.toml -p workstation-core` → **PASS (60/60 in 0.70s)** (includes `download_times_out_on_slow_drip_stream`)
- `cargo test --manifest-path desktop/Cargo.toml -p audio-lifelog-workstation --lib` → **PASS (3/3 in 0.12s)**
- `cargo check --manifest-path desktop/Cargo.toml --all-targets` → **PASS**
- `cargo clippy --manifest-path desktop/Cargo.toml --all-targets -- -D warnings` → **PASS (0 warnings)**
- `cd desktop && npm run build && node --test tests/*.test.mjs` → **PASS (50/50 in 3.49s, 0 failed, 0 cancelled)**; Vite built 73 modules (`99.06 kB` JS, `17.51 kB` CSS)
- Live Hugging Face download, native `transcribe-rs` inference, and native macOS/Windows WebView rendering → **NOT EXECUTED (OS/hardware gap)**
- Decision record: [ADR 0013](../decisions/0013-hf-model-catalog-and-download-manager.md)
- QA scorecard rows: `UX-MODEL-01`..`UX-MODEL-04`, `UX-HW-01` step 4 in [UI_QA_CHECKLIST.md](../standards/UI_QA_CHECKLIST.md)
- QA log: `.agents/qa_logs/issue_134_qa_20270101.md`

## Known Gaps / Follow-Up
- Live-verify and pin `istupakov/parakeet-tdt-0.6b-v3-onnx` commit revision and real SHA-256 digests.
- Wire `transcribe-rs` behind the `AudioTranscriber` seam with platform build verification across macOS Metal, Windows Vulkan, and Linux CPU.
- Add end-to-end test confirming each bounded `faster-whisper` profile loads cleanly in `backend/verify_audio.py`.
