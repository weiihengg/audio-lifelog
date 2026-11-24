# Decision note — transit-guard default conflict (ticket 01)

Status: **human decision still open.** This note records both sources verbatim and the
Head Engineer's tie-break rule; it does not pretend the documents agree.

## Tie-break rule applied

Where documents disagree, keep the TICKET's value, record both sources with their exact
wording, and list the conflict as a human decision. No side was silently preferred in prose.

## Source A — wins under the rule (value implemented: DISABLED)

Ticket: `.scratch/audio-lifelog-v002/issues/01-settings-foundation-debounce-choice.md`,
criterion 4, exact wording:

> "With the Wi-Fi filter and transit guard disabled by default, desk recording works with no network and no location or activity permission request."

## Source B — conflicts, NOT implemented

1. Spec: `BuildPlan/Build_v0.0.2`, "Implementation Decisions / 1. Settings & User Preference
   Architecture / Default State", line 99, exact wording:

   > "Activity Transit Inhibit: `ENABLED`"

2. The same ticket, criterion 1, line 9, exact wording:

   > "Settings screen shows every v0.0.2 control with these defaults: face-down only, Wi-Fi filter disabled, transit inhibit enabled, debounce 30 s, nightly sync enabled, workstation AUTO_MDNS with manual host/port override, retention 48 h."

## Conflict and open human decision

Source A says the transit guard is disabled by default; Source B (spec line 99 and the
same ticket's criterion 1) says it is enabled. These cannot both hold. A human must rule on
which source is authoritative. Until that ruling, this build implements Source A
(DISABLED) because the Head Engineer's rule makes the ticket's explicit criterion win.

## What the build does

- `Settings.DEFAULTS` transit field = `false`; `SharedPreferencesSettingsRepository.load()`
  falls back to `false` for an absent stored value.
- The screen renders the guard unchecked on a fresh install and persistence tests assert
  the disabled default.
- No `ACTIVITY_RECOGNITION` permission, activity-event handling or permission prompt was
  added. Enabling the guard later is a stored preference only; domain behaviour for it is
  out of scope for this ticket.
- The face-down 3 s vs 5 s stillness decision is deliberately untouched and remains a
  separate human decision.
