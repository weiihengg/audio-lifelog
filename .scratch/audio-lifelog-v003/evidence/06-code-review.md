# Ticket 06 — Builder self-check, two-axis code review

Fixed point: task 5's tip `4719708`. Diff command: `git diff 4719708` (working tree; no commits
since the base) plus the five untracked new files listed in `06.md`. Two fresh sub-agents ran in
parallel with no visibility into each other's context.

## Standards (verbatim report)

> HARD — 06.md:27-28: "Critique 05 C3's open question ... was resolved by reusing the one debounce
> window". C3 is a documented source conflict (05.md:145 kept it as a flagged human assumption);
> no verbatim dual-source decision note exists. A paraphrased resolution silently reconciles it.
>
> JUDGEMENT — LifelogForegroundService registerCall/unregisterCall: Duplicated Code + Middle Man:
> the null-guard-then-call pair mirrors registerFocus/unregisterFocus; the pair
> `unregisterFocus(); unregisterCall();` recurs in three hunks. 05 disposition 7 fixed this exact
> shape.
>
> JUDGEMENT — ServiceLifecycleIntegrationTest callEventCount/lastCallReason: Duplicated Code:
> both helpers repeat the identical INTERRUPTION + CALL_STARTED/CALL_ENDED filter.
>
> JUDGEMENT — CallStateManager static block + AndroidCallStateListener.map: Repeated Switches /
> Duplicated Code: two EnumMaps over the same CallState key plus the map(int) switch are parallel
> cascades of one domain concept; 05 disposition 5 collapsed the focus cascade into one map.
>
> JUDGEMENT — CallStateManager handle details string: Primitive Obsession: the typed FocusOutcome
> is encoded as free text; build-summary assumption 3 concedes it.
>
> JUDGEMENT — CallStateManager constructor/handle vs AudioFocusManager: Duplicated Code / Data
> Clumps: constructor and stamp-dispatch-record body duplicate the focus manager; only translation
> and dedup differ.

## Spec (verbatim report)

> (a) Missing/partial: "Call state changes are observed through the platform's normal call-state
> source and translated into the same pause/resume/finalize inputs as focus events." Observer uses
> TelephonyCallback.CallStateListener, but READ_PHONE_STATE is neither declared nor requested;
> register() swallows SecurityException. On a real device the platform delivers no call callbacks,
> so the core requirement is inert outside JVM/Robolectric injection. 06-permission-decision.md
> concedes "the telephony half is inert there." This also sidesteps spec Further Notes:
> "Permissions remain strictly just-in-time: ..." The feature is wired, not delivered.
>
> (a) Missing/partial: "QA score >= 85 and Critique score >= 85, with the blocking criterion
> passed." 06.md Known gap 4 defers both scores to roles after hand-off. The ticket's final
> acceptance criterion has no evidence at hand-off.
>
> (b) Scope creep: "Build only what the ticket defines. No scope creep." None found. No
> boot/service-restore, viewer, or Wi-Fi auto-arm changes; the three new call classes live in
> app/src/main and reuse the existing runtime, store, timer and focus inputs. README edits are
> documentation only.
>
> (c) Implemented but wrong: "As a user receiving a phone call ... pause cleanly when the call
> starts and resume automatically when the call ends (if within my debounce window) ..."
> CallStateManager.callActive de-duplicates only call-side callbacks; it never gates the focus
> path. A focus GAIN during an active call still reaches dispatchFocus and resumes capture
> mid-call (assumption 2 in 06.md), after which CALL_ENDED records outcome NONE. Capture can
> therefore continue during the call. Critique 05 C3 raised this; no call-caused vs
> focus-caused suspension distinction was added.

## Dispositions

1. **C3 paraphrase (HARD, fixed).** Added `06-long-call-decision.md` quoting the ticket, spec,
   C3 recommendation and 05 assumption 2 verbatim; summary and decision note point to it.
2. **Observer teardown duplication (judgement, fixed).** Extracted one `unregisterObservers()`
   used by disarm, failed foreground start and onDestroy; each adapter still owns its own state.
3. **Test helper duplication (judgement, fixed).** One `callEntries()` filter feeds both the count
   and last-reason helpers.
4. **Two EnumMaps + platform switch (judgement, accepted).** The maps have different value types
   (input event vs event-store kind), and `map(int)` is the platform boundary required by the
   seam agreement; one combined map cannot type both without a speculative wrapper type.
5. **Outcome in details text (judgement, accepted).** The store schema has one free-text `details`
   field; adding a typed outcome column would change ticket 02's store and the viewer, outside 06.
6. **Focus/call manager shape duplication (judgement, accepted).** Abstracting the two four-seam
   managers would refactor ticket 05's production path; the brief asks for the smallest call seam,
   and the duplicated shape contains no decision logic.
7. **Permission gap (spec a, documented human decision).** Already quoted verbatim in
   `06-permission-decision.md`; no permission declaration, request or prompt was added because the
   spec's just-in-time list is explicit and no ticket authorises a new flow. Not silently reconciled.
8. **QA/Critique scores (spec a, separate roles).** Evidence is supplied; those bots score after
   hand-off, as in every prior ticket.
9. **Focus GAIN during an active call (spec c, flagged, not changed).** The ticket asks that call
   and focus events arriving together not produce duplicate commands (pinned by
   `interleavedFocusAndCallEvents_produceOnePauseResumeAndFinalization`) and that a call resume
   when it ends; it does not define a contradictory focus GAIN while a call is still up. Adding a
   call-caused suspension dimension would be a new pause/resume rule, which the brief forbids.
   Recorded as assumption 2 in `06.md` for a human decision.

Final gate after all fixes: BUILD SUCCESSFUL, 54 suites, 339 tests, 0 failures/errors/skips,
APK 237,035 bytes. Counts read from JUnit `TEST-*.xml` headers, not Gradle console output.
