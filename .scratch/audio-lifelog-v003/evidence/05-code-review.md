# Ticket 05 — Builder self-check, two-axis code review

Fixed point: task 4's tip `da7221b`. Diff command: `git diff da7221b` (working tree; no commits
since the base). Two fresh sub-agents ran in parallel on 2026-11-25.

## Standards (verbatim report)

> HARD VIOLATIONS (documented standards): none confirmed. Passes: the only new public
> LifelogRuntime entry point, dispatchFocus, is synchronized (SKILL:22); no new Robolectric
> class/@ConscryptMode annotation, so the README shim inventory is correctly untouched
> (SKILL:21); the telephony/restart scope conflict has a verbatim dual-source note in
> 05-scope-decision.md (SKILL:23/27); build summary states exact counts (53 suites/327 tests —
> verified against TEST-*.xml headers), APK bytes, files+why, flagged assumptions and known gaps
> (SOUL:42, brief).
>
> CONDITIONAL HARD: Critique C4 is only paraphrased in 05.md:28, README:218 and
> 05-seams-agreed.md:40 ("C4 concern 4 suggested a RotationPolicy hook"). If C4 counts as a
> documented source conflict, SKILL:27 ("a paraphrase is a hard code-review finding") requires a
> dedicated note quoting both sources verbatim.
>
> JUDGEMENT STANDARD BREACH: README item 4 inventories read-only observation accessors
> ("Remove these accessors when..."). New isAudioFocusListenerRegistered() in
> LifelogForegroundService is such an accessor but is not added to that inventory — doc staleness.
>
> BASELINE SMELLS (all judgement):
> - Speculative Generality: AndroidAudioFocusListener.register() is public boolean ("returns
>   whether the OS granted it") but its sole caller is `focusListener.register();` in
>   LifelogForegroundService.onStartCommand, which discards the value.
> - Repeated Switches: AudioFocusEvent is switched twice — DebounceStateMachine.onAudioFocus
>   (LOSS_TRANSIENT/LOSS/GAIN) and AudioFocusManager.interruptionOf
>   (GAIN/LOSS_TRANSIENT/LOSS). One shared map would remove the second cascade.
> - Middle Man: LifelogForegroundService.dispatchFocusEvent(...) is only `return
>   runtime.dispatchFocus(event, nowSeconds);`. Justified by late binding to a re-buildable
>   runtime, but a pure delegate.
> - Duplicated Code: the null-guard-then-call shape repeats in onStartCommand, unregisterFocus()
>   and onDestroy.

## Spec (verbatim report)

> (a) Missing / partial vs spec
> - "`AudioFocusManager` requests `AUDIOFOCUS_GAIN` / listens for focus loss and
>   `TelephonyCallback` / `PhoneStateListener`:" (Build_v0.0.3, Implementation Decision 2). Only
>   the AudioManager focus half is wired; no telephony/call-state listener exists. User Story 2
>   ("receiving a phone call ... pause cleanly when the call starts") is covered only when the OS
>   emits a focus loss. The brief assigns telephony to 06 and the worktree records a human
>   decision, so this is a documented scope conflict, not an accident.
> - "Assert part rotation at 30/60 min without losing `session_id`, pause on transient focus loss,
>   resume on focus gain, finalize on debounce expiry, and armed-state restoration across service
>   restart." (Testing Decision 1). No service-restart assertion was added, and the expiry test is
>   `focusGainAfterTheWindow...`, i.e. a late GAIN arrives. Nothing covers "If focus does not
>   return in time, the session finishes cleanly rather than hanging." (ticket 05) with focus never
>   returning.
> - "QA score >= 85 and Critique score >= 85, with the blocking criterion passed." (ticket 05).
>   Build summary says both scores are pending after hand-off; no ticket-05 score evidence exists
>   yet.
>
> (b) Scope creep
> - "A transient focus loss pauses capture and records an interruption event with its timestamp."
>   (ticket 05). The diff also records GAIN and NONE interruptions for idle/disarmed focus changes
>   (assumption 4), more events than the asked-for loss interruption.
> - "On `LOSS_TRANSIENT` (e.g., incoming call): triggers `SUSPENDED` (pauses recorder)."
>   (Implementation Decision 2). `LOSS` is routed to the same resumable pause
>   (`case LOSS: suspendRecording(recording, true)`), inventing a permanent-loss policy the spec
>   never states.
>
> (c) Implemented but wrong
> - "Focus regained before the debounce window expires resumes the same session and part without a
>   duplicate start." (ticket 05). In production the domain clock is elapsed-realtime since
>   service start (`PostureSensorSampler.nowSeconds()` feeding `TimerTick`), but the focus manager
>   uses `new SystemEventClock()` = `System.currentTimeMillis()/1000`. `dispatchFocus` injects
>   that epoch value via `TimerTick.at(nowSeconds)`; `DebounceStateMachine` keeps
>   `Math.max(nowSeconds, tick)`, so the first focus event jumps domain time ~1.7e9 seconds:
>   `recordedSeconds` in metadata is inflated and later sensor ticks cannot expire the
>   suspension, undermining "If focus does not return in time, the session finishes cleanly rather
>   than hanging." JVM tests pass only because their injected clock uses one epoch base for both
>   sensors and focus.

## Dispositions

1. **Clock mismatch (real bug, fixed).** `AudioFocusManager` now takes two explicit time seams:
   `EventClock` for the UTC event stamp and a `LongSupplier` for domain seconds. The service passes
   `sampler::nowSeconds` (the same elapsed-realtime base as ordinary `TimerTick`s); tests inject a
   controlled clock. New regression `domainSecondsComeFromTheTickBaseNotTheWallClock` asserts
   honest metadata duration; mutation 4 (restoring the wall-clock seconds) fails exactly that test.
2. **C4 paraphrase (conditional hard, fixed).** Added
   `build-summaries/05-rotation-hook-decision.md` with both sources quoted verbatim; README and
   build summary point to it.
3. **README observation accessor (fixed).** Item 4 now lists
   `isAudioFocusListenerRegistered()`.
4. **Unused `boolean register()` (fixed).** Now `void`; grant state remains observable through the
   documented accessor used by the Robolectric registration test.
5. **Repeated switch (fixed).** One `EnumMap<AudioFocusEvent, Interruption>` in the manager;
   the domain switch remains the only behavioural cascade.
6. **Middle Man (accepted, documented).** The delegate resolves the current runtime on each
   callback because re-arm rebuilds it; the reason is in the method Javadoc.
7. **Duplicated null guard (fixed).** Added `registerFocus()` beside `unregisterFocus()`.
8. **Telephony/restart (documented scope conflict).** Left to 06/07/08; verbatim note in
   `05-scope-decision.md`. No silent reconciliation.
9. **No-GAIN expiry (fixed).** Added `debounceExpiryWithoutAnyGain_finalizesOnceAndStaysFinalized`
   to cover the ticket's "focus does not return in time" case.
10. **Recording GAIN/NONE events (retained, disposition).** The spec asks the log to capture
    "audio focus/call interruptions"; one entry per focus change with its outcome is a
    diagnostics choice, recorded as assumption 3 in the build summary.
11. **Permanent LOSS (retained as flagged assumption).** Neither source defines it; the ticket
    asks all three inputs to use the existing pause/resume/finalize logic. Flagged for a human,
    not silently reconciled.
12. **QA/Critique scores (separate roles).** This build supplies evidence only; scoring files
    belong to those bots after hand-off.

Final gate after all fixes: BUILD SUCCESSFUL, 53 suites, 329 tests, 0 failures/errors/skips;
APK 231,559 bytes. Counts read from JUnit `TEST-*.xml` headers, not Gradle console output.
