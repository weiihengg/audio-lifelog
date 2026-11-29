# Self code review — AUD-003-12 (two axes, fresh contexts)

Fixed point: `3c23ab6`. Diff command used by both agents: `git diff 3c23ab6`
(working tree, change was uncommitted at review time). Both sub-agents ran in parallel with
fresh contexts. Both reports are reproduced below, then dispositions applied before the final run.

## Standards

Findings as reported (all judgement calls — no hard documented-standard violations):

1. `RetentionPruner.apply` — **Primitive Obsession**: a `boolean onDemand` stood in for the pass
   kind; ADR 0005's consequence warns against adding a third boolean entry. **Disposition: FIXED** —
   replaced with `private enum Pass { AUTOMATIC, ON_DEMAND }`.
2. `AuditDashboardActivity.createRetentionPruner` vs `NightlyOffloadWorker` — **Shotgun Surgery /
   second composition root**: two production `new RetentionPruner(Clock.systemUTC(), store)` sites.
   **Disposition: ACCEPTED and flagged for a human** — both sites share the one private delete
   routine in `RetentionPruner`; a central DI owner does not exist in this Java/Android codebase and
   introducing one would rework the offload worker (out of ticket scope).
3. `createSettingsRepository()` — **Speculative Generality**: an override hook no test used.
   **Disposition: FIXED** — removed; the Activity constructs `SharedPreferencesSettingsRepository`
   directly. The fixed-clock `createRetentionPruner` hook IS overridden by the Robolectric test.
4. Two test `TestActivity` / `CleanupTestActivity` classes each overrode `createSyncNowCommand`.
   **Disposition: FIXED** — `CleanupTestActivity extends TestActivity`; the one remaining override
   is in `TestActivity`.
5. `DashboardController` Javadoc omitted cleanup while the class gained the responsibility.
   **Disposition: FIXED** — Javadoc now names cleanup and the one-pruner delegation.

Summary from the agent: XML mirrors the existing plain Button with no colours or animation; all new
tests are JVM/Robolectric with injected clocks and real file effects; ADR 0006 decision 5's
`MANUAL_ONLY` no-op remains intact in the automatic pass.

## Spec

Findings as reported:

1. **Medium** (ticket line 12, "screen shows that state honestly"): the part was deleted before
   the companion rewrite; an `IOException` escaped `DashboardController.cleanUpNow()`, leaving no
   refresh and no status. **Disposition: FIXED** — `MetadataJson.markAudioPruned(json)` is now
   computed in the same guarded read block as identity/age, BEFORE any deletion, so a malformed
   companion is skipped with the audio intact (new test
   `onDemandMalformedCompanion_isSkippedBeforeAnyAudioDeletion`). The controller additionally
   catches the two documented abort paths (`UncheckedIOException`, `IllegalStateException`),
   refreshes and shows "Cleanup incomplete — a companion could not be updated; the marker will be
   repaired on the next pass".
2. **Medium** (same line): stale selection could offer playback of deleted audio.
   **Disposition: FIXED** — selection is cleared on every cleanup tap; `playSelected()` now reports
   "Select a recorded session first" rather than opening a removed file.
3. **Low**: `prune()` void→int and `cleanUpNow()` returning a count were not requested.
   **Disposition: ACCEPTED** — the count is the observable seam for "one tap removes only N parts" and
   drives the honest on-screen status; adding a return value is source-compatible with all existing
   callers (`NightlyOffloadRun`, `NightlyOffloadWorker`).
4. **Low**: the button is always inflated; nothing ties visibility to Manual Only and the label is
   identical in timed modes. **Disposition: ACCEPTED** — the spec says "when retention is configured
   to `Manual Only` (or on demand)", which the always-available button satisfies; a mode-dependent
   label/visibility was not requested and would add a second state to the screen.
5. **Low**: threshold-0 `MANUAL_ONLY` eligibility is defensible but needs a human confirmation.
   **Disposition: ACCEPTED and flagged** — recorded as assumption 1 in build-summaries/12.md.

Summary from the agent: core criteria covered (SYNCED-only per-part pruning, pending/failed/unsynced
protection, pruned marker, idempotency with injected clock and observable file effects); no QA or
Critique scores assigned (those belong to the separate scoring roles).

## Post-review verification

The exact ticket command was re-run after dispositions: BUILD SUCCESSFUL, 56 suites / 379 tests /
0 failures / 0 errors / 0 skipped, APK 6,032,827 bytes.
