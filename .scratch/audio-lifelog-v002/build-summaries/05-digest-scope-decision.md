# Decision note — SHA-256 scope on upload (ticket 05)

Status: **human action still open.** Both sources are quoted verbatim. The ticket's
single-digest value was implemented; the documents were not silently reconciled.

## Source A — ticket and spec transfer contract (one digest)

Ticket 05, checkbox 3:

> "- Multipart uploads carry the pre-shared token, session id and SHA-256 digest; a wrong token is rejected with 401 and a digest mismatch with 400."

Ticket 05, checkbox 4:

> "- A valid upload is staged in a structured session directory and its digest is checked against the received bytes before success is acknowledged."

Spec, Implementation Decision 4 (Transfer Contract):

> "- Headers: `X-Lifelog-Token: <pre_shared_token>`, `X-Lifelog-SHA256: <hex_digest>`, `X-Lifelog-Session-ID: <session_id>`."

Spec, Implementation Decision 5:

> "- Validates pre-shared token and verifies incoming SHA-256 against actual stream bytes before acknowledging."

## Source B — spec User Story 23 (per-file digests)

> "23. As a user offloading recordings, I want the phone and workstation to verify the SHA-256 cryptographic checksum of each audio and metadata file upon upload, so that corrupted or incomplete transfers are rejected and retried."

## What is in code today

One `X-Lifelog-SHA256` header is required and checked against the streamed audio
bytes with `hmac.compare_digest` before the final file is renamed into place.
The companion JSON part is required, parsed as an object and staged; it is **not**
covered by a second digest. This follows the ticket and the transfer contract,
as the project's conflict rule requires.

## Human action requested

Rule on whether the metadata part needs its own checksum header (and what its
name should be), or confirm that the single audio digest is authoritative. The
current wire format is unchanged until that ruling arrives; changing it requires
a matching change in the Android sync client, which is outside this ticket.
