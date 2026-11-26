# Agreed seams for ticket 07 (pre-agreed by the ticket)

The ticket states: "Scheduling, retries and backoff are verified with an injected clock and
scheduler; no real overnight wait or device is required." That sentence fixes the seams before
any test is written:

1. `OffloadScheduler` — production `WorkManagerOffloadScheduler` lives in `app/src/main` and
   enqueues a unique periodic request; tests inject a fake that captures `OffloadSchedule`.
   Catches: wrong interval, wrong constraints, wrong backoff. Misses: real WorkManager/OS
   dispatch (device-only, recorded as a gap).
2. `ServiceResolver` — production `NsdServiceResolver` lives in `app/src/main` and discovers
   `_lifelog._tcp` via Android NsdManager; tests inject a fake resolver. Catches: manual override
   precedence, unresolved fail-closed. Misses: real LAN/mDNS responder (device-only gap).
3. `SyncStateStore.all()` — the one read API the worker genuinely needs, to know which finalized
   parts are already SYNCED. Existing `get`/`put` semantics are untouched.
4. `NightlyOffloadRun` — pure JVM orchestration with injected `Clock` and the task-6
   `SyncCoordinator` (whose `Clock`/`Sleeper`/`RetryPolicy` seams are already injected). Tests
   inject fakes and assert observable outcomes only.
5. `SyncTransport` / `HttpSyncTransport` — reused unchanged from task 6; tests use a fake
   transport to prove checksum-verified state transitions.

No new Robolectric suite is planned; enumeration tests extend the existing
`SharedPreferencesSyncStateStoreTest` so the README shim inventory is unchanged.
