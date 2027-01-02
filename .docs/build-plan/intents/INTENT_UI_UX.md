# Feature Intent: UI, UX, Visual Design & Tactile Architecture

## 1. Purpose & Design Philosophy
Keep the mobile application uncluttered, predictable, and deeply trustworthy—giving the user complete physical and visual control over every trigger, permission, sync action, and diagnostic log.

Audio-Lifelog adopts the design philosophy of **"The Quiet Instrument"**: an understated, distraction-free acoustic tool (drawing inspiration from Dieter Rams / Braun, Teenage Engineering white edition, and Google Material Design 3). It prioritizes radical privacy transparency, a paper-like monochrome aesthetic, and high-fidelity linear resonant tactile feedback.

---

## 2. Minimal First-Run Onboarding & Just-In-Time Permissions
* **First-Run Onboarding:** Requests only the core permissions required for basic desk recording:
  1. `RECORD_AUDIO`
  2. `POST_NOTIFICATIONS` (API 33+)
  3. Battery Optimization Exemption prompt (one-time, deferrable via "Later").
* **Just-In-Time Optional Permissions:** Never requested at first launch. Requested with clear contextual explanation only when the user enables the corresponding feature:
  - `ACTIVITY_RECOGNITION` -> when enabling Transit Motion Guard in Settings.
  - `ACCESS_FINE_LOCATION` -> when enabling Optional Wi-Fi Whitelist in Settings.
  - `REQUEST_INSTALL_PACKAGES` -> when installing an in-app GitHub self-update.

---

## 3. Visual Design System: White & Black Material 3 (Light Mode Baseline)
* **Design Language:** Google Material Design 3 (M3) Monochrome Variant (`Theme.Material3.Light.NoActionBar`).
* **Color Hierarchy:**
  - **Canvas (Background):** Pure Paper White (`#FFFFFF`).
  - **Surfaces & Cards:** Elevated Warm Off-White (`#F9FAFB` / `#F3F4F6`) bounded by crisp hairline strokes (`1dp`, `#E5E7EB`).
  - **Typography & Key Actions:** Jet Black (`#111827` / `#000000`).
  - **Subtitles & Captions:** Medium Slate (`#4B5563` / `#6B7280`).
  - **Micro-Dot Status Badges:**
    - Active Recording: Deep Crimson (`#DC2626`) with gentle visual pulse.
    - Armed (Desk Ready): Warm Amber (`#D97706`).
    - Disarmed: Neutral Slate (`#9CA3AF`).
    - Synced / Verified: Forest Green (`#059669`).
* **Privacy Trust Experience:**
  - A permanent, prominent Trust Badge displayed on the main control hub: `[ Sandboxed · Local Ingestion Only · Zero Cloud Telemetry ]`.
  - Unambiguous status indicators so the user can verify microphone inactivity from across a room.
* **Modernized Component Controls:**
  - Standard checkboxes replaced by smooth `MaterialSwitch` widgets.
  - Radio buttons replaced by high-contrast segmented pill selectors (`[15s] [30s] [60s]`).
  - Cards with 16dp rounded corners (`shapeAppearanceCornerLarge`).
* **Adaptive & Themed App Icon (Android 13+ API 33):**
  - Minimalist acoustic wave/instrument silhouette.
  - Layered `<adaptive-icon>` supporting background, foreground, and `<monochrome android:drawable="..." />` for native Material You dynamic launcher tinting.

---

## 4. High-Fidelity Tactile Engine (Nothing-Style Linear Resonant Actuators)
Replaces crude millisecond buzz waveforms with sculpted, Nothing-style Android API 31+ linear composition primitives (`VibrationEffect.Composition`), expressive multi-step waveform fallbacks, and service-safe `VibrationAttributes` (`USAGE_NOTIFICATION` on API 33+) so cues fire reliably even when the screen is off:

