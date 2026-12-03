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
  - Radio buttons replaced by high-contrast segmented pill selectors (`[15s] [30s] [60s]`) paired with custom-seconds inputs where timing is user-tunable.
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
   - **Interrupted / Suspended ("Descending Release"):** `PRIMITIVE_CLICK` → `45ms` → `PRIMITIVE_QUICK_FALL` → `50ms` → `PRIMITIVE_LOW_TICK`, emitted when entering `SUSPENDED` (immediately on transit/focus loss, or after Lift Grace expires on pickup). During **Lift Grace**, zero haptics fire; instead, a silent heads-up system notification (`IMPORTANCE_HIGH`, no sound/vibration) indicates remaining grace seconds.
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
   - Compact **Live Condition Checklist** below the disc showing real-time readiness for `Wi-Fi`, `Motion`, `Posture`, and `Stillness`.
   - Full-width black pill master toggle button (`ARM DETECTOR` / `DISARM`).
   - Bottom quick-access card deck (`Sessions`, `Diagnostics`, `Preferences`).
2. **Audit Dashboard (`AuditDashboardActivity`):**
   - Session cards with date, duration, context tags, and outlined pill badges (`SYNCED` / `PENDING`).
   - Fixed bottom playback deck with waveform scrubber, tabular timestamps, and circular control buttons.
3. **Settings Screen (`SettingsActivity`):**
   - 4 thematic card groups: *Detection Posture*, *Location & Wi-Fi*, *Sync & Storage*, and *About & Updates*.
   - Preset pills (`15s / 30s / 60s`) plus custom-seconds inputs for both **Debounce Window** and **Lift Grace**, and a multi-period **Quiet Schedules** manager (add, toggle, delete sleep/commute windows).
   - Interactive **"Test Trigger & Sensors"** dry-run diagnostic dialog in *Detection Posture* that shows live sensor readiness, fires the start haptic and a green checkmark (`✓ System Working`) when triggered, and writes zero audio files.
   - In-app update check with download progress and verified APK install prompt.
4. **Event & Diagnostics Log Screen (`EventLogActivity`):**
   - Chronological timeline with exact local phone timestamps (`ZoneId.systemDefault()`), trigger/guard details, monochrome cards/text with semantic color-coded `timeline_pip` micro-dots across all `EventType`s (`STATE_TRANSITION`, `GUARD_REJECTION`, `INTERRUPTION`, `CHUNK_ROTATED`, `BATTERY_CHANGED`), event counter, and floating export pill button.
