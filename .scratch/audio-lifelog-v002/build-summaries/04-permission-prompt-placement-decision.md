# Decision note — Wi-Fi location prompt placement (ticket 04)

Status: **human action still open.** Both sources are quoted verbatim. The build deliberately does
not reconcile them and does not weaken either test.

## Source A — spec (`BuildPlan/Build_v0.0.2`, "Further Notes", line 216)

> "Accessing Wi-Fi SSID on Android 12+ requires `ACCESS_FINE_LOCATION` when querying `WifiInfo`; if the user enables the optional Wi-Fi filter, this permission must be requested with clear contextual justification. If the user keeps the Wi-Fi filter disabled, location permissions are completely avoided."

## Source B — ticket (`.scratch/audio-lifelog-v002/issues/04-optional-wifi-whitelist.md`, line 10)

> "- [ ] Enabling the filter requests location access with a contextual explanation and offers a one-tap \"add current network\" action."

## What is in code today

- `SettingsActivity` owns one rationale `AlertDialog` and one `requestPermissions` call for
  `ACCESS_FINE_LOCATION`, triggered when the user switches the filter on and only after the user
  confirms the explanation. Cancel, back and denial all leave the filter off with the list intact.
  `MainActivity`'s pre-existing onboarding flow is untouched.
- The ticket's contextual explanation and enable-time trigger are implemented literally. Source A's
  exact sentence does not name an onboarding flow for Wi-Fi (unlike its activity-recognition
  sentence on line 215), but it does say the permission "must be requested" when enabled; the code
  does so in Settings because that is where the enable action lives.
- The manifest declares the permission but never requests it; `WifiNetworkObserver` only checks it,
  and `WifiWhitelistFrameworkTest` observes that no request happens on open, on cancel, on denial
  or while the filter is off. No `INTERNET` permission is added.

## Human action requested

A product/spec owner must rule whether the Wi-Fi rationale and runtime request should live inside
`MainActivity`'s onboarding sequence (still gated on the user enabling the filter) or whether the
Settings-at-enable trigger is accepted as the authoritative reading. Until then neither source is
silently preferred.
