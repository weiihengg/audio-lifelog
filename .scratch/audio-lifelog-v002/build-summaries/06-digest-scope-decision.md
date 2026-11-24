# Decision note — per-file SHA-256 versus the single-digest receiver contract

Ticket 06 keeps the ticket's value (compute a checksum for each file) and leaves the receiver
contract change to a human. All sources are quoted verbatim.

**Ticket 06 acceptance criterion, verbatim:**

> - [ ] SHA-256 is computed per audio and metadata file, sent with the agreed headers, and the receiver's verified response is required before a session is marked Synced; failures are marked Failed, never Synced.

**Build_v0.0.2 Implementation Decision 4 transfer contract, verbatim:**

> - Headers: `X-Lifelog-Token: <pre_shared_token>`, `X-Lifelog-SHA256: <hex_digest>`, `X-Lifelog-Session-ID: <session_id>`.

**Build_v0.0.2 User Story 23, verbatim:**

> As a user offloading recordings, I want the phone and workstation to verify the SHA-256 cryptographic checksum of each audio and metadata file upon upload, so that corrupted or incomplete transfers are rejected and retried.

**AUD-002-05 receiver ADR 0002, decision 2, verbatim:**

> **The digest covers the audio stream bytes.** The ticket and the spec's transfer contract declare one `X-Lifelog-SHA256` header. The companion JSON is staged and validated as an object but is not covered by that digest, because the ticket asks for one digest of the received bytes.

## What this build did

`SyncCoordinator` computes two independent SHA-256 digests with `FileSha256`: one over the audio
part and one over the companion JSON, both from the on-disk bytes. `HttpSyncTransport` sends the
audio digest in the agreed `X-Lifelog-SHA256` header and the metadata digest in an additive
`X-Lifelog-Metadata-SHA256` header. The receiver's response is accepted only when it reports
`status: "verified"` and echoes the computed **audio** digest, matching what the existing receiver
validates and returns. No receiver code was changed in this ticket.

## Left to a human

Whether to extend `ingestion_server.py` (task 05) to require and verify
`X-Lifelog-Metadata-SHA256` before returning `verified`, and whether the response should then
carry both digests. Until that ruling, the metadata digest is computed, sent and test-observable
but not cryptographically verified on the workstation; a corrupted companion JSON is still
rejected by the receiver's JSON parse, not by a digest comparison.
