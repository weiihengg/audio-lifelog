# Audio-Lifelog Domain Glossary

A privacy-first, low-power ambient audio capture system on Android with an offline local workstation processing pipeline.

## Edge Capture & State Machine

**Session**:
A single continuous or debounced recording episode bounded between an armed trigger and finalization, containing one or more parts and companion metadata.
_Avoid_: Track, file, clip

**Part**:
An individually rotated audio file (`part_001.opus`) and companion JSON descriptor belonging to a single Session.
_Avoid_: Chunk, segment, slice

**Desk Trigger**:
The multi-sensor evaluation engine that confirms stationary tabletop placement before activating the microphone.
_Avoid_: Table detector, desk mode

**Armed**:
The operational state where sensor listeners actively monitor device posture but the microphone is inactive.
_Avoid_: Enabled, running, active

**Disarmed**:
The dormant state where all hardware sensors and audio recording services are completely stopped.
_Avoid_: Disabled, killed, turned off

**Suspended**:
The temporary pause state entered when the phone is lifted from the desk, holding the session open until the debounce window expires.
_Avoid_: Paused, interrupted, waiting

**Debounce Window**:
The user-configured time buffer (15s, 30s, or 60s, or custom seconds) that tolerates temporary handling in Suspended before finalizing a Session.
_Avoid_: Grace period, timeout, delay

**Lift Grace**:
The user-configured continuity window (15s, 30s, 60s, or custom seconds) after posture loss during which an active Session keeps recording silently with a heads-up notification before entering Suspended; returning to desk posture resets the timer.
_Avoid_: Tap buffer, soft pause, pre-suspend

**Quiet Schedule**:
A user-configured recurring time window (supporting overnight spans and per-day selection) during which any active Session is cleanly finalized and the Desk Trigger is inhibited.
_Avoid_: Sleep mode, DND, bedtime timer

## Ingestion & Offload

**Workstation**:
The user's personal computer (desktop app or headless daemon) reachable over LAN, Tailscale, or encrypted HTTPS that receives verified audio transfers and runs downstream processing.
_Avoid_: Server, backend, cloud

**Ingestion Token**:
The pre-shared secret sent in the `X-Lifelog-Token` header to authenticate that an upload originates from the user's paired phone (distinct from transport encryption such as HTTPS or Tailscale).
_Avoid_: Password, encryption key, JWT

**Connection Probe**:
A lightweight health-check request from the phone to the Workstation's `/health` endpoint that verifies reachability, protocol compatibility, and authentication before syncing.
_Avoid_: Ping, heartbeat, handshake

**Companion Metadata**:
The cryptographic SHA-256 and contextual JSON payload (`.json`) generated alongside an audio file detailing battery, network, and duration.
_Avoid_: Header file, sidecar, log

**Retention Pruning**:
The automated or manual deletion of locally verified audio files while permanently preserving historical Companion Metadata.
_Avoid_: Garbage collection, wiping, purging

## Visual & Tactile Design

**Quiet Instrument**:
The minimalist, high-contrast monochrome design philosophy that presents the app as an honest, calm acoustic tool rather than a noisy dashboard.
_Avoid_: Skin, dark theme, styling

**Tactile Engine**:
The linear resonant actuator haptic subsystem that synthesizes crisp mechanical clicks, ticks, and escalating waveforms across state transitions and UI controls.
_Avoid_: Buzzer, vibrator, vibration profile

**Condition Readiness Indicator**:
A compact on-screen status indicator (semantic micro-dot + `✓`/`✗`/progress text + TalkBack label) for each trigger condition (**Wi-Fi, Motion, Desk, Still, Private, Mic**) derived from the authoritative trigger state machine. Distinct from simulated physical Glyph Matrix hardware views.
_Avoid_: Glyph bar, LED simulator

**Transient Surface**:
Any floating or modal UI surface rendered above the primary canvas — dialogs, alert sheets, popup menus, Spinner dropdowns, and list popups. Must share the exact `#FFFFFF` monochrome canvas (`lifelog_canvas`) with hairline outline and zero Material 3 lavender tint.
_Avoid_: Stock popup, system overlay

## Release & Distribution

**Stable Release**:
The standard production release published from the promoted mainline, recommended for everyday use and offered as the default download.
_Avoid_: Latest-main, standard build, final release

**Beta Release**:
The pre-release published ahead of Stable Release so testers and opt-in users can validate upcoming changes before promotion.
_Avoid_: Nightly, preview build, dev release

**Promotion**:
The controlled step of advancing validated work from the beta line into the stable line; work does not enter the stable line directly.
_Avoid_: Hotfix push, direct release, cherry-pick release
