# Project Intent & System Architecture: Context-Aware Audio Lifelog (Android & Local Workstation)
# This is the general Intent that outlines the very broad scope of the build 
## 1. Executive Summary & Mission
**Context-Aware Audio Lifelog** is a privacy-first, low-power ambient audio capture system on Android paired with an offline local PC processing pipeline. 

Its mission is to capture high-value verbal interactions throughout the day (lectures, discussions, meetings) **without draining phone battery or recording useless pocket noise**, and offload raw audio nightly to a local workstation for transcription, knowledge extraction, and personal AI agent indexing.

---

## 2. System Architecture & Separation of Responsibilities

The system splits strictly between **Edge Capture (Mobile Phone)** and **Compute & Knowledge Storage (Home Workstation)**:

```
[ PHYSICAL ENVIRONMENT ]
       │ (Lectures, meetings, desk conversations)
       ▼
[ Android Phone (Edge Capture) ]
   ├─ Low-Power Sensor Hub (CHRE):
   │    ├─ Wi-Fi SSID Matcher (Campus / Office / Home)
   │    ├─ Activity Recognition (`DetectedActivity.STILL`)
   │    └─ Gravity / Proximity Sensor (Face-down on desk)
   ├─ Lift Grace & Debounce State Machine (configurable 30s defaults + Quiet Schedules)
   ├─ Audio Recording Service (`MediaRecorder` / Opus 16kHz mono)
   └─ Nightly Sync Worker (`WorkManager`: Charging + Unmetered Wi-Fi)
       │
       ▼ (Local LAN HTTP / SFTP Transfer at ~2:00 AM)
[ Local Workstation / PC (Compute & Memory Engine) ]
   ├─ 1. Audio Ingestion & File Staging
   ├─ 2. Speech-to-Text (`whisper.cpp` / faster-whisper)
   ├─ 3. Silence Trimming & Text Normalization
   ├─ 4. LLM Knowledge Extraction (Action items, summaries, key facts)
   ├─ 5. Embeddings & Vector Database (Chroma / Qdrant / LanceDB)
   └─ 6. Relational Knowledge Graph (SQLite: dates, locations, topics)
       │
       ▼ (Search / Retrieval)
[ Personal AI Agents ]
   └─ Answers user queries: "What did the professor say about Chapter 4?"
```

---

## 3. Explicit Non-Goals (What This System Does NOT Do)

To ensure high reliability, low power consumption, and realistic engineering scope:

