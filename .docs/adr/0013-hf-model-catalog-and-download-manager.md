# ADR-0013: Hugging Face Model Catalog & Download Manager Seam

- **Status:** Accepted
- **Date:** 2027-01-01
- **Issue / PR:** #134 / PR #138

## Context
The Desktop Workstation currently runs transcription via `backend/verify_audio.py` (`faster-whisper`), which accepts legacy model profile names (`tiny`, `base`, `small`, `medium`). In parallel, we are preparing an in-house native engine (`transcribe-rs` / whisper.cpp / ONNX Runtime) that loads local GGML/ONNX weights downloaded from Hugging Face.

Mixing GGML catalog IDs (such as `whisper-large-v3-q5_0`) into the active `whisperModel` setting broke the primary Transcribe flow because `verify_audio.py` cannot load GGML binaries.

## Decision
1. **Strict Engine/Selection Separation:**
   - Keep `store.whisperModel` defaulted to `"base"` and strictly bound to the legacy `WHISPER_PROFILES` selector (`tiny`, `base`, `small`, `medium`) in **Settings → Transcription**.
   - Guard `process_session_command` with `validate_legacy_whisper_model` so incompatible GGML catalog IDs are rejected before spawning `verify_audio.py`.
   - Manage the Hugging Face GGML catalog as a separate download/selection surface until `transcribe-rs` is linked and verified.
2. **Content-Hash-Pinned Catalog & Fail-Closed Security:**
   - Curated Whisper GGML files are **content-hash-pinned** at revision `main` with live-verified SHA-256 digests and sizes.
   - `parakeet-tdt-0.6b-v3` remains honestly disabled (`hashes_verified: false`, `sha256: None`) and fails closed until live hashes are verified in a follow-up task.
   - `validate_base_url` enforces `https://huggingface.co` in production builds (plain HTTP loopback allowed only under `#[cfg(test)]`).
   - Expose `verify_installed_model` (`verify_transcription_model` IPC) so users can re-hash installed files against same-size corruption.
3. **Crash-Safe Atomic Swaps & Concurrency:**
   - Stage downloads inside `<models_dir>/.tmp/<id>-<nonce>` with a `TempDirGuard` that deletes staging on error/cancel.
   - Check free disk space against `new_bytes + existing_bytes + DISK_SAFETY_MARGIN_BYTES` before replacing an existing install.
   - Move existing installs to `<models_dir>/.backups/<id>.bak-<nonce>` (outside `.tmp`) during the two-rename swap, and restore interrupted swaps on startup in `cleanup_stale_temp_dirs()` / `recover_interrupted_swaps()`.
   - Configure both `connect_timeout` (15 s) and `read_timeout` (60 s) on the `reqwest::Client`.
   - Use generation-ID-guarded `active_download` tracking with `tokio::sync::Notify` + `tokio::select!` so `cancel_download` releases the active slot immediately and cancel-then-retry never races.
4. **RAII Delete-While-Transcribing Guard:**
   - `ModelManager::acquire_transcribing_guard` returns a ref-counted `TranscribingGuard` held across `process_session_command`'s `spawn_blocking` call (protecting both the active profile and the currently selected catalog model).
   - Disable the Delete button in Settings → Transcription while any session has an active `"transcribing"` job.
5. **Low-Jank Progress Updates & Honest Error Recovery:**
   - Update only the active card's `role="progressbar"` attributes and summary text in place during progress ticks (preserving focused Cancel/Delete buttons).
   - Filter global `main.js` subscribers so `modelCatalog` progress ticks do not re-render sidebar, session list, or inspector.
   - Surface retryable error states for failed catalog fetches and log/report progress-subscription failures instead of swallowing them.

## Consequences
- Primary `Transcribe` stays working on fresh installs with `base`.
- No unverified weights can be downloaded, and interrupted swaps or corrupt files are detected/recovered honestly.
- Follow-up work is required to (a) link `transcribe-rs`, (b) live-verify Parakeet SHA-256 digests, and (c) run `UX-HW-01` screenshots at `720×520` / `200%` zoom on native macOS WebKit and Windows WebView2.
