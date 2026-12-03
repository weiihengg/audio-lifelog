# Feature Intent: Edge Recording & Context Trigger Engine

## 1. Purpose
Guarantee that the Android device reliably captures stationary desk conversations (lectures, meetings, office discussions) throughout an entire day with minimal battery drain ($\le 5\%–8\%$ over 16 hours) and zero accidental pocket/transit recordings.

---

## 2. Context & Posture Guards (User-Configurable)

All contextual filters are decoupled and independently toggleable so the app works out-of-the-box in any environment without forcing permissions or network dependencies.

1. **Surface Placement (Tri-Mode Desk Detection):**
   - **Face-Up or Face-Down Mode (Default):** Triggers when *either* Face-Down or Face-Up Desk placement is satisfied, giving seamless everyday desk capture regardless of orientation.
   - **Face-Down Only Mode (Opt-in):** Gravity $Z \le -8.5\text{ m/s}^2$, Proximity `NEAR` (covered), accelerometer variance $\sigma^2 < 0.05\text{ m/s}^2$ continuously for $\ge 3.0\text{s}$.
   - **Face-Up Desk Mode (Opt-in):** Gravity $Z \ge +8.5\text{ m/s}^2$, lateral acceleration $\sqrt{X^2 + Y^2} \le 3.5\text{ m/s}^2$, Proximity `FAR` (unblocked), ambient light $\ge 10.0\text{ lux}$, accelerometer variance $\sigma^2 < 0.03\text{ m/s}^2$ continuously for $\ge 4.0\text{s}$.
   - **On-Change Sensor Latching:** Because Android's proximity and light sensors are *on-change* rather than periodic, the posture sampler latches the latest proximity/light readings once seen so continuous accelerometer and gravity streams feed the stillness window without starvation.
   - **Tap-Tolerance Hysteresis:** While `RECORDING`, gravity-Z exit thresholds widen by `1.0 m/s²` (`GRAVITY_Z_HYSTERESIS`) so brief screen taps or checking the time do not break settled desk posture.
2. **Activity Transit Guard (OFF by default, User-Toggleable):**
   - Uses Android Activity Recognition (`WALKING`, `RUNNING`, `ON_BICYCLE`, `IN_VEHICLE`) when enabled.
   - Immediately suspends an active recording if transit is detected and blocks new triggers until `STILL` is restored.
3. **Wi-Fi Whitelist Filter (OFF by default, User-Toggleable):**
   - When enabled, only allows recording on user-selected SSIDs; leaving a whitelisted SSID disarms `IDLE` or suspends `RECORDING`.
   - **Optional Auto-Arm on Rejoin (OFF by default):** When enabled alongside the Wi-Fi Whitelist, reconnecting to a whitelisted SSID transitions `DISARMED -> IDLE` automatically (e.g., arriving at a coffee shop or office). When disabled, the user must arm manually.
4. **Quiet Schedules (Sleep & Commute Windows, User-Configurable):**
   - Supports multiple recurring time windows with start/end times (including overnight wraps such as `22:30 -> 06:30`), per-day-of-week selection, and individual enable/disable toggles.
   - Entering an active Quiet Schedule cleanly finalizes any `RECORDING` or `SUSPENDED` Session and inhibits triggers until all active windows end.

---

## 3. Debounce & All-Day Session Resilience

* **Three-Gate Lift Grace (v0.0.6):** On posture loss while `RECORDING`, capture continues uninterrupted with zero haptics for a user-configured **Lift Grace** window (`15s`, `30s` default, `60s`, or custom integer seconds). Returning to desk posture before expiry cancels and resets the timer to a full window; only expiry transitions to `SUSPENDED` (`PAUSE` + `SUSPEND_DETENT`).
* **Configurable Debounce Window:** `15s`, `30s` (default), `60s`, or custom integer seconds pause/resume buffer in `SUSPENDED` before finalizing a lifted or interrupted session.
* **Auto-Chunking for Long Sessions:** Active recordings exceeding a configurable chunk duration (default `30` or `60` minutes) seamlessly rotate to a new part file (`part_001.opus`, `part_002.opus`, ...) under the same logical `session_id` so an OS kill or crash never loses hours of audio.
* **Audio Focus & Phone Call Interruption:** Incoming phone calls or microphone-focus loss (`AUDIOFOCUS_LOSS_TRANSIENT`) pause capture cleanly without corrupting the container and resume automatically when focus returns (or finalize cleanly if the interruption exceeds the debounce window).
* **Service Survival & Reboot Recovery:** Armed state is persisted atomically; if Android terminates and restarts `LifelogForegroundService` (`START_STICKY`) or the device reboots (`BOOT_COMPLETED`), the service restores its armed/disarmed state and re-registers sensor listeners automatically.
* **Planned (v0.0.7) — Dead-Air Guard:** Periodic ambient-sound inspection to auto-suspend (without deleting) when only silence or steady background noise is detected, followed by a user-configurable cooldown.

---

## 4. Audio Pipeline Specifications
* **Target OS:** Android 12+ (API 31 minimum, API 34 target).
* **Service Type:** `FOREGROUND_SERVICE_TYPE_MICROPHONE` with persistent low-priority notification.
* **Audio Format:** 16,000 Hz mono Opus (`audio/ogg; codecs=opus`) at 24–32 kbps (~11–14 MB/hour).
* **Storage:** App-private sandboxed storage (`context.filesDir`) with per-session companion JSON metadata.

---

## 5. Field-Testing Observability (Event & Trigger Log)
* A persistent, bounded on-device **Event & Trigger Log** records events formatted in the **phone's exact local human-readable time** (`ZoneId.systemDefault()`), including concrete trigger/guard context:
  - State machine transitions (`DISARMED`, `IDLE`, `RECORDING`, `SUSPENDED`, `FINALIZED`) with trigger/pause details (e.g., which posture triggered recording, why a session paused, or session duration)
  - Guard rejection reasons (e.g., `LUX_TOO_LOW`, `VARIANCE_TOO_HIGH`, `TRANSIT_DETECTED`, `WIFI_NOT_ALLOWED`)
  - Audio interruptions (phone call focus loss/regain, chunk rotation, `MediaRecorder` errors)
  - Battery percentage at session start/end and service lifecycle restarts
* Exportable as plain text/JSON from the app for post-day debugging with the same local human-readable timestamps.
