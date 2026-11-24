# Agreed seams for ticket 08 (fixed before the first test)

The ticket fixes the verification strategy: "Badge mapping and button command are verified with
injected state and file effects, without an emulator or touch screen." Those words, plus the task-6
and task-7 seams already in the tree, fix the seams below before any test is written.

1. `SyncStateStore.get(sessionId, part)` — task-6 durable seam, unchanged. A fake/in-memory store
   supplies PENDING/SYNCED/FAILED records; the controller maps each finalized part through it.
   Catches: wrong badge per recorded state, missing record shown as PENDING. Misses: real
   SharedPreferences corruption paths (already covered by `SharedPreferencesSyncStateStoreTest`).
2. `SyncBadge` (new, pure) — one mapper from `SyncStatus` to the row's visible text and its
   accessibility content description. Catches: label drift and unmapped states. Misses: actual
   TextView binding (covered by the Robolectric screen test).
3. `SyncNowCommand` (new) — `start(Runnable onResult)`: the button's only offload entry point. A
   fake starts an immediate offload and invokes `onResult` when its state effect is observable;
   the controller refreshes in the same instance, proving the badge updates without a restart.
   Catches: button wiring, duplicate taps, refresh-after-result. Misses: real WorkManager dispatch
   and the real network hop (device-only, declared as gaps).
4. `ManualSyncScheduler.scheduleOneTime(ManualSyncSchedule)` (new) + the existing
   `WorkManagerOffloadScheduler` adapter — framework-independent request on one side, real
   `OneTimeWorkRequest` `Constraints`/`InputData` mapping on the other. The pure test observes the
   request value; `ManualSyncSchedulingTest` observes the real WorkManager request object directly
   (as task 7's `WorkManagerAdapterTest` does). Catches: `CONNECTED`, no charging, same worker
   class, manual flag. Misses: OS dispatch.
5. `NightlyOffloadRun` (task-7 seam, one added overload) — the manual flag bypasses only the
   nightly-enabled gate; the skip-synced filter, resolver, coordinator, retry budget, clock and
   sleeper are the task-7 production objects. No second composition root and no copied defaults.
   Catches: manual override policy and unchanged SYNCED gate.
6. `FinalizedSessionScanner` over the companion JSON on disk — optional context-tag fields are
   read with a safe reader; absent/blank values become an explicit "not captured" presentation,
   never an invented SSID, orientation or battery number. Catches: honest missing values and real
   file effects. Misses: the producer of those tags at record time (routed to Head Engineer).
7. `AuditDashboardActivityTest` (existing Robolectric suite) — JVM framework observation of the
   real row badge, context text and button click. The command is injected through a protected
   factory overridden by a local test subclass. No emulator, touch screen or rendered pixels.

No new Robolectric suite is added, so the README's host-shim inventory stays unchanged.

## Addendum — context-tag producer fix (same ticket, QA criterion 3)

The fixing brief fixes the two seams below before any new test is written; they are the only
boundaries the new tests touch.

A. `AudioCaptureCoordinator` + new `ContextTagSource` + existing `RecordingStore`/`MetadataJson`
   (JVM). A test double supplies the platform strings; the production coordinator remains the
   **only** production `PartMetadata` construction, composes `SessionContext` from them, serialises
   through the real `MetadataJson` and writes the companion JSON through the real `RecordingStore`.
   Catches: real recordings no longer persist blank tags. Misses: the Android permission/battery
   source (covered by B).
B. `AndroidContextTagSource` over the existing `WifiSsidReader`/`PermissionChecks` path and
   `BatteryManager.isCharging()` (Robolectric). Driven through the real
   `LifelogForegroundService` composition, so a companion JSON read off the service's own
   `filesDir` proves the end-to-end production path. Catches: SSID when location is granted and
   Wi-Fi reports a real name, the explicit sentinel otherwise, the defined charging label, and
   that no location permission is requested while the filter is off. Misses: real device Wi-Fi and
   battery hardware — no device evidence is claimed.

Orientation is read from the same immutable `Settings` record that builds the trigger's
`DebounceStateMachine`/`SensorFusionAdapter` in `newRuntime()`; no literal and no second owner.
