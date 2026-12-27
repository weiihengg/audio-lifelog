# ADR 0002 — Workstation ingestion receiver seams

**Status:** Accepted
**Scope:** `ingestion_server.py` (AUD-002-05), its tests and `requirements-ingestion.txt`.
No Android, Gradle or state-model code is involved.
**Superseded by:** v0.0.3 ticket 10 (dual-digest receiver) — see the "Superseding note — v0.0.3 ticket 10" section below; decision 2 is kept here as the v0.0.2 historical record, not rewritten.

## Context

The receiver must be runnable and testable on the workstation before a phone can
reach it. The host has FastAPI, Uvicorn, Starlette's `TestClient` (httpx) and
`python-multipart`, but no `zeroconf` and no pytest. The ticket requires the
dispatch and advertisement paths to exist in production code, not only in tests.

## Decisions

1. **One app factory, two injected seams.** `create_app(config, runner=None,
   registrar=None)` is the only construction path. `VerificationRunner.run`
   has one real adapter (`SubprocessVerificationRunner`) and
   `ServiceRegistrar.register/close` has one real adapter (`ZeroconfRegistrar`).
   Tests inject fakes at the same public seams; `runner=None` is not a no-op,
   it selects the real adapter. A fake runner that merely records calls is not
   enough: a separate test patches the process boundary to prove the real
   adapter invokes `verify_audio.py --json` and writes a transcript.

2. **The digest covers the audio stream bytes.** The ticket and the spec's
   transfer contract declare one `X-Lifelog-SHA256` header. The companion JSON
   is staged and validated as an object but is not covered by that digest,
   because the ticket asks for one digest of the received bytes. User Story 23
   asks for a checksum of "each audio and metadata file"; both sources are
   quoted verbatim in
   `.scratch/audio-lifelog-v002/build-summaries/05-digest-scope-decision.md`
   and the ruling is left to a human.

3. **Digest before acknowledgement, rename after digest.** Upload bytes are
   streamed into a same-directory temporary file while hashing. A mismatch
   deletes the temporary file and returns 400 without a final artifact; a match
   is renamed into `<staging>/<session_id>/<original-name>` before the response
   is sent. Metadata is written through the same atomic-write helper. Session
   ids and filenames are validated as single safe path components.

4. **Dispatch completes before the response and is non-fatal to a verified upload.**
   The runner is called before the 200 response, so "transcript produced without
   a manual command" is observable in one request. The spec's word
   "asynchronous" is quoted verbatim in
   `.scratch/audio-lifelog-v002/build-summaries/05-dispatch-timing-decision.md`
   and left to a human. A backend failure is logged to stderr and does not roll
   back verified bytes or turn the upload into a 5xx: a retry of a corrupted
   transfer is a different problem from a missing model. Transcripts go directly
   into `<transcripts>/`, as spec line 169 states.

5. **Advertisement is optional and lazy.** `zeroconf` is imported inside
   `ZeroconfRegistrar.register`, never at module import. Import failure prints
   one explicit warning naming `requirements-ingestion.txt` and the daemon
   keeps serving. `LIFELOG_ADVERTISE=0` / `--no-advertise` skips registration
   entirely. `ServiceInfo` is built with keyword arguments and a fully
   qualified instance name: current python-zeroconf makes `addresses`
   keyword-only and documents `name` as fully qualified.

6. **The token stays in local configuration.** It is read from `LIFELOG_TOKEN`
   only, compared with `hmac.compare_digest`, and has no CLI flag (a flag would
   expose it in process listings). An empty token fails closed at startup.
   No API key, cloud account, analytics or telemetry is read or sent.

7. **The default port is a local assumption.** The spec asks for a configurable
   port without giving a number; 8765 is the documented default, overridable
   by `LIFELOG_PORT` or `--port`.

## Consequences

- Tests need no phone, router, mDNS responder, pytest, faster-whisper model or
  cloud credential. Real mDNS behaviour on this host remains unclaimed.
- Adding a second transport or registrar adapter is a new implementation of an
  existing protocol, not a change to the HTTP seam.
- Because the digest covers audio only, a corrupted companion JSON is rejected
  by the JSON parse but not cryptographically. A per-file digest needs a new
  header contract and a human ruling.

## Superseding note — v0.0.3 ticket 10 (workstation dual-digest verification)

Decision 2 above remains the v0.0.2 record and is not rewritten here. Ticket 10 of the v0.0.3 spec
requires `ingestion_server.py` to require `X-Lifelog-Metadata-SHA256`, verify the SHA-256 of the
companion JSON bytes as well as the audio stream, reject a missing, malformed or mismatched
companion digest with HTTP 400 before staging anything, and echo both verified digests in the 200
response (`sha256` and `metadata_sha256`). The audio digest header, the token, session/filename
validation, JSON-object validation, dispatch timing, non-fatal backend failure and advertisement
decisions are unchanged. The old audio-only receiver contract and the verbatim source conflict are
recorded in
`.scratch/audio-lifelog-v003/build-summaries/10-receiver-dual-digest-decision.md`.