1. **State Transition Waveforms (Sculpted Tactile Signatures):**
   - **Arm Service:** Ascending rise (`PRIMITIVE_QUICK_RISE`) followed by a crisp `PRIMITIVE_CLICK`.
   - **Recording Triggered ("Mechanical Lock-In"):** `PRIMITIVE_QUICK_RISE` → `35ms` → `PRIMITIVE_CLICK` → `75ms` → `PRIMITIVE_CLICK`.
   - **Interrupted / Suspended ("Descending Release", on Lift Grace expiry or guard/focus pause):** `PRIMITIVE_CLICK` → `45ms` → `PRIMITIVE_QUICK_FALL` → `50ms` → `PRIMITIVE_LOW_TICK`. Remains completely silent during Lift Grace (brief taps/pickups) and emits only once Lift Grace expires into `SUSPENDED` or an immediate focus/transit/Wi-Fi guard trips.
   - **Resumed ("Crisp Snap"):** `PRIMITIVE_TICK` → `30ms` → `PRIMITIVE_CLICK`.
   - **Finalized ("Weighted Seal"):** `PRIMITIVE_SLOW_RISE` → `20ms` → `PRIMITIVE_THUD` → `90ms` → `PRIMITIVE_LOW_TICK`.
2. **Interactive UI Touchpoints:**
   - **Primary Buttons:** `VibrationEffect.EFFECT_CLICK` on press.
   - **Segmented Pills & Switches:** Subtle `VibrationEffect.EFFECT_TICK` on toggle.
   - **Audio Scrubber:** Incremental tick haptics during scrubbing.
   - **Destructive Deletion:** Double-pulse warning haptic.

---

## 5. Core Surfaces
1. **Main Control Hub (`MainActivity`):**
   - Permanent privacy trust badge.
   - Live-synced Central State Disc indicating true service status (`DISARMED`, `ARMED · WAITING`, `RECORDING`, `SUSPENDED`) and active desk mode.
   - Compact **Live Condition Checklist** below the disc showing real-time semantic readiness (green/amber/red/neutral dot + `✓`/`✗`/progress text + TalkBack label) for all six items: `Wi-Fi`, `Motion`, `Desk`, `Still`, `Private`, and `Mic` — with zero simulated on-screen Glyph Matrix/Bar.
   - Single visible primary toggle pill (`Arm service` in solid `#111827` when disarmed; `Stop service` in crimson `#C40014` when armed/recording — `Stop service` hidden when disarmed).
   - Bottom quick-access deck (`Recordings`, `Event log`, `Settings`) with lightweight text/hairline separation.
2. **Audit Dashboard (`AuditDashboardActivity`):**
   - Session cards with date, duration, context tags, and outlined pill badges (`SYNCED` / `PENDING`).
   - Fixed bottom playback deck with waveform scrubber, tabular timestamps, and circular control buttons.
3. **Settings Screen (`SettingsActivity`):**
   - 4 thematic card groups: *Detection Posture*, *Location & Wi-Fi*, *Sync & Storage*, and *About & Updates*.
   - Preset segmented pills (`15s / 30s / 60s / Custom`) with unit-labeled custom integer seconds inputs revealed only when `Custom` is selected or active for both **Pause / resume window** and **Lift Grace**.
   - **Quiet Schedules** management rendered as flat hairline-divided rows with flush-right `MaterialSwitch` toggles; tap a row to edit or delete inside the styled modal dialog (preventing accidental 1-tap deletion).
   - Interactive **"Test Trigger & Sensors"** dry-run diagnostic dialog in *Detection Posture* that shows live sensor readiness, fires the start haptic and a green checkmark (`✓ System Working`) when triggered, and writes zero audio files.
   - *Sync & Storage* (`v0.0.7`): Flexible Workstation endpoint input (Tailscale `100.x.y.z:port`, `*.ts.net`, LAN, or `https://`), **Scan Pairing QR** button, **Test Connection** button with live status badge, **Auto-Sync** frequency pills (`Off` / `Daily` / `Weekly` + day picker), and independent **Require Charging** / **Require Unmetered Wi-Fi** switches.
   - *Glyph Matrix* (Nothing hardware): **Glyph brightness** monochrome slider (`1%–100%`, default `15%`, tabular percentage readout) scaling the rear LED PWM ceiling without simulating LEDs on-screen. Drives the calm outer-rim 12-dot recording snake (`3.0 s/dot`) and transient water-drop start/stop ripples (`6 × 100 ms`), while keeping `DISARMED` strictly `0` PWM.
   - In-app update check with download progress and verified APK install prompt.
