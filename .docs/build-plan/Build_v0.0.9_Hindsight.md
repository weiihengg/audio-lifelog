# Planned Scope Notes: Hindsight Memory Provider (v0.0.9 — Deferred)

> Deferred from the v0.0.8 local-model pipeline session so the workstation first validates **Bring-Your-Own Local Open-Source Model (OpenAI-compatible `/v1` endpoint)**, real endpoint reachability probing, and plain-text (`summary.txt`) extraction end-to-end.

## Goal
Use a **self-hosted Hindsight** instance as the primary long-term memory provider (`retain`, `recall`, `reflect`) once local audio transcription and LLM extraction are proven reliable.

## Privacy & Transport Constraints
- Aligns with [INTENT.md](INTENT.md) and [CODE_STANDARDS.md](../standards/CODE_STANDARDS.md):
  - Default endpoint: local/self-hosted (e.g. `http://127.0.0.1:8888`).
  - `http://` permitted **only** on loopback, RFC1918 LAN, Tailscale (`100.64.0.0/10`, `*.ts.net`), or `*.local`.
  - `https://` required for public hosts; fail closed on public cleartext `http://`.
  - Optional bearer token stored in app-private config (`config_dir`), never committed.
  - Keep PostgreSQL/pgvector Hindsight server external (do **not** bundle heavy runtimes into the Tauri installer).

## Proposed Architecture & Seams (to confirm before TDD)
1. **Config & validation (`HindsightConfig`)** — `base_url`, `bank_id`, `api_key: Option<String>`, `auto_retain: bool`, atomic load/save, and real `/health` reachability probe.
2. **Memory extraction (`extract_session_memory`)** — builds structured payload from `Archive/<session_id>/transcript.json`, optional `summary.txt`, and Companion Metadata.
3. **HTTP client (`HindsightClient` implementing `MemoryProvider`)** — `retain` & `health` against the confirmed Hindsight REST route (e.g. `POST /v1/default/banks/{bank_id}/memories` or `POST /memories/retain`).
4. **Pipeline & retry state** — write `hindsight_status.json` atomically so `Archive/` remains intact if Hindsight is offline; support `Retry Sync` without re-transcribing or re-running extraction.
5. **Desktop UI (Quiet Instrument)** — Hindsight settings card, per-session status pill (`Indexed` / `Pending` / `Failed`), and `Retry Sync` button.

## Open Questions for Future Session
- Exact Hindsight server version & REST endpoint path (`POST /v1/default/banks/{bank_id}/memories` vs `POST /memories/retain`).
- Whether `retain` should ingest raw `transcript.json` segments, extracted `summary.txt`, or both.
- Whether `api_key` is required or optional for self-hosted deployments.
