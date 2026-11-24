# Decision note — transit permission prompt placement (ticket 03)

Status: **human action still open.** This note records both sources verbatim and deliberately
does not reconcile them. The build keeps the standalone Settings dialog it already shipped; the
Head Engineer's fix brief asks only that the conflict be recorded, not resolved by this Builder.

## Source A — spec (conflict, NOT silently reconciled)

`BuildPlan/Build_v0.0.2`, "Further Notes", line 215, exact wording:

> "Google Play Services Activity Recognition requires runtime permission `android.permission.ACTIVITY_RECOGNITION` on Android 10+; this permission prompt must be integrated into the existing permission onboarding flow only if the user enables the Activity Transit Guard."

## Source B — ticket (implemented)

`.scratch/audio-lifelog-v002/issues/03-transit-motion-guard.md`, first checkbox / line 9, exact
wording:

> "Transit inhibit defaults to on; activity permission is requested only when the user enables it, and denial leaves the app usable with the guard off."

## What is in code today

- `SettingsActivity` owns a single rationale dialog and a single `requestPermissions` call for
  `ACTIVITY_RECOGNITION`; it is triggered when the user switches the guard on, and cancel/denial
  leaves the guard off. `MainActivity`'s pre-existing permission onboarding flow is untouched.
- With the ticket-driven default OFF (see `03-transit-default-decision.md`), Settings is currently
  the only place the guard can be turned on, which makes the Settings dialog defensible as the
  "when enabled" trigger. But Source A literally says *the existing permission onboarding flow*;
  that clause is not satisfied by a Settings-only dialog.
- No proprietary SDK is involved: this build's activity source is `SensorManager`-based
  (`ActivityRecognitionProducer`), so Source A's Play Services premise does not apply here, but
  its placement requirement is recorded unchanged.

## Human action requested

A product/spec owner must rule whether the contextual explanation and runtime request should be
moved into `MainActivity`'s onboarding sequence (reachable from inside the existing flow, still
gated on the user enabling the guard) or whether the Settings-only trigger is accepted as the
authoritative reading. Until that ruling neither document is silently preferred, and no test was
weakened or rewritten to hide the tension.
