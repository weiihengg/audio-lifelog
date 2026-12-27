# Mission: Master and Review the Audio-Lifelog v0.0.1 Architecture and PRs

## Why
Understand the end-to-end architecture, domain seams, and technical trade-offs of the Audio-Lifelog v0.0.1 build to confidently review, validate, and approve the 10 PRs and resolve the escalated hardware-dependent tickets for release.

## Success looks like
- Confidently explain the pure 4-state debounce engine (`DISARMED`, `IDLE`, `RECORDING`, `SUSPENDED`) and why domain logic is decoupled from Android APIs.
- Understand the sensor fusion pipeline, how gravity, proximity, and accelerometer variance combine to detect desk posture, and how thresholds are single-owned.
- Explain the audio capture coordinator, 16kHz mono Opus encoding, MPEG-4/AAC-LC fallback, 60-minute rollover, and atomic JSON metadata.
- Understand the Android service boundaries: `LifelogForegroundService`, `LifelogTileService`, runtime permissions, and battery exemption.
- Audit and decide the resolution for the escalated ticket AUD-001-10 (low-memory resilience and two-surface calibration).

## Constraints
- Short, visual interactive lessons (HTML) optimized for quick, high-retention learning.
- Grounded strictly in the existing production code, ADRs, test suites, and build artifacts.

## Out of scope
- Developing v0.0.2 features (Wi-Fi SSID whitelisting, ActivityTransitionClient, WorkManager sync) until v0.0.1 is reviewed and approved.
