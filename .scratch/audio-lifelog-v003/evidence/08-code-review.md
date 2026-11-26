# Ticket 08 — two-axis Builder self-check (against 8848d79)

Two fresh subagents reviewed `git diff 8848d79...HEAD` (commit `ec882fb`) in parallel, one per axis.
Their findings are recorded below with dispositions; fixes were made in a follow-up commit and the
full gate was re-run after them.

## Standards

**Hard:** no `08.md` build summary existed at review time (SOUL.md requires the `<NN>.md` summary
to state what was built, files changed/why, assumptions and known limitations; the ticket-loop skill
calls a missing summary a hard finding). **Fixed** — `build-summaries/08.md` written.

Judgement findings:

1. `08-boot-fgs-platform-decision.md` Source C quoted a search-result snippet rather than the
   fetched primary page. **Fixed** — the primary Android 15 page was fetched and the paragraph,
   `microphone` bullet and exception sentence are now quoted verbatim from it.
2. `BootAndRestartReceiver` caught any `IllegalStateException`, which could disguise a service-start
   bug as a platform refusal. **Fixed** — narrowed to `SecurityException |
   ForegroundServiceStartNotAllowedException`; an unrelated `IllegalStateException` now surfaces.
   A Robolectric test injects a `ContextWrapper` whose `startForegroundService` throws and asserts
   `RearmResult.REFUSED`.
3. `BootRestoreCoordinatorTest.withMarker` and `ServiceLifecycleIntegrationTest.entriesWith`
   duplicate a marker-filter loop. **Accepted** — the two suites deliberately stay independent
   (pure JVM vs Robolectric); a shared test helper would couple them for a 6-line loop.
4. `BOOT_MARKER + ": " + detail` and `marker + ": " + reason` repeat a formatting shape.
   **Accepted** — the entries have different semantics (observation vs restore outcome) and the
   event `details` field is ticket 02's free-text contract.
5. The same four collaborators travel through both constructors (Data Clump). **Accepted** — it is
   the pre-agreed public seam; bundling would add a type with no second caller.
6. Marker strings act as an origin type (Primitive Obsession). **Accepted** — a typed event kind
   would be a schema change to ticket 02's store, which Critique 07 concern 2 explicitly forbids.
7. `LifecyclePermissions` only forwards two calls (Middle Man). **Accepted** — it is the named
   read-only seam shared by the service and the receiver, replacing the duplicated anonymous class
   flagged in Critique 07 concern 1; neither caller can request a grant through it.
8. `BootReceiverManifestTest.bootReceivers` re-iterated the `NodeList`. **Fixed** — one pass now
   both selects the receiver and counts declarations.

## Spec

1. **missing (high)** — ticket line 14 asks for QA >= 85 and Critique >= 85 plus a build summary;
   no score files and no `08.md` were in the diff. **Disposition:** score files belong to the
   separate QA/Critique roles (SOUL.md role boundary); the build summary is now written and the
   known gap states that scoring is post-hand-off.
2. **incorrect (high)** — the app targets API 34 (spec line 138) and Android forbids a
   `BOOT_COMPLETED` receiver from launching a `microphone` FGS, so on the target platform the
   specified restore becomes a logged refusal; no workaround was implemented and no test injected
   the throwing-Context path. **Disposition:** accepted and flagged, not silently reconciled. The
   ticket forbids new permissions and later-ticket behaviour; the conflict and both primary-source
   quotes are in `08-boot-fgs-platform-decision.md`, and the refusal path now has a Robolectric
   test. This is a human/platform decision, not a builder choice.
3. **incorrect (low)** — the boot observation is written as a `DISARMED -> DISARMED`
   `STATE_TRANSITION` even when the restore succeeds to IDLE. **Disposition:** accepted with
   rationale — ticket 02 defines no boot event kind, Critique 07 concern 2 says to mirror the
   existing `STATE_TRANSITION` free-text shape rather than invent a second kind, and task 07
   already records a stayed-disarmed outcome the same way.
4. **scope_creep (medium)** — the packaging test asserted no `INTERNET` permission, which later
   updater tickets need. **Fixed** — that assertion was removed; only the agreed
   `READ_PHONE_STATE` check remains.

## Summary

Standards: 1 hard + 8 judgement; the hard finding and 3 of 8 judgements were fixed. Spec: 4 findings
(1 deferred by role boundary, 1 flagged as a human/platform decision with a new refusal test, 1
accepted with rationale, 1 fixed). Worst within Standards was the missing mandated build summary;
worst within Spec was the API-34 boot/microphone-FGS platform conflict, which remains an explicit
human decision, not a hidden behaviour choice.

Final gate after fixes: BUILD SUCCESSFUL, 57 suites, 367 tests, 0 failures/errors/skips,
APK 244,979 bytes.