* **NO 24/7 Continuous Recording:** The phone does **not** record in moving pockets, bags, or outdoors. Audio is strictly captured when stationary context conditions are met.
* **NO Cloud Processing / Third-Party APIs:** Zero audio or transcriptions leave the local network. No OpenAI, Anthropic, or cloud STT APIs are used.
* **NO Real-Time On-Phone Diarization / Transcription:** The phone does not run Whisper or complex neural networks. It acts purely as a low-power acoustic sensor and buffer.
* **NO Call Wiretapping / System Audio Interception:** The app does not attempt to bypass Android security to record private phone calls or VOIP audio.
* **NO Boot-Time Auto-Restore / Re-Arm After Reboot or Force-Stop:** After a device reboot (`BOOT_COMPLETED`) or force-stop, the app stays dormant/disarmed until the user explicitly opens the app or taps the Quick Settings tile. Android 14+ (API 34+) forbids a `BOOT_COMPLETED` receiver from starting a `microphone` foreground service in the background, and silent boot-time restoration is intentionally out of scope (PR #29 closed). In-session OS kills while armed remain handled by `START_STICKY` service restart.

---

## 4. Edge Trigger Engine: Sensor-Fusion Contract

Audio recording is controlled by a state machine that evaluates **three hardware-level conditions**:

```
Trigger Condition = [Connected to Whitelisted Wi-Fi] 
                    AND [Activity = STILL] 
                    AND [Orientation = Flat / Face-Down (or Face-Up Desk Mode)]
```

### A. Location & Network Filtering (Whitelisted Wi-Fi)
* **Mechanism:** Passive broadcast listener on network state changes.
* **Contract:** The recording engine is armed **only** when the device is associated with pre-configured SSIDs (e.g., `"Campus_Student"`, `"Office_5G"`).
* **Power Cost:** Zero battery overhead (reads cached OS state; no GPS polling).

### B. Motion / Activity Recognition
* **Mechanism:** Android `ActivityTransitionClient`.
* **Contract:** Transitioning into `DetectedActivity.STILL` arms the trigger. Transitioning into `WALKING`, `RUNNING`, or `IN_VEHICLE` immediately suspends recording.
* **Power Cost:** Negligible (<0.5% battery/day); managed entirely by the hardware sensor hub.

### C. Surface Placement (Desk / Tabletop Mode)
* **Mechanism:** `Sensor.TYPE_GRAVITY` + `Sensor.TYPE_PROXIMITY` (+ `Sensor.TYPE_LIGHT` for face-up desk mode), with on-change proximity/light latching so stationary accelerometer/gravity streams continuously feed the stillness window.
* **Configurable Modes:**
  * **Face-Up or Face-Down (Default):** Triggers on either Face-Down or Face-Up Desk placement.
  * **Face-Down Only:** Gravity vector $Z \le -8.5 \text{ m/s}^2$ + Proximity `NEAR` + stillness.
  * **Face-Up Desk:** Gravity vector $Z \ge +8.5 \text{ m/s}^2$ + Proximity `FAR` + ambient light $\ge 10\text{ lx}$ + stillness.
* **Contract:**
  * Accelerometer variance $< 0.05 \text{ m/s}^2$ (face-down) or $< 0.03 \text{ m/s}^2$ (face-up) continuously over the stillness window, confirming it rests on a rigid surface rather than held in hand.
  * While `RECORDING`, a $\pm 1.0 \text{ m/s}^2$ gravity-Z hysteresis band prevents quick screen taps or minor desk nudges from breaking settled posture.

### D. Three-Gate Lift Grace, Debounce Buffer & Quiet Schedules
* **Lift Grace (Gate 2):** If the user picks up the phone while `RECORDING`, capture continues silently (zero haptics, silent heads-up system notification) for the configured **Lift Grace** duration (`15s`, `30s` default, `60s`, or custom seconds). Putting the phone back on the desk before expiry cancels and resets the timer to a full window.
* **Debounce Window (Gate 3):** If the phone remains off the desk past Lift Grace, it enters `SUSPENDED` (pauses audio and emits `SUSPEND_DETENT`) for the configured **Debounce Window** (`15s`, `30s` default, `60s`, or custom seconds). Returning within that window resumes into the same Session; otherwise the Session is finalized and saved.
* **Quiet Schedules:** Users can configure multiple recurring time windows (e.g., sleep, commute; overnight-safe with per-day-of-week toggles) during which any active Session is cleanly finalized and new triggers are inhibited until the window ends.

---

## 5. Technical Specifications & Storage Bounds

### Mobile Audio Pipeline
* **Target OS:** Android 12+ (API Level 31+)
* **Service Type:** `FOREGROUND_SERVICE_TYPE_MICROPHONE` (with persistent low-priority status notification).
* **Audio Format:** Opus in Ogg container (`audio/ogg; codecs=opus`) or AAC-LC (`audio/mp4a-latm`).
* **Sampling Rate:** 16,000 Hz (16 kHz mono is the native standard for Whisper).
* **Bitrate:** 24 kbps to 32 kbps (sufficient for high speech intelligibility).
* **Storage Footprint:**
  * 1 Hour of Audio: **~11 MB to 14 MB**.
  * Typical Daily Budget (2–4 hours): **~25 MB to 55 MB**.
* **Daily Battery Budget:** **$\le 5\% - 8\%$ total battery impact** over a 16-hour day.

---

## 6. Nightly Synchronization & PC Ingestion Pipeline

### Mobile Sync Contract (`WorkManager`)
A scheduled `CoroutineWorker` executes nightly under strict OS constraints:
1. `setRequiresCharging(true)`
2. `setRequiredNetworkType(NetworkType.UNMETERED)` (Home Wi-Fi)

### Data Transfer Flow
* Once connected to home Wi-Fi and charging, the worker scans internal storage for unprocessed `.opus` files.
* Files are uploaded via an authenticated local REST endpoint or SFTP directly to the user's desktop/server.
* Upon receiving a `200 OK` cryptographic hash verification (SHA-256), the mobile app marks the local file as uploaded and purges it after 48 hours.

### Workstation Processing Pipeline
1. **ASR (Speech-to-Text):** `faster-whisper` (medium or large-v3 quantized to INT8) on CUDA.
2. **Post-Processing & Diarization (Optional):** VAD-based silence stripping; chunking into conversational segments with timestamp metadata.
3. **Information Extraction (Local LLM via Ollama / vLLM):**
   * Produces structured JSON:
     ```json
     {
       "session_id": "2026-10-22_lecture_01",
       "timestamp": "2026-10-22T10:15:00Z",
       "duration_sec": 3120,
       "location_tag": "Campus_LectureHall_B",
       "summary": "Lecture on heat transfer mechanisms and boundary layer theory.",
       "action_items": ["Review Chapter 4 Biot number examples by Thursday"],
       "key_facts": ["Prandtl number relates kinematic viscosity to thermal diffusivity."]
     }
     ```
4. **Vector Database Ingestion:** Chunks and extracted facts embedded via `bge-small-en` or `nomic-embed-text` into the local Vector Store.

---

## 7. Security, Privacy & Local Sovereignty

* **No Cloud Reliance:** The entire data loop operates strictly within the user's phone, home Wi-Fi, and local PC.
* **On-Device Encryption:** Staged audio files stored in app-private sandboxed storage (`context.filesDir`).
* **Hardware Visual Cue:** Transparent compliance with Android's system microphone indicator.
* **Kill Switch:** A permanent Quick Settings Tile in Android allows the user to immediately mute/disable the trigger engine at any time.

---

## 8. Phased Development Roadmap

### Phase 1: MVP Trigger & Audio Recorder
* Android app with manual Quick Settings tile + basic Desk Detection (Stationary + Face-Down).
* MediaRecorder pipeline generating 16kHz Opus files.
* Battery consumption and audio clarity benchmarking.

### Phase 2: Sensor-Fusion & Debounce Polish
* Integrate `ActivityTransitionClient` (STILL) + Wi-Fi SSID whitelist.
* Implement 30-second debounce state machine.
* `WorkManager` nightly sync worker to local desktop endpoint.

### Phase 3: Desktop Ingestion & Agent RAG Pipeline
* Python desktop ingestion daemon listening for uploads.
* Automated Whisper transcription + Ollama fact extraction.
* Vector DB storage and integration with personal AI assistant harnesses.
