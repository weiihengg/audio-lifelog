# Decision note — context tag producer resolution (ticket 08 fix loop)

Status: **the three sub-decisions the fixing brief authorized are implemented and JVM/Robolectric
verified.** Remaining product rulings are flagged below; nothing here claims device evidence.

## Sources quoted verbatim (unchanged)

Source A — ticket 08:

> "- [ ] Session details show the captured context tags — network name, orientation mode and battery impact — and represent missing values honestly instead of inventing them."

Source B — v0.0.2 User Story 27:

> "27. As a user reviewing metadata, I want session details to display enriched context tags (connected Wi-Fi SSID, orientation mode used, and battery impact), so that I understand the environment in which the recording took place."

The earlier version of this note routed the producer to the Head Engineer because no source named
the record-time home, the SSID permission justification or the battery unit. The fixing brief
supplied all three decisions; this note records what was implemented, not a silent reinterpretation.

## 1. Producer home and orientation source

`AudioCaptureCoordinator.closePart` — the only production `PartMetadata` construction — now calls
`SessionContext.of(networkName, orientationMode, batteryImpact)` and passes it to the 10-argument
`PartMetadata` constructor. `MetadataJson.serialize` persists the three fields into the companion
JSON exactly as before; the display path (`FinalizedSessionScanner`, `SessionContext.of`,
`AuditDashboardActivity.contextLine`) was **not modified**.

The orientation mode is handed to the coordinator as the `DeskTriggerMode` value read from the
**same immutable `Settings` record** that `LifelogForegroundService.newRuntime()` uses to build the
trigger's `DebounceStateMachine` and `SensorFusionAdapter`. It is persisted via `triggerMode.name()`
(`FACE_DOWN_ONLY` / `FACE_UP_DESK`). No literal is used, the coordinator never reads preferences,
and there is no second settings owner. `applyWifiFilter` carries the same mode across live Wi-Fi
changes, so the captured value stays the mode the trigger actually enforced.

## 2. Permission justification and sentinel wording

The network tag is read through `WifiSsidReader.currentSsid(...)`, the same reader used by
`WifiNetworkObserver.publishCurrent()` and by Settings' "add current network" action, so there is one
SSID parsing/quoting path. Fine location must already be granted **and** Wi-Fi must report as
enabled (`WifiManager.isWifiEnabled()` under the already-declared `ACCESS_WIFI_STATE`); no new
permission is declared or requested. `AndroidContextTagSource` **never calls `requestPermissions`**.
Location remains an optional permission, declared in the manifest and requested only by
`SettingsActivity` after the user turns on the Wi-Fi filter and confirms the explanation. With the
filter off, no prompt can appear from the capture path — the hard gate is preserved. No INTERNET,
cloud, telemetry or proprietary SDK was added for this read.

Sentinel wording, persisted verbatim rather than as a blank string:

> `Not available (permission not granted)` — fine location is not granted.
>
> `Not available (Wi-Fi not connected)` — Wi-Fi is off, absent, disconnected, or the reader returns
> no SSID (including the OS `<unknown ssid>` placeholder on this app's API 31+ minimum).

Splitting the two reasons keeps each persisted value honest about why no name is present; both are
human-readable and the UI renders them verbatim.

## 3. Battery unit

Unit: **charging state**, a documented, two-valued categorical from the Android battery API
`BatteryManager.isCharging()` (API 23+; minSdk is 31 here). The tag is sampled once, at finalization:

- `Charging (plugged in)` — the platform reports the device is charging.
- `On battery (unplugged)` — the platform reports it is not charging.
- `Not available (battery state unavailable)` — no `BatteryManager` is exposed.

No battery percentage, drain rate or impact score is inferred or invented. Robolectric drives the
shadow's charging state; no device charging or battery hardware observation is claimed.

## 4. Remaining human ruling (flagged, not silently decided)

1. **Product semantics of "battery impact".** A charging-state categorical is the smallest
   observable proxy that satisfies "a defined battery value, never invented". If the product wants
   *drain across the session* (e.g. percentage points from `EXTRA_LEVEL`/`EXTRA_SCALE` sampled at
   start and end), that is a different unit and a spec/ADR change; it was not invented here.
2. **Persistence language.** The three labels above are persisted data, not UI chrome, and are
   written in English like the existing codec/container labels. If localised companion data is
   required, that is a storage-format ruling for a future ticket.
3. **Story-numbering conflict and timing waiver.** `08-user-story-numbering-decision.md` (brief says
   stories 29–32; the spec's dashboard stories are 25–27) and QA's unverified timing waiver remain
   human process items; neither was changed by this fix.
4. **No device evidence.** Every result in this fix is a JVM/JUnit or Robolectric observation, plus
   a packaged-DEX check in the build summary. Real Wi-Fi association, a real permission dialog, real
   charging state and rendered touch input remain unexercised.