4. **Event & Diagnostics Log Screen (`EventLogActivity`):**
   - Read-only day-grouped timeline (`Today`, `Yesterday`, formatted local date — stacked 2-line headers so dates never wrap into narrow columns) built purely as a read model via `EventTimelineGrouper` from `TriggerEventStore.entries()` — users can collapse/expand entries, never delete them.
   - Evaluates `Instant.now()` and `ZoneId.systemDefault()` fresh on every `refresh()`/`onResume()` so day labels stay accurate across local midnight and DST/timezone transitions.
   - Separates prominent collapsible **Recording** blocks (`●` live, `✓` finalized, `!` interrupted; plain-English `part`/`parts` count; live wall-clock duration to `now` when `RECORDING_NOW`; identical start/end minutes collapsed) from compact muted **Standby** spans (`—`, explicitly bounded between recorded non-recording events within each day; sub-minute gaps subtly dimmed).
   - Cross-midnight sessions split at the first event recorded on the new local calendar day. Unknown `INTERRUPTION` reasons are treated conservatively as `INTERRUPTED`.
   - Tapping any Recording block or Standby span expands/collapses its raw local-timestamped rows (`ZoneId.systemDefault()`) with rotating `18dp` chevrons, sans-serif `tabular-nums` typography, deterministic locale-safe (`Locale.ROOT`) semantic `timeline_pip` color-coding across all `EventType`s, 4dp-aligned spacing, and TalkBack expand/collapse descriptions. Export writes the exact unaltered `EventLogFormatter` snapshot.
5. **Silent Heads-Up Lift Grace Notification (`LifelogForegroundService`):**
   - Dedicated `IMPORTANCE_HIGH` silent `NotificationChannel` (no sound, no vibration) that surfaces a non-intrusive heads-up banner over any active app during Lift Grace showing remaining seconds, and dismisses immediately upon desk return or suspension.
6. **Desktop Workstation App (`desktop/`, `v0.0.7`+):**
   - Applies **The Quiet Instrument** monochrome aesthetic adapted to native macOS/desktop conventions (light paper canvas, hairline borders, clear semantic status dots, WCAG AA contrast ≥ 4.5:1).
   - Displays a glanceable live **Phone Connection** indicator (`Connected`, `Receiving audio…`, `Waiting for phone`, `Disconnected` / `Offline`, `Connection issue`, `Local mode`) with distinct visual treatment, `tabular-nums` relative last-seen/upload metadata, reduced-motion-safe transfer pulse, and click-to-open Settings/pairing — never relying on a bare 7px dot alone or noisy card soup.
   - Displays detected Tailscale/LAN URL, **QR Pairing** modal, 3-stage storage root selector (`Incoming/` → `Processing/` → `Archive/`), **Transcription** tab (legacy faster-whisper profile selector for active `verify_audio.py` runs plus offline Hugging Face GGML model catalog for the upcoming `transcribe-rs` engine with SHA-256 verification, in-place progress patching, retryable fetch errors, and active-job delete guards), received Sessions log with SHA-256 verification badges and "Reveal in Finder", optional **Memory** (self-hosted Hindsight) Settings tab with Inspector sync pill and retry flow (hidden when disabled), and **Check for Updates** via GitHub Releases; minimizes to the menu bar / system tray on window close.
