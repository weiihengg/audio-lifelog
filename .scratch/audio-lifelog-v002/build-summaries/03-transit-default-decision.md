# Decision note — transit-guard default conflict (ticket 03)

Status: **human decision still open.** This note records every source verbatim. The build
implements OFF because the Head Engineer's brief for ticket 03 explicitly says to keep task 1's
ticket-driven OFF default. It does not pretend the documents agree.

## Tie-break instruction from this ticket (exact wording)

The Head Engineer's brief says, verbatim:

> "Default conflict: task 1's ticket-driven default is transit guard OFF; the v0.0.2 spec default table says ENABLED. Keep the ticket's OFF default, quote both sources in a short decision note, and flag the conflict as a human decision — do not silently reconcile."

## Source A — wins under the instruction (value implemented: DISABLED)

Ticket: `.scratch/audio-lifelog-v002/issues/01-settings-foundation-debounce-choice.md`,
criterion 4, line 12, exact wording:

> "With the Wi-Fi filter and transit guard disabled by default, desk recording works with no network and no location or activity permission request."

Task 1 recorded the same ruling in
`.scratch/audio-lifelog-v002/build-summaries/01-transit-default-decision.md`: `Settings.DEFAULTS`
transit field is `false` and `SharedPreferencesSettingsRepository.load()` falls back to `false`.

## Source B — conflicts, NOT implemented

Spec: `BuildPlan/Build_v0.0.2`, "Implementation Decisions / 1. Settings & User Preference
Architecture / Default State", line 99, exact wording:

> "Activity Transit Inhibit: `ENABLED`"

## Source C — also conflicts, NOT implemented

This ticket's own first checkbox,
`.scratch/audio-lifelog-v002/issues/03-transit-motion-guard.md`, line 9, exact wording:

> "Transit inhibit defaults to on; activity permission is requested only when the user enables it, and denial leaves the app usable with the guard off."

## Conflict and open human decision

Source A says the guard is disabled by default. Source B (spec line 99) and Source C (this
ticket's own checkbox) say it is enabled. These cannot all hold. A human must rule on which source
is authoritative. Until that ruling this build keeps task 1's documented OFF value, as the
Head Engineer's brief directs. No side was silently preferred in prose.

## What this build does

- `Settings.DEFAULTS` transit field stays `false`; `SharedPreferencesSettingsRepository.load()`
  still falls back to `false`; the Settings screen renders the guard unchecked on a fresh install.
- `SharedPreferencesSettingsRepositoryTest.freshInstall_returnsTheTicketDefaults` and
  `SettingsActivityTest.freshLaunch_showsEveryZeroBloatDefault` continue to assert the disabled
  default. No default was changed to make a new test pass.
- Enabling the guard is now a real, permission-gated domain behaviour (this ticket's scope):
  an explanation is shown, `ACTIVITY_RECOGNITION` is requested only after confirmation, denial
  leaves the guard off, and the stored flag reaches `DebounceStateMachine`.
- The face-down 3 s vs 5 s stillness decision is deliberately untouched and remains a separate
  human decision (`02-stillness-decision.md`).
