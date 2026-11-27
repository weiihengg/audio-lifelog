# Seams agreed — AUD-003-12 manual synced-audio cleanup

Fixed point: `3c23ab6` (v0.0.2 retention tip; this branch currently points there).
Base branch carries v0.0.2 tasks 02–09 only — it does NOT contain v0.0.3 ticket 01's
settings additions, so this ticket adds no new preference fields.

Agreement source: the Head Engineer's ticket instruction ("JVM/Robolectric through public seams
with an injected clock and observable file effects", "Reuse the existing retention pruner and
sync state seam — do not implement a second deletion path") plus the repo's 02/03 precedent.

## Seam 1 — `RetentionPruner.pruneNow(Settings, SyncStateStore)` (new public entry, one delete path)

- Public interface: the existing pruner gains an on-demand entry that returns the number of parts
  whose audio was actually removed. Both `prune` (automatic/nightly) and `pruneNow` (manual button)
  delegate to ONE private routine — no second deletion path.
- Injected clock: `Clock` constructor argument (already present); tests use `Clock.fixed`.
- Observable effects: real `.opus` delete, companion `.json` stays and gains `audio_pruned: true`,
  `SyncStateStore.all()` read only, no state mutation.
- Catches: MANUAL_ONLY on-demand eligibility, configured-window eligibility in timed modes,
  idempotency, pending/failed/unsynced survival, future timestamps, metadata preservation.
- Misses: real filesystem semantics of an Android device, WorkManager dispatch, wall-clock waits,
  concurrency with an active recorder. No device/emulator claim.

## Seam 2 — `DashboardController.cleanUpNow()` (public behaviour seam)

- Public interface: the dashboard controller already owns screen gestures; it gains one method that
  loads `Settings` through the existing `SettingsRepository` seam, calls `pruneNow` on the injected
  pruner with the existing `SyncStateStore`, re-scans through the existing `FinalizedSessionScanner`,
  and reports a status through `DashboardUi.showStatus`.
- Injected: `RetentionPruner` (fixed clock) + `SettingsRepository` (in-memory) in tests; the Activity
  wires `Clock.systemUTC()` and `SharedPreferencesSettingsRepository`.
- Observable effects: controller returns the removed count; `DashboardUi` receives a status and a
  refreshed list; the on-disk flag reaches `badgeFor()` as "Audio pruned" through the existing scanner.
- Catches: the button actually uses the one pruner, refreshes in place, honest status, idempotency.
- Misses: pixel rendering, touch gestures, accessibility service behaviour.

## Seam 3 — `AuditDashboardActivity` button wiring (Robolectric framework observation, JVM only)

- Public interface: a labelled `Button` (`R.id.cleanup_now_button`) invokes the controller method;
  a `TextView` shows the resulting status. No private method or field is poked by tests.
- Catches: layout resource, label, click listener present, status visible on screen.
- Misses: real rendering, real touch input, real dialogs. `@Config(sdk = 34)` and
  `@ConscryptMode(OFF)` per host constraint.

## Deliberately NOT a seam

- `SyncStateStore.delete` / a second delete helper: the existing `all()` enumeration is enough and
  the SYNCED record must survive so the badge can report the pruned fact honestly.
- A new settings field for a manual age rule: not in this ticket's base (no ticket 01), and the
  existing `RetentionPolicy` already carries "the chosen rule". See build-summaries/12.md assumption.
