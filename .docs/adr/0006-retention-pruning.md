# ADR 0006 — Local audio retention and the SYNCED transition

**Status:** Accepted for ticket 09; one inherited ADR 0003 sentence is flagged for a human.
**Scope:** `app/src/main/java/com/audio/lifelog/retention/**`, the pruned read model in
`dashboard`, the `SyncCoordinator` transition rule, the `NightlyOffloadRun` pass, and their
JVM/Robolectric tests.

## Context

Ticket 09 must reclaim phone storage without losing the audit trail. Task-6 and task-7 critiques
carried two concrete concerns into this ticket: the sync store had no lifecycle use beyond reads,
and a later transient failure could demote a verified `SYNCED` part to `FAILED`, making its audio
permanently unprunable under a rule that only prunes `SYNCED` parts.

## Decisions

1. **The pruner keys on the durable verification timestamp.** `RetentionPruner` reads
   `SyncStateStore.all()`, keeps only `SYNCED` records with a positive `updatedAtMillis()`, and
   compares `now - verifiedAt >= retention.hours()`. The companion JSON supplies the
   `(sessionId, partNumber)` identity; file mtime is never used as a fact. A corrupt companion is
   skipped, never guessed at.
2. **Metadata outlives audio with an explicit flag.** The audio file is deleted first; the
   companion JSON is rewritten atomically with `audio_pruned: true` and every recorded field
   intact. If the audio is already gone and the flag is false or missing, a later pass repairs it.
   An already-flagged record is not rewritten at all, which makes the pass idempotent in bytes as
   well as effects.
3. **SYNCED is terminal.** `SyncCoordinator.sync` returns `SYNCED` immediately for an already
   verified part and never re-uploads it. Its `fail` path re-checks the store before writing
   `FAILED`, so a verification that lands mid-attempt cannot be demoted by the response that
   arrives afterwards. A malformed stored `SYNCED` row (no digest or no timestamp) reads as
   `PENDING` instead, so it cannot authorise a deletion.
4. **No new sync-store method was needed.** `all()` (added in ticket 07) is the enumeration this
   ticket uses. No `delete`/`remove` is added: the durable `SYNCED` record must stay so the dashboard
   can tell a pruned session apart from one that never syncs. Removing it would make the badge
   `PENDING` and destroy the audit fact the ticket requires.
5. **Pruning runs inside the one offload pass.** `NightlyOffloadRun` invokes the pruner before the
   nightly-enabled gate, so both the periodic worker and Sync Now reclaim space, and a device whose
   parts are all already synced still prunes on the next run. Retention is independent of the
   nightly toggle; `MANUAL_ONLY` is a no-op. Pruned rows are excluded from the upload pass so a
   historical record is never retried as missing audio.
6. **The dashboard says "Audio pruned", never plain "Synced", for a pruned row.** The scanner keeps
   flagged metadata-only companions, carries the flag into `FinalizedSession`, and the controller's
   badge mapper and playback gate use it. Deleting such a row removes only the remaining JSON and
   still reports a complete deletion.

## Consequences

- Scheduled WorkManager dispatch, charging state, Wi-Fi metering and real device storage are not
  exercised; the pass is observed with an injected `Clock`, real files in a JVM temp directory and
  in-memory stores at the existing seams.
- The `SYNCED` rule changes task-6 behaviour. ADR 0003 decision 3 says, verbatim: "The coordinator
  records `FAILED` on every non-success exit, including an already-`SYNCED` part whose retry
  failed." Task-6 critique C2 said, verbatim: "last-write-wins status can demote `SYNCED` → `FAILED`
  (ADR 0003 decision 3, asserted by `failuresNeverOverwriteAnEarlierSyncedRecordWithSuccess`), so a
  transient failure after a verified transfer makes the audio permanently unprunable under 09's rule
  even though the receiver holds verified bytes — fail-safe for data, but silent storage growth."
  Both are quoted in `.scratch/audio-lifelog-v002/build-summaries/09-synced-transition-decision.md`
  and left to a human; ADR 0003 is not silently rewritten.
- A device that was synced under the old semantics with a `FAILED` record for already-verified
  bytes will keep that audio until the user re-syncs or manually deletes it. The pruner never
  guesses that a `FAILED` part was really verified.
