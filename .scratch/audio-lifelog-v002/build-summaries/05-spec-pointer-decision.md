# Decision note — spec pointer for the ingestion receiver (ticket 05)

Status: **human action open.** Both sources are quoted verbatim. The Builder kept
the ticket's scope and made no silent substitution.

## Source A — Head Engineer's build brief for this ticket

> "Spec: /home/ubuntu/Personal Projects/Audio-Lifelog_ProjectFolder/Audio-Lifelog/BuildPlan/Build_v0.0.2 (Solution — workstation transcription receiver, Implementation Decision 4, User Stories 22–24)"

The ticket's own title is:

> "05: Workstation ingestion receiver with token, checksum and transcription dispatch"

## Source B — `BuildPlan/Build_v0.0.2`

The decision actually describing this receiver is numbered 5, not 4:

> "### 5. Workstation Ingestion Receiver
> - A lightweight Python daemon (`ingestion_server.py`) using FastAPI/Uvicorn.
> - Advertises service via Zeroconf/mDNS under service type `_lifelog._tcp.local.`.
> - Validates pre-shared token and verifies incoming SHA-256 against actual stream bytes before acknowledging.
> - Saves incoming files into a configured staging directory: `~/Lifelog/Ingestion/Staging/<session_id>/`.
> - Spawns asynchronous verification/transcription via `verify_audio.py` and outputs timestamped transcript documents into `~/Lifelog/Transcripts/`."

Decision 4 is the Android sync/retention engine (it contains the upload header
contract this receiver implements):

> "### 4. Background Sync & Retention Engine
> - **Transfer Contract**:
>   - Upload format: Multipart HTTP POST to `/api/v1/sessions/upload`.
>   - Headers: `X-Lifelog-Token: <pre_shared_token>`, `X-Lifelog-SHA256: <hex_digest>`, `X-Lifelog-Session-ID: <session_id>`.
>   - Payload: Audio file (`.opus` or `.m4a`) + companion JSON metadata (`.json`).
>   - Response: `200 OK` with JSON `{ "status": "verified", "sha256": "..." }`."

The stories named by the brief (22–24) are token, checksum and phone retention:

> "22. As a security-conscious user, I want all uploads authenticated using a configurable local pre-shared token, so that unauthorized devices on the local network cannot write to my workstation."
> "23. As a user offloading recordings, I want the phone and workstation to verify the SHA-256 cryptographic checksum of each audio and metadata file upon upload, so that corrupted or incomplete transfers are rejected and retried."
> "24. As a user with limited phone storage, I want files marked as successfully synced to be automatically pruned from my phone after a configurable retention period (e.g. 24 hours, 48 hours, or manual only), so that local storage never fills up."

The workstation receiver stories are actually 28–29:

> "28. As a user on my desktop computer, I want a lightweight Python ingestion daemon that runs in the background, listens on a designated local port, and safely stages incoming uploads into a structured directory."
> "29. As a user whose workstation receives a finalized session, I want the ingestion daemon to automatically dispatch the verified audio into the existing `verify_audio.py` / `faster-whisper` transcription pipeline, so that text transcripts are ready when I wake up."

## What is in code today

The receiver implements Decision 5 and Decision 4's transfer contract, and the
token/checksum halves of stories 22–23. Story 24 (phone-side pruning) is an
Android concern and was not touched. The decision/story numbers in the brief
were not silently reinterpreted.

## Human action requested

Confirm whether the brief intended Decision 5 / stories 22–23 + 28–29, or a
separately numbered task list, and update the brief or the spec accordingly.
No code change is implied by the numbering alone.
