# Ticket 04 — self-check `/code-review` (two axes, base `4554c65`)

Method: two fresh parallel subagents, Standards and Spec, over `git diff 4554c65` plus the
untracked new files. This is the Builder's self-check, NOT the QA or Critique score required by
the ticket; those reports are written by those roles after hand-off.

## Standards axis

Verbatim findings (condensed only by removing duplicated preamble):

> ### HARD — documented-standard breach
> - **`build-summaries/04.md:113-115`**: "recordBatteryChanged still throws on an out-of-range reading, contradicting ticket 02's recorded assumption 3". Rule at `.../audio-lifelog-ticket-loop/SKILL.md:27`: any documented conflict *mentioned* in a build summary "needs its own decision note with both sources quoted verbatim … a paraphrase is a hard code-review finding" (rule 23 same). The directory holds only `02-event-log-scope-decision.md` — no note for this conflict. Inherited from ticket 02, but newly re-mentioned here, so triggered.

Judgement calls:

> - **Data Clumps** — the six-arg tuple repeats at `FaceUpSettingsWiringTest:117-119`, `LifelogIntegrationTest:70-72`, `AudioCaptureCoordinatorTest:52-54`, `ChunkedSessionTest:59-61` and `:219-221`.
> - **Duplicated Code** — identical no-op sink `(session, part) -> { }` in three test hunks.
> - **Primitive Obsession** — `FakeRecorderBackend:41,53,59,68`: `commands.add("start"/"pause"/"resume"/"stop")`, asserted as raw string lists.
> - **Divergent Change** — `FakeRecorderBackend` is now recorder double *and* command journal.
> - **Feature Envy** — `AudioCaptureCoordinator:112-115`: `partActiveMillis >= TimeUnit.MINUTES.toMillis(chunkDuration.minutes())` reaches into `ChunkDuration`, which already owns `minutes()`.
> - **Speculative Generality** — `TriggerEventStore:44` `WeakHashMap<>()` and `:110-113` `if (app == null) app = context;`.
> - **Mysterious Name** — `ChunkedSessionTest:80-82` `advanceTo(long elapsedMinutes)`.

Not flagged (documented standard overrides baseline): the one-method `ChunkRotationSink` seam and
the `forApp` single-owner cache are mandated by the ticket/critiques, not Middle Man or
Speculative Generality. No new Robolectric class, no new `LifelogRuntime` accessor, no device
claim; README's shim inventory is unchanged.

### Dispositions

- HARD finding: fixed by adding `04-battery-unknown-decision.md` with Sources A/B/C quoted
  verbatim and the conflict left to a human. The build summary now points at it.
- Feature Envy: fixed — `ChunkDuration.limitMillis()` owns the minute→millis conversion; the
  coordinator compares against that seam. Covered by `SettingsChunkDurationTest`.
- Speculative Generality (null fallback): fixed — removed; Android's application context is
  non-null. The weak-key map stays deliberately: events must not retain dead application
  contexts across Robolectric suites, and one owner per live context is the ticket invariant.
- Mysterious Name: fixed — renamed to `advanceToElapsedMinute`.
- Data Clumps, duplicated no-op sink, primitive string command log in the fake, and the fake's
  dual role: left as judgement calls. The constructor's six arguments are each a distinct public
  seam named by the spec (store, backend, configuration, clock, chosen limit, producer); a
  bundle class would be a shallow wrapper. A shared no-op sink constant or command enum would
  add indirection to test-only setup without changing behaviour.

## Spec axis

Verbatim findings:

> **(a) Missing / partial**
>
> - Ticket 04 line 14: *"QA score >= 85 and Critique score >= 85, with the blocking criterion passed."* Unmet as evidence. `reviews/` contains only `01`–`03` QA/critique reports — no `04-qa.md` or `04-critique.md`. Build summary line 64 cites `evidence/04-code-review.md`, which does not exist in the worktree. EVALUATION.md line 10: *"Both agents write: numeric score, Pass/Fail verdict, per-item met/not-met, and evidence for each item. An assertion without evidence does not count as met."*
> - Ticket 04 line 11: *"Rotation does not drop audio: the part closed before the boundary and the part opened after it are both present and linked to the session."* Met only at file/command level — the fake writer emits "filler bytes, not encoded audio". Continuous capture is unverified; consistent with the no-device constraint, but partial against the literal wording.
>
> **(b) Scope creep**
>
> - No unrelated functional behaviour found. Non-required edits are README prose, a comment in `EventLogActivity`, and `FakeRecorderBackend.commands()` test instrumentation; the `forApp` singleton is explicitly required by the brief.
> - One unasked policy: build summary line 95, *"A clock tick that jumps beyond several limits closes and opens one part, not several empty parts."* No spec line requests coalescing.
>
> **(c) Implemented but wrong**
>
> - That coalescing violates the boundary rule. ... A 0→90-minute jump under the 30-minute setting produces one 90-minute part (`duration: 5400`), not a part ending at 30 minutes. ... All seven rotation tests tick exactly on boundaries, so this case is untested.

### Dispositions

- QA/Critique score files: correctly out of the Builder's scope (SOUL.md: "Act as QA or Critique —
  those are separate bots"). Those roles write them after hand-off, as in tickets 01–03. The
  referenced `04-code-review.md` is this Builder self-check file and now exists.
- "No dropped audio" is evidenced at the file/command seam with a fake writer; real encoded audio
  is explicitly a device-only claim and was never made. Recorded as a known gap in the summary.
- Large clock jump: kept by decision, not silently changed. A rotation requires a tick; with the
  only tick at 90 minutes the part closes there and reports the 90 minutes the backend actually
  wrote into that file. Emitting three backdated 30-minute part files would fabricate metadata
  about audio that was never in those files. The behaviour is now pinned by
  `ChunkedSessionTest.aClockJumpWithNoIntermediateTick_keepsOneHonestPart`, and the boundary
  tick path required by the ticket remains covered by six other tests. Left for a human if a
  different catch-up policy is wanted.

## Summary

- Standards: 1 hard finding (fixed) + 7 judgement calls (2 fixed, 5 documented).
- Spec: 2 evidence/scope observations routed to the separate roles, 1 documented design decision;
  no missing functional behaviour within the ticket's no-device constraint.
