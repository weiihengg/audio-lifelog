# Decision note — where the Synced/Failed mark is recorded

Ticket 06 keeps the ticket's observable requirement (a verified response gates the Synced mark)
and leaves this source disagreement to a human. Both sources are quoted verbatim.

**Ticket 06 acceptance criterion, verbatim:**

> - [ ] SHA-256 is computed per audio and metadata file, sent with the agreed headers, and the receiver's verified response is required before a session is marked Synced; failures are marked Failed, never Synced.

**Build_v0.0.2 Testing Decisions — NightlySyncWorkerTest, verbatim:**

> - Verify successful update of metadata to `SYNCED` on HTTP 200 verification.

**Build_v0.0.2 Implementation Decision 4 — Pruning Policy, verbatim:**

> - Files marked `SYNCED` have their local timestamp recorded.

**Ticket 09 acceptance criterion, verbatim:**

> - [ ] Companion metadata remains as a historical audit record with an explicit pruned flag, and the dashboard presents that state without implying the audio is still present.

## What this build did

`SyncCoordinator` writes an immutable `SyncRecord` through `SyncStateStore`; the production
`SharedPreferencesSyncStateStore` persists the status, the failure reason, the verified audio
digest and the updated-at timestamp for each `(sessionId, partNumber)`. A part is `SYNCED` only
after a verified 200 response whose digest matches; every other exit is `FAILED`. The companion
JSON is read for hashing and uploaded unchanged — this ticket does not rewrite it.

## Rationale and left to a human

State is keyed per finalized part because v0.0.1 writes per-part metadata only (see the
`FinalizedSession` Javadoc). The spec's "update of metadata to SYNCED" sentence appears under
**NightlySyncWorkerTest**, i.e. ticket 07, and ticket 09 separately describes adding a pruned flag
to the historical metadata. This build therefore provides the durable state seam those tickets
can use rather than editing the recorder's metadata writer in ticket 06. A human must decide
whether the canonical Synced flag/timestamp should live in the companion JSON, in
`lifelog_sync_state`, or in both; no silent reconciliation is claimed here.
