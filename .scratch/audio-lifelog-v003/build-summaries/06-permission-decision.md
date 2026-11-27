# Decision note — ticket 06: call-state permission conflict

This is a source conflict, left for a human. Both sources are quoted verbatim; neither is
silently reconciled.

**Source A — v0.0.3 specification, "Further Notes" (`BuildPlan/Build_v0.0.3`):**

> Permissions remain strictly just-in-time: `RECORD_AUDIO`, `POST_NOTIFICATIONS`, and Battery Optimization Exemption in onboarding; `ACTIVITY_RECOGNITION` (Transit Guard), `ACCESS_FINE_LOCATION` (Wi-Fi Whitelist), and `REQUEST_INSTALL_PACKAGES` (Self-Updater) requested only when the user enables/uses those features.

**Source B — Android primary API reference, `TelephonyCallback.CallStateListener.onCallStateChanged` (https://developer.android.com/reference/android/telephony/TelephonyCallback.CallStateListener):**

> Requires `Manifest.permission.READ_PHONE_STATE`

**Source C — ticket 06 (`issues/06-call-interruption.md`):**

> - [ ] Call state changes are observed through the platform's normal call-state source and translated into the same pause/resume/finalize inputs as focus events.

**What this build did:** implemented Source C with the platform source named in Source B's own
API family (`TelephonyCallback.CallStateListener`) and did NOT add the dangerous permission from
Source B to the manifest or request it at runtime, because Source A is an explicit, exhaustive
just-in-time permission policy and no ticket asks for a permission prompt. Registration is
best-effort: a `SecurityException` leaves the app in its existing audio-focus behaviour.

**Consequence / human decision:** on a real device without a granted `READ_PHONE_STATE`, the OS
will not deliver call-state callbacks, so the telephony half is inert there. The JVM/Robolectric
evidence proves wiring and translation only. A human must decide whether to add a just-in-time
`READ_PHONE_STATE` flow (and its explanation dialog) in a later ticket, or to rely solely on
call-driven audio focus loss. No device or emulator evidence is claimed here.
