# ADR 0004 — Nightly offload worker

**Status:** Accepted
**Scope:** `app/src/main/java/com/audio/lifelog/offload/**`, `LifelogApplication`, the manifest,
`SyncStateStore.all()` and their JVM/Robolectric tests.

## Context

Ticket 07 must offload finalized sessions overnight without a device or an overnight wait in the
test loop. Task 06 left three explicit seams open: a discovered target for `SyncTarget.resolve`,
a durable state store, and a transport whose verified response is the only route to SYNCED.

## Decisions

1. **The periodic request is a value object first.** `OffloadSchedule` carries the 24 h interval,
   `requiresCharging = true`, `UNMETERED` and a 15 min linear backoff. `WorkManagerOffloadScheduler`
   is the only production translation to `Constraints`/`PeriodicWorkRequest`, installed idempotently
   by `LifelogApplication` with `ExistingPeriodicWorkPolicy.KEEP`. Tests observe the spec through an
   injected `OffloadScheduler`; the real enqueue is device-only.
2. **WorkManager owns the guards.** Charging and unmetered network are set as OS constraints on the
   periodic request, not re-implemented in app logic. Manual `NetworkType.CONNECTED` one-time work
   (spec Decision 4) is the separate Sync-Now ticket and is not added here.
3. **Discovery is a seam with a real adapter.** `ServiceResolver` is faked in JVM tests;
   `NsdServiceResolver` uses Android NsdManager for `_lifelog._tcp` (the NsdManager form of the
   agreed `_lifelog._tcp.local.`) with a bounded 5 s wait. An unresolved address fails closed;
   a complete manual host/port override bypasses discovery entirely via `SyncTarget.resolve`.
4. **One read API added to the state store.** `SyncStateStore.all()` lists persisted records only;
   PENDING parts are still discovered from finalized files. `get`/`put` semantics are untouched.
5. **The coordinator still owns the transition.** `NightlyOffloadRun` filters already-SYNCED parts,
   then delegates each part to `SyncCoordinator`, which computes both digests, retries timeouts/5xx
   with an injected sleeper, requires a `200` `verified` response with the echo of the audio digest,
   and writes SYNCED or FAILED. A failed part yields `Result.retry()` after backoff.
6. **Settings stay in one record.** The worker passes the whole `Settings` object to the run and
   coordinator, so token, workstation address and retention have a single source. At ticket-07 time
   this worker never deleted audio; ticket 09 adds pruning to the same `NightlyOffloadRun` (ADR
   0006), so the worker now deletes eligible synced audio while retaining companion JSON.

## Consequences

- No device, router, responder, socket or overnight wait is needed for the test loop; all observations
  are JVM/Robolectric through public seams. `WorkManagerAdapterTest` observes the production
  `Constraints` mapping directly, so the charging/unmetered gate is tested, not just specified.
- Real charging state, real Wi-Fi metering, real NsdManager resolution and real WorkManager dispatch
  remain device-only gaps, recorded in the build summary rather than claimed as verified.
- Adding a second resolver or scheduler is a new implementation of an existing interface.
