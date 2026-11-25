# Self code-review — ticket 02 (fixed point 947f357)

Diff: `git diff 947f357` (worktree changes, 13+ files at review time). Two fresh parallel
sub-agents, one per axis. Findings are reported verbatim in substance; dispositions follow.

## Standards

1. HARD (documented): no `build-summaries/02.md` in the diff at review time — `specialists.md`
   requires the summary and the ticket-loop skill calls it a hard finding. DISPOSITION: accepted;
   written before commit, after the final verification run.
2. Duplicated Code / documented convention: `EventJsonLine`'s escape writer duplicated
   `MetadataJson.quote`; the ticket-loop skill prefers one shared JSON helper. FIXED: added
   `com.audio.lifelog.json.JsonText.quote`, used by both codecs; the private copies were deleted.
   Full suite re-run green after the change.
3. Speculative Generality: `Interruption`'s five values, `EventType.CHUNK_ROTATED`,
   `GuardReason.TRANSIT_DETECTED/WIFI_NOT_ALLOWED` have no current production caller.
   DISPOSITION: not removed. The ticket explicitly requires entries for guard reasons, focus/call
   interruptions and chunk rotations and says "provide the seam they will use"; the values ARE
   that seam. The production `forApp(Context)` factory is likewise required by "a production
   store and append path must exist in app/src/main".
4. Data Clumps: five `record*` methods pass the same tuple to the private `append`.
   DISPOSITION: `append` is private and the tuple is a single entry's field set; no public API
   clump. Not changed.
5. Primitive Obsession: `EventEntry.reason` is a String of enum labels and chunk detail is a
   composed string. DISPOSITION: one reason field must carry both `GuardReason` and
   `Interruption` labels in a stable JSON form; only the owner produces those labels, and the
   structured `eventType` plus typed enums at the API keep callers type-safe. Not changed.
6. Repeated Switches: the escape alphabet appears in the writer helper and the line reader.
   DISPOSITION: encode/decode symmetry requires both directions; the writer copy now lives in one
   shared helper. Not changed.
7. Edge case: unknown enum text in a persisted line threw during read and wedged all later
   appends. FIXED: `readEntries()` skips one malformed line; new test
   `anUnreadableLineDoesNotBlockLaterAppends` proves appends continue.

## Spec

(a) Missing/partial: viewer/export, export-format assertion and live domain injection are absent.
All three are covered by Conflict 1 / Conflict 2 in
`.scratch/audio-lifelog-v003/build-summaries/02-event-log-scope-decision.md`; the ticket brief was
implemented verbatim. (b) Scope creep: none material. One forward risk: the no-INTERNET manifest
assertion will fail when the self-updater ticket adds that permission; that ticket must update the
test to assert declaration plus runtime gating rather than delete it. (c) Implemented but wrong:
throttle baselines were in-memory only, and age pruning ran only on append. BOTH FIXED: throttle
state is seeded from the newest persisted guard/battery entries on construction (new test
`throttleAndBatteryBaseline_surviveAStoreRestart`), and `entries()` now applies the same bounds
before returning (new test `reads_applyTheAgeBoundEvenWhenNoEventIsAppended`).

Summary: Standards 1 hard (fixed) + 6 judgement (2 fixed, 4 dispositioned); Spec 0 unresolved
findings (3 spec lines intentionally excluded by recorded conflicts, 2 implementation defects
fixed). No blocking concern remains in the code.
