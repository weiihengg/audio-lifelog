# ADR 0005 — Sync Now and dashboard sync status

**Status:** Accepted
**Scope:** `dashboard/**` badge, button and context display; `offload/**` one-time scheduling and
completion watcher; optional context-tag schema in the companion JSON and its tests.

## Context

Ticket 08 must let a user see per-part transfer state and trigger an immediate offload. Task 07's
critique C1 warned that its worker hand-wires production defaults inline and that a second entry
point would either duplicate the retry budget/clock or introduce a second composition root. The
ticket therefore requires reusing task 7's production seam.

## Decisions

1. **A badge is a pure mapping of recorded state.** `SyncBadge.from(SyncStatus)` yields one word
   and one accessibility description; `DashboardController.syncStatusOf` reads the task-6
   `SyncStateStore`, where a missing record is PENDING. No badge is inferred from filenames,
   transport exceptions or file existence.
2. **One worker, one graph, two schedules.** Sync Now enqueues a one-time request for the *same*
   `NightlyOffloadWorker` class, so the transport, `RetryPolicy.bounded(3, 100L)`, sleeper,
   `Clock.systemUTC`, resolver, `RecordingStore`, `FinalizedSessionScanner`, skip-synced filter
   and `SyncCoordinator` are constructed in exactly one place. `ManualSyncSchedule` adds only four
   request-level facts: `CONNECTED`, no charger, a unique work name and the same
   `OffloadSchedule.BACKOFF_MILLIS`. No defaults were copied.
3. **The manual flag bypasses one gate only.** `NightlyOffloadRun.run(..., manual)` skips the
   `nightlySyncEnabled()` check and nothing else: discovery precedence, checksum verification,
   the 200 `verified` gate and FAILED/SYNCED transitions are unchanged. Manual work may use mobile
   data by design; the nightly hard gate (never battery or mobile data) still holds for the
   periodic request.
4. **One tap, one observable request.** `scheduleOneTime` uses `ExistingWorkPolicy.REPLACE`: a tap
   always produces a fresh request id that the watcher can follow (KEEP could return an id that
   WorkManager discarded, leaving the button stuck). `WorkManagerWorkCompletionWatcher` observes
   that id with `observeForever` (no LifecycleOwner needed) and invokes the callback on the main
   thread when the work finishes. The same controller then re-reads the store and refreshes the
   rows without recreating the screen.
5. **Context tags are optional metadata, not invented facts.** `SessionContext` and three optional
   JSON fields define the display contract; `FinalizedSessionScanner` reads them safely and the
   selected-session panel shows "Not captured" for absent or blank values. Capturing SSID,
   orientation and battery impact at record time is a producer concern and is routed to the Head
   Engineer (decision note 08-context-tags-producer-decision.md), not silently implemented here.

## Consequences

- Real WorkManager dispatch, LiveData completion on a device, a live LAN receiver and real charging
  or network state remain gaps; all evidence here is JVM/Robolectric or build-artifact based.
- Production recordings written today carry no context tags, so the detail panel currently shows
  "Not captured" for all three; the display path is exercised with genuine metadata files.
- REPLACE cancels an older in-flight manual run on a new tap. That is safe because per-part state
  is durable and the run re-skips SYNCED parts, but it can leave a part FAILED for the next run.
- The manual flag is a boolean through a six-argument seam; a future third entry point should turn
  it into a small value object rather than add another boolean.
