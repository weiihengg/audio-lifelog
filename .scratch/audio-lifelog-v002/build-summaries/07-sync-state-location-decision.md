# Decision note — where "marked Synced" is recorded (ticket 07)

Status: **recorded for the human; ticket 06's choice is inherited unchanged.**

## Source A — ticket 07

> "- [ ] Only unsynced audio and companion metadata are uploaded, with checksum verification before the session is marked Synced."

## Source B — spec, Testing Decisions / NightlySyncWorkerTest

> "- Verify successful update of metadata to `SYNCED` on HTTP 200 verification."

## Source C — task 06 decision note (`06-sync-state-location-decision.md`)

> "State granularity is per finalized part. v0.0.1 writes per-part metadata only; a session with several parts is safe only when each part verifies. The key is `(sessionId, partNumber)`."

## What is in code

`NightlyOffloadRun` never writes state. `SyncCoordinator` remains the only component that can move
a part to SYNCED, and it writes to the durable `SyncStateStore` after a 200 `verified` response
whose `sha256` echoes the computed audio digest. Companion JSON files are not mutated by this
ticket.

## Human action requested

Confirm that the durable per-part state store satisfies "marked Synced" for the badge/pruning
tickets. If the spec's metadata-file wording is authoritative, a later ticket must add the JSON
flag; doing it here would change an already-passed task-06 criterion.
