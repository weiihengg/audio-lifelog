# Ticket 07 — two-axis Builder self-check (against f6d9437)

Two fresh subagents reviewed `git diff f6d9437...HEAD` (commit `54801e3`) in parallel, one per axis.
Both reports are recorded here verbatim in substance; dispositions follow each axis.

## Standards

No hard documented-standard breach found. SOUL.md/specialists.md rules (readable, edge cases
handled, one thing, no dead code/TODO, follow conventions) are met; the ticket-loop skill's
verbatim-conflict note exists (`07-call-state-carry-over.md` quotes sources A/B/C); no new
Robolectric class or `@ConscryptMode`, so the README shim inventory stays correct; no new
`LifelogRuntime` read accessor needing the README list update.

Judgement findings (all baseline smells, not hard violations):

1. `ArmedStateRestorer.restore()` had three near-identical veto branches differing only in reason
   text → extract one `stayedDisarmed(String reason)` helper.
2. The mandatory-permission set was encoded twice: `PermissionChecks.hasRecordAudio/hasPostNotifications`
   in the service versus literal `"RECORD_AUDIO"`/`"POST_NOTIFICATIONS"` in the restorer. A third
   grant would need scattered edits.
3. Tests asserted on human-readable prose (`contains("stored state disarmed")`, etc.) and filtered
   events by a prose marker; a wording edit would silently change what is counted.
4. `revokedPermissions()` read like a collection but returned a joined message fragment; the
   `BooleanSupplier rearm` boolean was really a success flag.

Dispositions: **all four fixed.** (1) `stayedDisarmed(String)` now owns the veto shape. (2) The
restorer uses the platform constants `Manifest.permission.RECORD_AUDIO` / `POST_NOTIFICATIONS`,
so the names are no longer re-spelled; the read-only `Permissions` probe stays because the restorer
must remain JVM-testable without a `Context`. (3) Tests filter on the public
`ArmedStateRestorer.EVENT_MARKER` constant and assert structured state/reason fields plus the
platform permission names. (4) The method is now `revokedPermissionNames()` returning a `List`;
`BooleanSupplier` became the tri-state `Rearm` seam, which also carries the real decision.

## Spec

1. **missing_or_partial (medium)** — ticket line 14 asks for QA >= 85 and Critique >= 85 with the
   blocking criterion passed; no score file is in the diff and the summary called it pending.
2. **scope_creep (low)** — the diff stops a non-restored service (`stopSelf()` / `START_NOT_STICKY`);
   no spec line asks the service to stop.
3. **implemented_but_wrong (medium)** — a repeated restart callback on an already-armed instance
   still recorded a second `DISARMED -> IDLE` restore event although no transition occurred; the
   exactly-once test checked listeners/notice but not events after the repeat.
4. **implemented_but_wrong (medium)** — if the stored flag is flipped disarmed on an already-armed
   instance, `restore()` returned STAYED_DISARMED but the runtime stayed IDLE with listeners and
   notice registered. The out-of-band test used a fresh instance, so this was untested.

Dispositions:
1. Deferred by design: the Senior Coder profile states QA and Critique are separate bots and the
   builder supplies evidence, not their score files. The build summary's known gap says so.
2. Accepted with rationale, not expanded: the pre-existing "do not arm → stopSelf" paths in this
   service include both permission-denied branches and the DISARM intent. Stopping a restart that
   cannot arm is the same policy, not a new lifecycle feature; the durable flag is untouched, so a
   later explicit ARM still works. No sticky restart is requested by a disarmed app.
3. **Fixed.** `RearmResult.ALREADY_ARMED` makes the repeated callback inert: no state sink call, no
   event. The Robolectric exactly-once test now asserts one restore entry after the repeat, and a
   new pure-JVM test (`alreadyArmedCallback_recordsNoInventedTransition`) asserts zero entries.
4. **Fixed.** `restoreAfterRestart()` now finalizes an open session and unregisters observers when
   the outcome is STAYED_DISARMED, so a live instance whose flag was flipped out of band becomes
   DISARMED. A new Robolectric test (`flagFlippedDisarmedOnALiveArmedService_restoreDisarmsItToo`)
   asserts state, all three observers and the disarmed notice.

## Summary

Standards: 4 judgement findings, 0 hard — all 4 fixed. Spec: 4 findings (1 deferred by role
boundary, 1 accepted with rationale, 2 fixed). Worst issue in each axis was the same root cause:
the restore seam collapsed "armed now" and "just transitioned to armed" into one boolean; the
tri-state `Rearm` seam removed it.
