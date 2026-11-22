# [AUD-001-08] In-app audit dashboard

> Builder self-check only. No device/emulator and no git remote on this host: no PR was opened.
> Target after merge: `integration/v0.0.1` (never `main`). Source: `ticket/08-audit-dashboard`.
> QA/Critique scores are not asserted here; the flow's QA and Critique agents score separately.

## Summary

A dashboard package owns the full feature: scan finalized artifacts → render rows → play/seek →
confirm-delete. Timestamp, duration and size come from real part files and their companion JSON;
decoder selection uses `RecordingStore.codecOf(File)` and never the `.opus` suffix.

```text
filesDir/lifelog_recordings/*.opus + *.json
   -> FinalizedSessionScanner -> FinalizedSession (timestamp, duration, size, codec)
   -> DashboardController -> DashboardUi (Activity) -> row / empty state / confirmation dialog
                         -> AuditPlayer -> MediaPlayerControl -> MediaPlayer.seekTo
                         -> SessionDeleter -> part + JSON removed after confirmation
```

## Verification actually run

- `./gradlew clean testDebugUnitTest assembleDebug` — BUILD SUCCESSFUL. APK produced.
  23 suites / 107 tests, 0 failures, 0 errors (85 pre-existing tests unchanged, 22 new).
  Counts taken from the JUnit XML headers in `app/build/test-results/testDebugUnitTest`.
- New suites: `FinalizedSessionScannerTest` (4), `AuditPlayerTest` (5),
  `AndroidMediaPlayerControlTest` (1), `DashboardControllerTest` (5),
  `SessionDeleterTest` (2), `AuditDashboardActivityTest` (5).
- Mutation checks: replacing `metadata.delete()` with a no-op failed four delete tests;
  hard-coding `RecordingCodec.OPUS_OGG` in the scanner failed the AAC-fallback codec test.
  Both mutations were restored and the full suite re-run green.
- Self code-review: Standards axis had no blocking findings; two stale README shim inventories
  and six non-blocking smells were reported, all cheap ones fixed (see README). Spec axis had
  one blocking concern — no JVM observation showed a scrub changing position — addressed by
  making `AuditPlayer.seekTo` return the applied position and asserting the observed position and
  the SeekBar progress move in the fake and Robolectric suites. The literal emulator evidence
  remains device-only and is recorded below, not fabricated.

## Acceptance criteria — evidence and gaps

- List shows every finalized session with timestamp, duration, size `[blocking]`.
  JVM/Robolectric evidence: `FinalizedSessionScannerTest.scan_listsEveryFinalizedPartWithTimestampDurationAndSize`
  reads real files and asserts `2026-11-22T13:45:06Z`, `3600 s`, `4096 B` (byte length from disk);
  `AuditDashboardActivityTest.finalizedPart_rowShowsTimestampDurationAndSize` asserts those values
  in a real inflated row. Un-finalized parts and the empty store are covered by two more tests.
  Gap: literal dashboard inspection against a device filesystem, and screen rendering.
- Playback supports scrubbing `[blocking]`.
  JVM evidence: `AuditPlayerTest.seekTo_changesPositionAndClampsToDuration` observes position
  0 → 60 000 through the public player seam with clamping; `AndroidMediaPlayerControlTest.realMediaPlayerThroughShadow_preparesFromPathAndSeeks`
  observes a real `MediaPlayer.seekTo(60_000)` as `ShadowMediaPlayer.getPendingSeek() == 60_000`;
  `AuditDashboardActivityTest.selectingRowAndScrubbing_updatesTheOnScreenPosition` observes the
  public scrub seam move SeekBar progress to 30 000 ms and the label to `30 s`.
  Gap (blocking for literal QA): no emulator interaction, no real decoded playback, no touch
  gesture and no visible seek position change on a device. This criterion is NOT claimed passed.
- Delete removes audio and JSON after confirmation.
  `DashboardControllerTest.requestDelete_doesNotTouchFilesUntilConfirmed` proves nothing is
  deleted before confirmation; `SessionDeleterTest.delete_removesBothThePartAndItsCompanionJson`
  and `AuditDashboardActivityTest.deleteAfterConfirmation_removesAudioAndJsonAndShowsEmptyState`
  prove both files disappear after the positive dialog button; the negative button keeps them.
  `delete_rejectsAPartOutsideTheAppPrivateDirectory` protects the storage hard gate.
- Empty state renders when no sessions exist.
  `FinalizedSessionScannerTest.scan_emptyStoreReturnsEmptyListForTheEmptyState` and
  `AuditDashboardActivityTest.freshInstall_showsEmptyStateAndNoRows` assert the empty string and
  zero rows on a fresh store. Screen pixels remain device-only.

## Known gaps

1. Blocking scrubbing evidence is device-only (see above). Device path: install APK, open Audit
   recordings, tap a row, Play, drag SeekBar, check position label / `dumpsys media_session`.
2. Real `MediaPlayer` decoding of Ogg-Opus or AAC-LC fallback is not observed; Robolectric's
   shadow decodes nothing and supplies the duration/position.
3. v0.0.1 writes per-part metadata only, so a rolled session is shown as one row per part with
   that part's own duration and size. No session aggregate exists to display a total.
4. Ticket 08 remains `approved-provisionally` (canonical state-model confirmation outstanding).
   The human explicitly invoked Task 8 in tonight's flow; the settled model from tickets 02/04
   was used unchanged. This ticket does not touch the state model.
5. `@ConscryptMode(OFF)`, the host-only MediaRecorder shadow and `QEMU_LD_PREFIX` remain in force;
   README records when to remove each. `AndroidMediaPlayerControl.mediaPlayer()` is a read-only
   test handle, also documented with a removal criterion.
6. QA/Critique have not scored this ticket; no numeric verdict is claimed by the Builder.

## Files touched

New production: `dashboard/{FinalizedSession,FinalizedSessionScanner,SessionDeleter,MediaPlayerControl,
AndroidMediaPlayerControl,AuditPlayer,DashboardUi,DashboardController,AuditDashboardActivity}.java`,
`res/layout/activity_dashboard.xml`, `res/layout/session_row.xml`.
Modified: `AndroidManifest.xml`, `MainActivity.java` (entry button only), `res/layout/activity_main.xml`,
`res/values/strings.xml`, `README.md`. New tests under `src/test/java/com/audio/lifelog/dashboard/`.
No ticket 01-07 or 09-10 production/test file was changed.

## Merge danger

Two-way for the build: one new package plus one Activity entry point. Downstream-bounded for the
codec contract: tickets 09/10 and any future playback path must likewise use `codecOf` or probe
bytes, never the `.opus` extension.
