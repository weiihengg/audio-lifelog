# Ticket 03 — self code review (two axes, fresh parallel subagents)

Fixed point: base `a56d524` (ticket 02 tip); review target was the staged but uncommitted diff
`git diff --cached` on `ticket/v003-03-event-viewer` (14 staged files at review time).
Standards sources searched: no `CODING_STANDARDS.md`, `CONTRIBUTING.md`, `AGENTS.md` or
`GLOSSARY.md` exists anywhere in the worktree; the SOUL.md / specialist reference, EVALUATION.md
and the existing dashboard/settings activities were used as the documented baseline.

## Standards

0 hard violations; 6 judgement calls. Worst: Repeated Switches — `EventLogFormatter` switches on
`entry.eventType()` in `typeLabel`, `stateLabel` and `detailLabel`, with two further enum switches
in `reasonLabel`; one dispatch table or enum-owned labels would co-locate them.

Other findings: duplicated `valueOf`/try/catch shape in `reasonLabel` (fixed via one generic
`parse` helper); user-visible literals in Java while `strings.xml` is extended (kept: the formatter
is pure JVM and cannot resolve Android resources); inline retention conversion in the Activity
(judgement); Activity not backed by a pure-JVM controller (judgement — the pre-agreed formatter
seam makes a controller a shallow middle man); two near-identical row helpers (judgement);
duplicated export filename literal (fixed: status string now takes the constant as `%2$s`).

## Spec

4 findings. Fixed: timestamp labels truncated to whole seconds, making same-second events
indistinguishable in the viewer/export — `Instant.toString()` now keeps milliseconds, with a new
regression test (`timestampsKeepMillisecondPrecisionSoSubSecondOrderIsVisible`).

Not fixed here, routed to Head Engineer: User Story 4 asks for "mic errors", but ticket 03 is
forbidden to add producers or change the store format, and `EventType` has no mic-error kind. No
placeholder row was invented to pretend otherwise.

Process observations, not code defects: `03-qa.md` / `03-critique.md` are authored by the QA and
Critique roles after hand-off; the `onResume()` re-read and export status caption are small UX
additions beyond the literal acceptance list (live view refresh and user feedback).

## Outcome

Both axes were re-checked after the fixes: the event-log suites are green, and the full offline
verification command is BUILD SUCCESSFUL with 51 suites / 309 tests / 0 failures / 0 errors /
0 skipped. No blocking concern remains in either axis.
