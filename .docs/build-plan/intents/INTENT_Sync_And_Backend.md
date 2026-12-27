# Feature Intent: Sync Transport & Workstation Backend

## 1. Purpose
Provide a zero-effort, cryptographically verified local-network bridge from the Android edge buffer to the user's personal workstation, followed by offline transcription and (in `v0.0.4+`) local AI knowledge indexing.

---

## 2. Mobile Sync, Transport Security & Retention (`v0.0.2` – `v0.0.7`)
* **Flexible Auto-Sync (`WorkManager`):**
  - Configurable frequency: `Off` (manual only), `Daily`, or `Weekly` (with user-selected day of week).
  - Independent, user-configurable constraints: **Require Charging** (default ON) and **Require Unmetered Wi-Fi** (default ON). Users may disable either constraint to allow sync over battery or metered/cellular Tailscale connections.
* **Manual Sync & Connection Probe:**
  - **"Sync Now"** triggers an immediate one-time `WorkManager` job (`NetworkType.CONNECTED`).
  - **"Test Connection"** probes `GET /health` with `X-Lifelog-Token` on any `CONNECTED` network and surfaces live reachability, authentication, and Workstation version status.
* **Discovery & Flexible Endpoints (`v0.0.7`):**
  - Supports automatic LAN mDNS (`_lifelog._tcp.local.`) as well as flexible manual/QR-paired endpoints: Tailscale (`100.64.0.0/10`, `*.ts.net`), LAN IP/host, or public `https://` URLs.
  - **Transport Security Policy (`LocalHostPolicy`):** Permits `https://` for any valid host (TLS-encrypted over the internet) and permits `http://` **only** over encrypted tunnels (Tailscale) or local networks (RFC1918, loopback, `*.local`). Cleartext `http://` to public IPs/domains is always blocked.
* **Zero-Cloud QR Pairing & Authentication (`v0.0.7`):**
  - The Workstation auto-generates an **Ingestion Token** (`X-Lifelog-Token`) on first launch and displays a pairing QR code containing `{ url, token }` for one-scan setup on Android (zero cloud accounts or third-party OAuth).
  - `X-Lifelog-Token` may be toggled optional on private Tailscale/LAN links, and is **required** whenever Android connects over `https://`.
* **Dual Integrity Verification (`v0.0.3`):**
  - Both the audio file (`.opus`/`.m4a`) and its companion metadata file (`.json`) are hashed with SHA-256 on the phone and verified byte-for-byte on the workstation before returning `200 OK`.
* **Retention & Pruning:**
  - Configurable retention (`24h`, `48h` default, or `Manual Only`).
  - Automatic pruning deletes only `SYNCED` audio files older than the threshold while keeping companion metadata (`audio_pruned: true`).
  - When set to `Manual Only`, a **"Clean Up Synced Audio Now"** action lets the user bulk-prune all `SYNCED` audio files on demand.

---

## 3. Workstation Ingestion Receiver (`v0.0.7` Tauri Desktop App & Legacy `ingestion_server.py`)
* **Cross-Platform Tauri Desktop App (`desktop/`):** Native macOS (`.dmg`) build first, built cross-platform for Windows (`x86_64`, `ARM64`) and Linux (`x86_64`, `ARM64`), minimizing to the system tray / menu bar when closed.
* **Native Rust HTTP Receiver:** Implements `GET /health` (Connection Probe) and `POST /upload` (multipart `audio` + `metadata`, `X-Lifelog-Token`, `X-Lifelog-SHA256`, `X-Lifelog-Metadata-SHA256`) with atomic temp-file writes and SHA-256 verification.
* **3-Stage Storage Organization (Default Root `~/Lifelog/`, User-Configurable):**
  - `Incoming/<session_id>/`: Landing zone for verified `v0.0.7` audio + Companion Metadata transfers.
  - `Processing/`: Reserved for `v0.0.8+` asynchronous transcription (`faster-whisper`) and extraction.
  - `Archive/`: Reserved for post-processed sessions.
* **Legacy CLI Daemon (`ingestion_server.py`):** Remains available as a standalone Python FastAPI/Uvicorn receiver for headless Linux/workstation setups.
* *(Note: Audio transcription and RAG indexing are held out of `v0.0.7` to validate end-to-end file transfer first.)*

---

## 4. Knowledge & Agent RAG Pipeline (`v0.0.4+` — Deferred)
* **Silence Trimming & Normalization:** VAD-based silence stripping and conversational segment chunking.
* **Local LLM Knowledge Extraction:** Structured JSON extraction (summary, action items, key facts, topics) via Ollama / vLLM.
* **Vector Database & Embeddings:** Local embeddings (`bge-small-en` or `nomic-embed-text`) stored in LanceDB / Chroma / Qdrant.
* **Relational Index & Agent Retrieval:** SQLite metadata/topic graph + CLI/local HTTP/MCP query interface for personal AI agents.
* **Optional Future Additions:** Speaker diarization and multi-device mesh relay.
