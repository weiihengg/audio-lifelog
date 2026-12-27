# Audio Lifelog

## Repository Structure

```text
Audio-Lifelog/
├── android/          # Android application & Gradle project (com.audio.lifelog.{ui,service,state,...})
├── desktop/          # Tauri + Rust desktop workstation app (crates/workstation-core, src-tauri, src)
├── backend/          # Python ingestion server, Opus/Whisper audio verifier & requirements
├── release/          # Release contract (release-contract.json, release_contract.py) & APK artifacts
├── tests/            # Python unit (tests/unit/) and acceptance (tests/acceptance/) suites
├── scripts/          # Acceptance (scripts/acceptance/) and fixture (scripts/fixtures/) shell scripts
├── .docs/             # ADRs (.docs/adr/), build plans, specs, project notes & learning resources
└── .github/          # CI & release workflows
```

### Running Tests

- **Python**: `python3 -m unittest discover -s tests -v`
- **Rust (Desktop core)**: `cargo test --manifest-path desktop/Cargo.toml -p workstation-core`
- **Android**: `(cd android && ./gradlew clean testDebugUnitTest assembleDebug --console=plain)` (add `QEMU_LD_PREFIX=/usr/x86_64-linux-gnu` on aarch64 hosts)

---

# Audio Lifelog v0.0.1

Android scaffold for ticket AUD-001-01: permissions, microphone foreground service,
persistent low-priority notification, and a one-time battery-optimization prompt.
Sensor fusion, the debounce state machine, audio capture, haptics and the audit
dashboard belong to later tickets.

## Build

Requires JDK 17, Android SDK platform 34 and build-tools 34.0.0. Point
`local.properties` at the SDK (`sdk.dir=/path/to/Android/Sdk`).

On this aarch64 host AGP's AAPT2 is an x86_64 binary running under qemu-user, so
an amd64 sysroot must be supplied:

```
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
export QEMU_LD_PREFIX="$HOME/.local/share/aapt2-amd64-sysroot"
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

Without `QEMU_LD_PREFIX` resource processing fails with
`qemu-x86_64: Could not open '/lib64/ld-linux-x86-64.so.2'`.

Unit tests run with `./gradlew testDebugUnitTest`. Three suites use Robolectric to observe the
real Android framework on the JVM: `RecordAudioPermissionTest` (fresh-launch RECORD_AUDIO request
and the real denial callback), `OnboardingDialogTest` (battery dialog display and button
behaviour) and `ForegroundNotificationTest` (channel importance, ongoing flag, foreground
notification posting). These are JVM framework observations, not device evidence. Robolectric's
bundled Conscrypt has no aarch64 JNI, so those suites are annotated `@ConscryptMode(OFF)` —
BouncyCastle alone is used on this host.

## Permission behaviour (AUD-001-01)

- `RECORD_AUDIO` is requested before any audio path exists in this build. Without it the
  service stays disarmed. On API 34 a microphone-typed foreground service without
  `RECORD_AUDIO` throws `SecurityException`, so `LifelogForegroundService` re-checks the grant
  and the `FOREGROUND_SERVICE_MICROPHONE` declaration before `startForeground`.
- `POST_NOTIFICATIONS` (API 33+) is requested alongside `RECORD_AUDIO`. The OS does **not**
  require it to launch a foreground service, and a denied user still sees the service notice
  in Task Manager — but the notice is absent from the notification drawer. This app's
  armed-state contract is a persistent, user-visible low-priority notification, so a denial
  leaves the service disarmed with an explicit status instead of silently arming without the
  promised notification. Below API 33 the permission does not exist and is treated as granted.
  Sources: developer.android.com/develop/ui/views/notifications/notification-permission and
  developer.android.com/develop/background-work/services/fgs/service-types.
- **Deliberate deviation from the ticket wording (for the human reviewer):** ticket 01 names only
  RECORD_AUDIO denial as disarming; this scaffold also disarms on POST_NOTIFICATIONS denial. That
  is intentional, not an accidental extra gate: acceptance criterion 4 promises a persistent
  user-visible notification while armed, and without POST_NOTIFICATIONS (API 33+) that notice is
  absent from the drawer. Arming anyway would silently break criterion 4. If the human prefers
  strict spec fidelity over the notification guarantee, remove the `NOTIFICATIONS_DENIED` branch
  in `ServiceStartPolicy`/`MainActivity` and the matching guard in `LifelogForegroundService`
  together — changing only one of the three would reintroduce silent arming.
- The battery-exemption prompt is consumed only by "Allow". "Later", back and outside taps
  defer it so a later onboarding pass can ask again. "Allow" launches the Settings screen with
  `startActivityForResult`; if the user declines there, the one-time prompt is re-opened when the
  screen returns. An already-exempt device is never prompted and does not consume the flag.

## Evidence status for AUD-001-01

Verified here: `clean assembleDebug testDebugUnitTest` produces the APK; 23 JVM/Robolectric tests
pass across five suites. `RecordAudioPermissionTest` (4 tests) observes on the JVM that a fresh
MainActivity requests RECORD_AUDIO before any service start, that the real denial callback shows
`status_denied` and starts no service, that a post-denial Arm tap starts no service, and that the
service self-stops without RECORD_AUDIO. These are Robolectric shadow observations through public
framework interfaces — explicitly NOT device evidence; the OS dialog is not rendered by Robolectric.
`OnboardingDialogTest` (6) covers dialog display, "Later"/back deferral, "Allow" once-only
consumption, the already-exempt no-consume path and the Settings-decline re-offer.
`FirstRunGateTest` (6) covers the pure prompt policy; `ServiceStartPolicyTest` (5) the arm policy;
`ForegroundNotificationTest` (2) channel `IMPORTANCE_LOW`, `FLAG_ONGOING_EVENT`, notification
posting and the notifications-denied stop path.
The deferral tests were first run against a temporary any-dismissal implementation of
`FirstRunGate.recordBatteryPromptResponse` and failed (`FirstRunGateTest.java:59`), then passed
after the acceptance-only fix — the red/green pair for the reported defect. The permission-request
observation was mutation-checked: temporarily removing `requestPermissions` in MainActivity made
`freshLaunch_requestsRecordAudioBeforeAnyForegroundServiceStart` fail, then passed on restore.
"Allow" records acceptance intent when the Settings screen is launched; the result callback now
re-checks the actual exemption and re-opens the prompt if the user declined. The Settings screen
itself is not observed on this host.

Not verifiable on this host (no device, no emulator, no system image, only API 34 platform):

1. Install/launch on API 31, 32 and 33 — requires those SDK platforms plus a device or
   emulator: `adb devices -l`, then `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
2. The system `RECORD_AUDIO`/`POST_NOTIFICATIONS` runtime dialog and a real denial outcome —
   Robolectric does not show OS dialogs. `RecordAudioPermissionTest` denies the permissions in
   the shadow and drives the callback, but that is a JVM observation. With a fresh install:
   `adb shell pm revoke com.audio.lifelog android.permission.RECORD_AUDIO`, launch the app,
   then confirm with `adb shell dumpsys activity services com.audio.lifelog` that no service
   runs and the UI reads `status_denied`.
3. "Service starts on API 34 without SecurityException" — Robolectric shadows do not enforce
   the API 34 type checks. On an API 34 device, grant `RECORD_AUDIO`, press Arm, and inspect
   `adb shell dumpsys activity services com.audio.lifelog` for a running `microphone`-typed
   service.
4. Drawer notification on a real device — `adb shell dumpsys notification --noredact com.audio.lifelog`
   while armed, checking channel `lifelog_armed` at low importance and an ongoing notification.
5. End-to-end first-run flow across process death — first launch shows the dialog; "Later"
   must not persist the flag; "Allow" must; then
   `adb shell am force-stop com.audio.lifelog`, relaunch, and verify with
   `adb shell run-as com.audio.lifelog cat shared_prefs/onboarding.xml`.

## Evidence status for AUD-001-04 (Quick Settings tile + arm/disarm lifecycle)

**Seam decision (Critique N-1 / Task 2 finding B):** the pure `DebounceStateMachine` is the single
owner of the armed/disarmed rule. `DisarmEvent.DISARM` was added to the domain and reuses the
30-second timeout's finalize path; the Activity, `LifelogForegroundService` and
`LifelogTileService` only inject events — none keeps a parallel "is armed" flag or a second
disarm implementation. The tile sends one `ACTION_TOGGLE`; the service turns it into ARM/DISARM
from the domain's current state.

Verified here (JVM/Robolectric observations through public interfaces — NOT device evidence):

- `QuickSettingsLifecycleTest.tileClick_sendsToggleToService_andNeverOpensTheApp` — calling the
  tile's `onClick()` starts the service with `ACTION_TOGGLE` and starts no Activity (stands in for
  the emulator tile interaction + before/after state dump).
- `QuickSettingsLifecycleTest.stateDump_beforeAndAfterTileToggle_goesArmedThenDisarmed` and
  `stateDump_whileDisarmed_registersNoSensorListener` / `arming_registersListeners_andDisarmingUnregistersThem`
  — the service's public `state()` / `isSensorListenerRegistered()` dump shows IDLE with a listener
  and DISARMED with `ShadowSensorManager.getListeners()` empty (stands in for the service state
  dump in DISARMED).
- `QuickSettingsLifecycleTest.notificationText_distinguishesArmedFromRecording` —
  `ShadowNotificationManager.getNotification(1).extras[EXTRA_TEXT]` reads the armed text after
  arming and the recording text after the domain reaches RECORDING (stands in for the notification
  dump in both states).
- `QuickSettingsLifecycleTest.disarmWhileRecording_publishesSessionMetadataAndStopsListening`
  plus `DebounceStateMachineTest.disarmWhileRecording_finalizesSessionThenReturnsToDisarmed`,
  `disarmWhileSuspended_finalizesOnce_withoutDoubleCountingRecordedTime` and
  `rearmAfterDisarm_startsFreshSession_withoutStaleTrigger` — one `SessionMetadata` is produced by
  disarm, the STOP command and LONG_BUZZ cue are emitted once, and the session/trigger state is
  cleared. `Service.lastFinalizedSession()` exposes that record to callers.
- `clean assembleDebug testDebugUnitTest`: APK builds; 51 JVM/Robolectric tests pass across eight
  suites (40 pre-existing tests remain green).

Not verifiable on this host (no device, no emulator, no system image, only API 34 platform):

1. The tile actually appearing in the OS Quick Settings panel and a real one-gesture tap there.
   Robolectric calls `onClick()` directly; the QS panel is not rendered. The tile is deliberately
   a stateless action tile — it shows only its label, not a live armed/disarmed icon — so the
   service state dump, not the tile's appearance, is the authoritative observation. On a device:
   `adb shell cmd statusbar add-tile com.audio.lifelog/.LifelogTileService`, drag it into the
   panel, tap it, and confirm with `adb shell dumpsys activity services com.audio.lifelog` that
   `LifelogForegroundService` exists after the first tap and is gone after the second.
2. Real `SensorManager` registration against hardware sensors and the absence of hardware sampling
   while DISARMED. Robolectric uses `ShadowSensorManager` with synthetic sensors; the listener's
   callback delivers no samples into the capture path in this ticket at all. On a device:
   `adb shell dumpsys sensorservice` and check the active listener list for the app's uid before
   and after a tile tap.
3. Notification text in the real drawer. Robolectric reads the shadow `NotificationManager`.
   On a device: `adb shell dumpsys notification --noredact com.audio.lifelog` while armed and
   again while recording, checking channel `lifelog_armed` and the two text strings.
4. An on-disk session metadata JSON after disarm. This ticket only produces the domain's
   `SessionMetadata` record — there is no writer or audio file yet (ticket 05). On a device with
   ticket 05 landed: `adb shell run-as com.audio.lifelog ls -l files/lifelog_recordings/` and
   inspect the companion `.json` after disarming during a capture.
5. Tile arming when RECORD_AUDIO or POST_NOTIFICATIONS is denied. The service's existing
   permission gate stops it in that case, so a tile tap correctly leaves the app disarmed; the
   OS's response to a denied state cannot be observed on this host.

## Recording storage & codec contract (AUD-001-05)

All parts are written only under `filesDir/lifelog_recordings/` and named by the v0.0.1 contract
`LIFELOG_<YYYYMMDD_HHMMSS>_<session_id>_part<NN>.opus`.

**Filename extension follows the v0.0.1 naming contract; codec and container are authoritative
in metadata. Consumers must not infer codec from extension.**

The `.opus` suffix is literal even when no Opus encoder is available: `RecorderConfigurationPolicy`
then selects `OUTPUT_FORMAT_MPEG_4` / `AUDIO_ENCODER_AAC` and those AAC-LC bytes are still written
to a `.opus` file. `RecordingStore.codecOf(PartMetadata)` is the authoritative seam for in-memory
metadata: it returns `RecordingCodec.OPUS_OGG` or `RecordingCodec.AAC_LC_MPEG4`. The companion JSON
persists both a `codec` label (`opus` / `aac-lc`) and a `container` (`ogg` / `mpeg-4`), and
`RecordingStore.codecOf(File)` reads those fields back for a consumer that only has the file. The
dashboard (AUD-001-08), verifier (AUD-001-09) and any playback path must use one of these seams or
probe the bytes — never the filename — when choosing a decoder. The JVM test
`AudioCaptureCoordinatorTest.fallbackRecord_keepsOpusNameButCodecOfReportsAacMpeg4` observes both
halves of this contract on a real finalized part.

Capability note: `EncoderCapability.hasOpusEncoder()` is deliberately named for what Android can
actually answer. There is no public Ogg-muxing query; the production adapter infers Ogg support
from a discoverable Opus encoder and fails safe to AAC-LC. Confirming real Ogg muxing on a device
remains an open item for AUD-001-07.

## Lifecycle integration (AUD-001-07)

The single live wiring point is `integration/LifelogRuntime`: it owns one `DebounceStateMachine`,
builds one `SensorFusionAdapter` over the injected `SensorEventSource`, and applies each
`Transition` to the injected `AudioCaptureCoordinator` and `HapticCuePlayer`. Effects are applied
in emission order, then `onClockTick()` is pumped once per event so the audio module's configured
chunk-limit rotation and metadata poll obligations are settled in one place. The limit comes from
the single stored `Settings` record (30 min default, 60 min, Off); a rotation closes the current
part, opens the next under the same session id, and emits one `CHUNK_ROTATED` event through the
shared `TriggerEventStore` append seam. The behaviour-only command entry points
return `void` (the focus entry point returns only a derived outcome for the event record): a
consumed domain `Transition` never crosses the external seam for a caller to re-read.
`LifelogForegroundService` is the only production constructor: it supplies the Android
sensor sampler, `RecordingStore`, `SystemRecordingClock`, `AndroidMediaRecorderBackend`,
`AndroidEncoderCapability`, `AndroidVibratorOutput`, and the one shared event store whose append
seam is wired to the recorder's rotation sink. `SensorListenerController` keeps its
registration boundary and forwards raw `SensorEvent`s to the sampler; there is still no listener
while DISARMED.

## Audio focus lifecycle (v0.0.3 ticket 05)

The production entry point is `focus/AndroidAudioFocusListener`: the service registers it on arm
and abandons it on disarm/teardown. It maps the platform's gain, transient-loss and loss constants
onto the three `debounce/AudioFocusEvent` values and forwards every callback to one
`AudioFocusManager`. The manager reads two injected time sources — an `EventClock` for the UTC
event stamp and elapsed-realtime domain seconds matching the runtime's `TimerTick` base — calls the
runtime's single `dispatchFocus` seam, and appends one `INTERRUPTION` entry (kind, injected
timestamp and outcome) through the same shared `TriggerEventStore` used by rotation. The runtime
applies a `TimerTick` from those domain seconds BEFORE the focus event, so debounce expiry is
decided by the existing timer branch and a gain arriving after the window sees an idle session.
Focus loss routes through the existing PAUSE/suspend path; gain inside the window routes through the
existing RESUME path for
the same session and part. A gain never resumes a suspension caused by a lift or a trip. No
second timer, recorder, state machine or pause/resume/finalize rule is introduced.

Critique 04 concern 4 proposed an interruption-aware rotation hook. None was added: the coordinator
already returns early from `onClockTick()` while paused and excludes suspended time from
`partActiveMillis`, so a focus pause suppresses rotation without a new policy seam. This decision
is recorded in `.scratch/audio-lifelog-v003/evidence/05-seams-agreed.md` and, with both sources
quoted verbatim, in `.scratch/audio-lifelog-v003/build-summaries/05-rotation-hook-decision.md`.

`integration/AudioFocusLifecycleTest` is JVM-only evidence with an injected clock, a fake recorder
writer and a real event store: it observes the command order, part files, companion JSON and the
timestamped store entries. `ServiceLifecycleIntegrationTest` adds one Robolectric framework
observation that the production focus adapter is registered on arm and abandoned on disarm; it
does not claim a real `AudioManager` grant, callback, phone call, audio codec, device or emulator.
No new Robolectric class or `@ConscryptMode` annotation was added.

## Call interruption lifecycle (v0.0.3 ticket 06)

The platform observer is `call/AndroidCallStateListener`, a `TelephonyCallback.CallStateListener`
registered on arm and detached on disarm/teardown. It maps `CALL_STATE_IDLE`, `RINGING` and
`OFFHOOK` onto the three public `CallState` values and forwards them to one `CallStateManager`.
That manager reads the same two injected clocks as the focus manager — a UTC `EventClock` for the
event stamp and the runtime's elapsed-realtime domain seconds for the `TimerTick` — translates the
call state into the existing `AudioFocusEvent` inputs, and calls the SAME
`LifelogRuntime.dispatchFocus` seam. RINGING/OFFHOOK become transient loss, IDLE becomes gain;
the existing debounce tick decides expiry, so a short call resumes the same session and part while
a call outlasting the window finalizes once. Duplicate state callbacks are dropped by the manager
before they can produce a second call entry; the state machine itself remains idempotent for
focus/call interleavings. Call start, end and the derived outcome are appended to the one shared
`TriggerEventStore` as `CALL_STARTED`/`CALL_ENDED` entries. No timer, recorder, store or
pause/resume/finalize rule was added.

`integration/CallInterruptionLifecycleTest` is JVM-only evidence with two independently injected
clock bases, a fake recorder and the real event store: it observes commands, parts, metadata and
timeline entries. `ServiceLifecycleIntegrationTest` adds one Robolectric observation that the
production `TelephonyCallback` is registered on arm, delivers a shadowed call state to that store,
and is detached on disarm. It does NOT claim a real telephony stack, SIM, permission grant, phone
call, device or emulator. Reading call state is permission-protected on Android; this ticket adds
no dangerous permission and no prompt, so on a real device the observer is best-effort (the
existing audio-focus path still covers call-driven focus loss). This is flagged as a known gap,
not a device claim.

## Armed-state restore on service restart (v0.0.3 ticket 07)

`SharedPreferencesArmedStateStore` is the only owner of the durable `armed` flag. The service
writes it from the one state-change sink (the store de-duplicates in place), so no service field
holds a second copy. A START_STICKY redelivery arrives with a null intent and enters the public
`LifelogForegroundService.restoreAfterRestart()` seam; an explicit ARM command still uses the same
`armIfNeeded()` path, so a restart cannot establish listeners or the foreground notice twice.

`ArmedStateRestorer` owns the one decision: it reads the persisted flag, checks the same two
permissions the ordinary arm path requires (`RECORD_AUDIO` and `POST_NOTIFICATIONS`) through a
read-only probe, appends exactly one outcome entry to the shared `TriggerEventStore`, and calls the
ordinary arm path only when the flag is armed and both grants remain. A revoked grant leaves the
service disarmed, records the permission name in the event `details`, and requests nothing. The
outcome uses ticket 02's existing `STATE_TRANSITION` kind with the reason in free text, matching
the ticket 05/06 precedent; no event-schema change was needed. Boot restoration (`BOOT_COMPLETED`)
is intentionally omitted as an explicit non-goal (PR #29 closed; see `BuildPlan/INTENT.md`): after
a device reboot or force-stop the app stays disarmed until the user opens the app or taps the Quick
Settings tile.

`ArmedStateRestorerTest` (8 pure JVM tests) drives the production coordinator with an injected flag
store and real event store. `ServiceLifecycleIntegrationTest` adds seven Robolectric observations of
framework state — registration count in `ShadowSensorManager`, notice identity/size in
`ShadowNotificationManager`, the service's public accessors and the shared event store — including
a repeated restart callback that re-posts nothing. These are JVM/Robolectric observations, not
device or emulator evidence: no real process kill, boot or OS permission dialog is claimed.
No new Robolectric class or `@ConscryptMode` annotation was added.

The task-6 carry-over is a recorded human decision, not a silent behaviour choice: call state is
not persisted on detach, and the two named options (restore-call vs inert-on-reboot) plus the linked
`READ_PHONE_STATE` gap are quoted verbatim in
`.scratch/audio-lifelog-v003/build-summaries/07-call-state-carry-over.md`. This ticket restores only
the armed flag; it adds no call persistence and no boot receiver.

Critique handovers settled here:

- **Finalize / state fan-out have one owner.** `LifelogRuntime.finalizeOpenSession(nowSeconds)`
  is the only tick-then-disarm protocol; the disarm intent and `onDestroy` both call it instead of
  each spelling out the two events. The service registers one state sink at construction and the
  runtime calls it once after every command and every drained sensor batch; that sink is the only
  place that gates listeners and refreshes the notification. `onDestroy` keeps a bare
  `setArmed(false)` as a teardown safety net, not as a second fan-out.
- **Cancellation:** teardown reuses the tile-disarm path. Domain idempotence means a second
  disarm cannot emit a second STOP or metadata write; `finalizeOpenSession` is safe to call twice.
- **Threading:** every `LifelogRuntime` entry point is synchronized. Sensor callbacks and
  arm/disarm intents cross the same monitor, so recorder commands are serialized and the
  listener gate and notification cannot drift apart.
- **Vibration settings:** `VIBRATE` is declared. Cues are advisory: if no vibrator is present the
  runtime uses a no-op output and the lifecycle still completes. The OS remains free to suppress
  vibration under user settings or Do Not Disturb; the app does not try to override that, and
  there is no audio fallback for a missed cue.

Verified on this host (JVM/Robolectric only — NOT device or emulator evidence):

- `LifelogIntegrationTest` (7 tests), `PostureSensorSamplerTest` (1 test) and
  `ServiceLifecycleIntegrationTest` (4 tests) drive fake sensor readings and injected
  `SensorEvent`s through the real wiring and observe only the output adapters: the recorder
  command log (with the injected-clock time captured at each command), committed parts/JSON,
  captured vibrator patterns and notification state. The command sequence is exactly
  `start, pause, resume, stop` with no duplicates; the PAUSE command carries the lift reading's
  injected timestamp (one 500 ms cycle, no wall-clock claim); a replacement under 30 s reuses the
  file whose name supplies the session id; an absence past 30 s emits one STOP and one metadata
  JSON whose file identity is unchanged by further idle ticks; DISARMED readings start nothing.
  The sampler emits one coherent reading per complete sensor triple, so no fresh value is paired
  with stale posture values. The runtime exposes `state()`, `lastFinalizedSession()` and
  `settings()` (the one immutable preferences snapshot) as read-model accessors; unused state
  accessors were removed after the tests moved to artifacts.
- `./gradlew clean testDebugUnitTest assembleDebug --console=plain` — BUILD SUCCESSFUL, 17 suites,
  85 tests, 0 failures, 0 errors. The recorded run log is
  `.scratch/audio-lifelog/evidence/07-integration-run.txt`.

Still device/emulator-only: the acceptance item that requires an emulator run with injected
sensor events; real sensor timestamp base/cadence and the hardware lift-to-pause latency; real
MediaRecorder Ogg/Opus muxing on an OEM codec path; physical vibrator and user vibration settings;
notification drawer and Quick Settings rendering. Robolectric's MediaRecorder double creates an
empty file and logs commands — it encodes no audio and proves no codec claim.

### Host-only test shims — when to remove them

Three switches are present **only** because the test host is aarch64 with a qemu-run, x86_64
AAPT2. None is app behaviour. A device or CI measurement must not be taken against a shadowed
baseline while they are still active:

1. **Global MediaRecorder shadow** — `app/src/test/resources/robolectric.properties` contains
   `shadows=com.audio.lifelog.testing.FileCreatingMediaRecorder`. Stock Robolectric never creates
   the configured output file and does not intercept pause/resume, so `RecordingStore` would have
   nothing to size at STOP. The double writes an empty file and logs `start/pause/resume/stop`. It
   changes **every** Robolectric suite, and it masks real MediaRecorder behaviour, Ogg muxing and
   any OEM encoder path. Remove the `shadows=` line when the host's Robolectric `MediaRecorder`
   writes the configured output file and supports pause/resume (or when each suite supplies its
   own local double). Until then, treat the file/command evidence as wiring evidence only — never
   as a codec or audio-content claim.
2. **`@ConscryptMode(OFF)`** — on `ServiceLifecycleIntegrationTest`,
   `QuickSettingsLifecycleTest`, `RecordAudioPermissionTest`, `OnboardingDialogTest`,
   `ForegroundNotificationTest`, `ForegroundServiceLowMemoryTest`,
   `AndroidMediaRecorderAdapterTest`, `AndroidVibratorOutputTest`,
   `AndroidMediaPlayerControlTest`, `AuditDashboardActivityTest`, `EventLogActivityTest`,
   `SettingsActivityTest`, `SettingsAdditionsActivityTest`, `SettingsAdditionsPersistenceTest`,
   `SharedPreferencesSettingsRepositoryTest`, `SettingsDebounceWiringTest`,
   `SettingsDomainWiringTest`, `TransitGuardFrameworkTest`, `ActivityRecognitionProducerTest`,
   `AndroidContextTagSourceTest`, `WifiNetworkObserverTest`, `WifiWhitelistFrameworkTest`,
   `WifiRejoinAutoArmFrameworkTest`, `SharedPreferencesSyncStateStoreTest`,
   `SettingsUpdateUiTest`, and ticket 16's `AndroidInstallHandoffTest` and `InstallOfferUiTest`.
   This aarch64 host has no Conscrypt JNI build, so Robolectric falls back to BouncyCastle.
   Remove all twenty-seven annotations when Robolectric runs on a host with a usable Conscrypt JNI
   (x86_64, or an aarch64 JNI build); re-run the full suite and compare results before trusting
   TLS/provider-dependent behaviour.
3. **`QEMU_LD_PREFIX`** — exported in the Build section above. It supplies an amd64 sysroot so
   AGP's x86_64 AAPT2 can run under qemu-user; it affects the build toolchain only, not the app or
   the test doubles. Drop it on a native x86_64 host or when a native aarch64 AAPT2 is used.
4. **Read-only observation accessors** — `AndroidMediaPlayerControl.mediaPlayer()` exposes a
   `ShadowMediaPlayer` handle (`getPendingSeek`, `getDataSource`), and
   `LifelogForegroundService.isActivityProducerActive()` / `isWifiObserverActive()` expose whether
   the optional on-device producers are registered, and `isAudioFocusListenerRegistered()` exposes
   focus registration; `isCallListenerRegistered()` exposes telephony-observer registration. None
   is used in production to make a decision.
   Remove these accessors when playback and producer/focus/call observations can be made against a
   real device or when the test suite supplies its own local doubles.

**Device test path (do this before making any real-framework claim):** install the assembled APK
on a device/emulator with a real `MediaRecorder`, real sensors, a real vibrator and a real
notification drawer; drive the same lifecycle with `adb` and read the artefacts with
`adb shell run-as com.audio.lifelog ls -l files/lifelog_recordings/`. That run does not load any
Robolectric shadow or `@ConscryptMode` override, so it is the baseline for latency, codec and
haptic-perceptibility claims. The JVM numbers above are not comparable to it until switches 1
and 2 are removed, and even then they remain framework observations, not hardware evidence.

## Optional Wi-Fi rejoin auto-arm (v0.0.3 ticket 11)

`Settings.wifiAutoArmOnRejoin` stays off on a fresh install and is inert unless the whitelist
filter is on (`wifiAutoArmEffective()` is the conjunction). `SettingsActivity` offers the checkbox
only while the filter is on and location is granted, and a toggle-only save now signals the
running service so the opt-in is live without an arm/disarm cycle; `LifelogRuntime.applyWifiFilter`
copies the whole Wi-Fi half of the one record. No new permission or control is introduced.

`WifiRejoinAutoArmer` owns the one decision. On an emitted change-only
`NetworkFilterEvent.connectedTo(ssid)` it attempts an arm only when the opt-in is effective and the
app is `DISARMED`; it calls the SAME `armIfNeeded()` path an explicit ARM and a restart use, then
delivers the event to the rebuilt runtime so the whitelist latch is set. With the toggle off, the
filter off, a non-whitelisted SSID or an already-armed app it does nothing and writes no row. The
existing `WifiNetworkObserver` stays registered while disarmed only when the opt-in gives the
service a reason to watch (one callback, never two); the service stays alive without a foreground
notice in that state, and still stops on disarm when the opt-in is off. With the opt-in off the
v0.0.2 behaviour is unchanged: a whitelisted reconnect alone never re-arms the app.

One attempt row (`DISARMED → DISARMED`, with the SSID) and one outcome row (`DISARMED → IDLE` on
success, `DISARMED → DISARMED` with `REFUSED` on a denied foreground start) are appended to ticket
02's one `TriggerEventStore`; a repeated event while armed invents no second row. The rows use the
existing `STATE_TRANSITION` kind and the stable `wifi rejoin` marker, so no event-schema change is
needed and the in-app viewer shows them as ordinary state changes with detail text.

Verified on this host (JVM/Robolectric framework observations — NOT device evidence):
`WifiRejoinAutoArmerTest` (9 pure JVM tests) drives the production decision with a real temporary
event store and an injected re-arm callback; `WifiRejoinAutoArmFrameworkTest` (6 Robolectric tests)
drives the real observer's `ConnectivityManager.NetworkCallback` and the service's public dispatch
seam, observing shadowed sensor registration and foreground notices, the one callback count, the
absence of a requested permission and the shared store. `SettingsAdditionsActivityTest` gains one
Robolectric observation of the toggle-only live signal. No router, location fix, OS dialog or
real process death was present.

The historical spec/ticket/README disagreement on reconnect arming is recorded verbatim — both
sides and the earlier open ruling — in
`.scratch/audio-lifelog-v003/build-summaries/11-reconnect-arming-decision.md` and left as a human
decision; this ticket implements only the ticket's explicit opt-in form.

## In-app audit dashboard (AUD-001-08)

`com.audio.lifelog.dashboard` owns the whole feature. `FinalizedSessionScanner` reads only
`RecordingStore.directory()` and starts from each companion JSON, pairing it with its part file;
a part without JSON is still open and is not listed, while a flagged pruned record keeps its row
after the audio is gone (AUD-002-09). `FinalizedSession` carries the artifact-derived timestamp,
duration, real on-disk size (or "audio pruned") and authoritative codec. `AuditPlayer` opens the part by filesystem
path and selects the decoder through `RecordingStore.codecOf(File)` — the `.opus` suffix is only a
name and is never used to infer a codec, so an AAC-LC/MPEG-4 fallback still reports `aac-lc`.
`DashboardController` is the single owner of select → play → scrub and confirm → delete; the
`AlertDialog` callback is the only route to `SessionDeleter`, which removes the part and its
companion JSON (only the JSON for an already-pruned row) and rejects any path outside the
app-private directory. The main screen's
"Audit recordings" button opens `AuditDashboardActivity`.

v0.0.1 metadata is per part (there is no aggregate session file), so a rolled session appears as
one row per part with its own timestamp, duration and size; the row states `session / partNN`.
Aggregating rolled parts into one row would require metadata ticket 05 deliberately does not write.

Verified here (JVM/Robolectric observations through public seams — NOT device evidence):

- `FinalizedSessionScannerTest` (4) builds real part files and JSON in a temporary `filesDir` via
  `MetadataJson.serialize`/`RecordingStore.writeMetadataAtomic`, then observes newest-first rows,
  exact ISO timestamp, per-part duration, the real `Files.size` byte count, exclusion of an
  un-finalized part, the empty list, and `aac-lc/mpeg-4` for a `.opus`-named fallback part.
- `DashboardControllerTest` (5) observes list rendering, that `requestDelete` deletes nothing
  until the UI runs the confirmation callback, that confirmation removes both files and stops
  playback, that a scrub reaches the player and updates the observed position/codec, and the
  fresh-store empty state.
- `AuditPlayerTest` (5) observes prepare-before-start, the exact part path passed to the control
  (never a Uri), codec from metadata for both Opus and AAC fallback, a scrub changing the observed
  position from 0 to 60 000 ms and clamping at 0/duration, pause/stop forwarding, and no start
  after a prepare failure.
- `AndroidMediaPlayerControlTest` (1) drives a real `MediaPlayer` through the production adapter
  with a registered shadow media info: `prepare`/`start`, `getDuration() == 90 000`, and
  `seekTo(60 000)` observed as `ShadowMediaPlayer.getPendingSeek() == 60 000`. The shadow supplies
  duration/position; it decodes nothing.
- `SessionDeleterTest` (2) observes both files gone after delete and an outside-directory part
  rejected without touching the file.
- `AuditDashboardActivityTest` (5) inflates the real screen under Robolectric: fresh install shows
  the empty string and zero rows; a finalized part's row contains `2026-11-22T13:45:06Z`,
  `3600 s`, `4096 B` and `opus/ogg`; selecting a row and invoking the public scrub seam moves the
  SeekBar to 30 000 ms and the position label to `30 s`; the delete dialog's positive button
  removes both files and returns to the empty state while the negative button keeps them.
  The scrub seam is gated until a part is prepared, so no MediaPlayer call is made from IDLE.
- `./gradlew clean testDebugUnitTest assembleDebug` — BUILD SUCCESSFUL, 23 suites, 107 tests,
  0 failures, 0 errors (85 pre-existing tests unchanged, 22 new). APK produced. Mutation checks:
  disabling the companion-JSON deletion failed four delete tests; hard-coding `OPUS_OGG` failed
  the fallback codec test; both edits were restored and the full suite re-run green.

Still device/emulator-only (not observed, not claimed):

1. The blocking scrubbing criterion's literal evidence — emulator interaction with a real seek
   position change. The JVM chain above (public scrub seam → `AuditPlayer.seekTo` → real
   `MediaPlayer.seekTo` shadow observation, plus a fake whose position changes) is a proxy only.
2. Real `MediaPlayer` decoding/playback of Ogg-Opus or AAC-LC fallback bytes. These artifacts were
   produced by task 05/07 code but this host has no audio output or encoder path to render them.
3. Actual touch scrubbing and visible screen rendering; Robolectric drives listeners directly and
   does not rasterize views. On a device: open Audit recordings, tap a row, press Play, drag the
   SeekBar and confirm the position label/`dumpsys media_session` seek target changes.
4. Dashboard inspection against files on disk with a real filesystem. On a device:
   `adb shell run-as com.audio.lifelog ls -l files/lifelog_recordings/` before and after a
   confirmed delete.
5. `finalizedPart_rowShowsTimestampDurationAndSize` is a JVM framework observation; it does not
   prove pixels on a screen.

Process note: ticket 08 is still marked `approved-provisionally` (canonical state-model
confirmation outstanding). The human explicitly invoked this task in tonight's flow, so the build
proceeded using the already-settled canonical model from tickets 02/04; no state-model decision
was re-litigated here.

## Workstation transcription verifier (AUD-001-09)

`verify_audio.py` is a standalone local CLI. It reads codec and container from the **bytes**
through `ffprobe` and never infers them from the `.opus` suffix, so a ticket-05 AAC-LC fallback
named `.opus` is reported as `aac` / `mov,mp4,...` rather than mis-decoded as Opus. The
`audio_duration_s`, `dropped_frames` (packet-timeline gaps), `segments` (start/end/text plus
per-word probability) and `average_word_confidence` fields are the report contract, available as
text or `--json`. No API key or account is used and the verifier makes no network service call;
the one network dependency is the first model download (item 3 below). `--json` makes the report
contract assertable by tests. `--device` / `--compute-type` are deliberately not exposed: CPU
`int8` defaults cover this host and no caller needs a tuning flag (see ADR 0001).

**Seam decision:** `report_as_dict` is the one canonical source of report field values;
`render_text` formats that dict, so text and JSON cannot disagree about a value (the human
text layout keeps its own line list). `vad_filter` is bound once in
`FasterWhisperBackend.transcribe` and feeds both the call and the report.
`FasterWhisperBackend` takes a `model_factory` with `WhisperModel`'s constructor signature; tests
inject a recording factory to observe the exact construction arguments and assert
`transcribe(..., vad_filter=True, word_timestamps=True)` without touching a private method. The
ffprobe seam is at the data source: `probe_audio(path, source=None)` accepts a `FfprobeSource`
returning ffprobe JSON, while `SubprocessFfprobe` is the real adapter, so malformed evidence is
testable without a binary. `packets_from_ffprobe` is co-located with `detect_dropped_frames` and
upholds the positive-duration invariant. These decisions and the ffprobe dependency are recorded
in `.docs/adr/0001-transcription-verifier-seams.md`. Silero VAD is bundled inside faster-whisper
(`silero_vad_v6.onnx`); no separate `silero-vad` package is needed.

Verified on this host (real inference, not a fake backend):

- `/usr/bin/python3 -m unittest discover -s tests -v` -- **30 tests, 0
  failures**. Run log: `.scratch/audio-lifelog/evidence/09-tests-run.txt`. Three CLI subprocess
  tests generate a speech-bearing 16 kHz mono Ogg-Opus fixture with
  `scripts/make-verification-fixture.sh` and run the real model.
  `FasterWhisperBackendTest.test_transcribe_enables_vad_and_word_timestamps` observes
  `vad_filter=True` and `word_timestamps=True` at the injected factory seam;
  `FixtureEndToEndTest.test_real_faster_whisper_transcribes_the_spoken_fixture` asserts the
  spoken keywords appear in the real transcript.
- A real CLI run with `OPENAI_API_KEY`, `ANTHROPIC_API_KEY` and `HF_TOKEN` unset: exit code 0,
  `audio_duration_s: 2.9715`, `dropped_frames: 0`, `vad_filter: True`, one segment
  `[0.000 -> 2.820] The quick brown fox jumps over the lazy dog.` and
  `average_word_confidence: 0.7510` (nine word probabilities, mean). A second run using the CLI's
  default `base` model (the spec's "medium or base" guidance) also exited 0 with the exact
  transcript and `average_word_confidence: 0.8420`. Full log:
  `.scratch/audio-lifelog/evidence/09-cli-run.txt`.
- Container probe reads the 16 kHz capture rate from OpusHead bytes 12-15 (`0x3e80`) while
  ffprobe reports the Opus stream at 48 kHz by RFC 7845; a real AAC/MPEG-4 stream deliberately
  named `.opus` is still reported as `aac`. Both are JVM-free Python tests through `probe_audio`.
- The hermetic seams also pass on the pip-less Python 3.14 venv (27 tests, 0 failures,
  1 class skipped with an explicit install command). Dependency pins are in
  `requirements-verify.txt`.

Bounded claims and what is still missing:

1. The fixture was produced by host `ffmpeg`/`flite`, not by Android `MediaRecorder`. A pulled
   device part has not been verified; on a device, `adb pull <filesDir>/lifelog_recordings/<part>.opus`
   and run `/usr/bin/python3 verify_audio.py <part> --model base`. Opus-vs-AAC fallback handling
   is covered by a synthetic `.opus`-named AAC file, not a device artifact.
2. Both `tiny` (fast iteration) and the default `base` model were run end to end; `medium` was not.
   There is still no word-error-rate benchmark against a human transcript -- the fixture asserts
   keyword presence (and the captured output shows the exact expected sentence), not WER.
3. The first run downloads the CTranslate2 model from HuggingFace (network dependent). That is a
   model download, not an API key; with a cached model the verifier runs offline. Model inference
   is device/network dependent on a fresh host: if `faster-whisper` cannot be installed or the
   model cannot be fetched, `verify_audio.py` still builds and its orchestration/output seams are
   tested through the injected fake, but that host has no genuine transcription evidence until
   `python3 -m pip install -r requirements-verify.txt` succeeds and the model is cached.
4. Dropped-frame detection reports holes in the container packet timeline, measured from ffprobe
   PTS/duration. The detector is tested against a synthetic gap and injected ffprobe packet
   documents; no real Opus artifact with a deliberately missing packet was produced, so the
   zero-drop result on the fixture is a clean baseline, not a corruption-recovery test.
   OpusHead parsing still depends on ffprobe's hex-dump layout, but an unknown layout now fails
   loudly with `AudioProbeError` (CLI exit 3) instead of silently reporting
   `opus_input_rate_hz: 0`; the dependency and its reason are in ADR 0001.
5. The default `int8` CPU compute type was verified on this aarch64 host only; GPU/CUDA paths and
   other architectures were not exercised.
6. Ticket 09 remains marked `approved-provisionally`. The human explicitly invoked this task in
   tonight's flow, so the build proceeded without re-opening the canonical state-model decision;
   no ticket 01-08 or 10 file was modified.

## Face-up desk mode (AUD-002-02)

The desk-trigger mode in the one settings record is the only owner of the face-up choice.
`FACE_DOWN_ONLY` (default) keeps the v0.0.1 rules unchanged: gravity Z <= -8.5 m/s^2, proximity
NEAR/0.0 cm and variance < 0.05 m/s^2 over at least 3.0 s. `FACE_UP_DESK` substitutes a complete
rule set: gravity Z >= +8.5 m/s^2, lateral acceleration <= 3.5 m/s^2, proximity FAR/unblocked,
light >= 10 lux and variance < 0.03 m/s^2 continuously for at least 4.0 s. Light and lateral values
flow from `TYPE_LIGHT` and the accelerometer through `PostureSensorSampler` into `SensorReading`;
a device with no light sensor reports 0 lux and therefore cannot satisfy the face-up guard.
Pause/resume/finalize uses the same settings-selected debounce window (15/30/60 s) in both modes,
and the recorder/haptic effects are identical.

The face-up guard values are injected as domain events (`OrientationEvent.FACE_UP`,
`LateralAcceleration`, `AmbientLight`, `ProximityEvent.EXPOSED`, `MotionVariance`), so each is
independently observable at the pure `DebounceStateMachine.onEvent` seam. `FaceUpDeskModeTest`,
`FaceUpFusionTest` and `FaceUpSettingsWiringTest` are JVM-only observations — no device or
emulator, no real sensor, no real light value was measured. The face-down stillness-wait conflict
(3.0 s in the spec vs 5 s in INTENT.md) remains a human decision; no face-down constant changed.

## Transit motion guard (AUD-002-03)

The guard is a fourth settings-derived policy injected once into the same pure domain engine.
`ActivityEvent` is a value event with six kinds; `WALKING`, `RUNNING`, `ON_BICYCLE` and
`IN_VEHICLE` are transit, `STILL` and `UNKNOWN` are not. With the guard on, transit is checked
before either posture rule set: it blocks IDLE → RECORDING even when the phone is flat, covered
and still, and it suspends an active RECORDING immediately even when no posture lift event was
delivered. The suspend reuses the single existing PAUSE/finalize path, so the debounce window
governs transit the same way it governs a lift, and the pre-transit segment is the only one banked
into `SessionMetadata`. With the guard off the entire `ActivityEvent` branch is inert.

The production source is `activityrecognition/ActivityRecognitionProducer`: it registers on
`SensorManager` for linear acceleration (with an accelerometer fallback) and, when motion access
is granted, the step detector. `ActivityHeuristic` turns a two-second window of those numbers into
STILL / WALKING / RUNNING / ON_BICYCLE / IN_VEHICLE with documented thresholds and dispatches each
classification as an `ActivityEvent` when it changes, re-asserting a continuing one at most once
per second through the service's existing public `dispatch(DomainEvent)` seam. That re-assertion
re-latches the guard after finalization when the trip is still in progress. The service creates
the producer only while the stored guard is on and activates it only while armed; it is absent and
inert when off, requests no permission itself, and emits nothing on a device with no usable motion
sensor. No Play Services, cloud service or proprietary SDK is involved.

`ACTIVITY_RECOGNITION` is declared in the manifest but is requested at runtime only from
`SettingsActivity`, only when the user switches the guard on and only after a contextual
explanation dialog is confirmed. That screen is the single writer of the preference and stores
the guard as `checkbox && permission granted`, so denial leaves the guard off and needs no gate in
any other module. Cancelling or backing out of the explanation requests nothing. Desk capture
needs no motion access and is unaffected by a denial.

Verified on this host (JVM/Robolectric framework observations — NOT device evidence):

- `debounce/TransitMotionGuardTest` (13 pure JVM tests) injects all four transit kinds plus
  STILL/UNKNOWN and observes state, commands, cues and the single metadata write on the
  `onEvent` → `Transition` seam: no new recording while flat and walking, immediate PAUSE while
  still flat, STOP/LONG_BUZZ plus one metadata write at the 30 s boundary with only the
  pre-transit seconds banked, no restart of the window on a repeated event, resume only after a
  fresh still placement inside the window, face-up mode guarded identically, zero effect while
  the guard is off, and — after finalization — a valid desk placement that starts a new session
  with no new activity report while a stale report inside an open suspension still blocks.
- `activityrecognition/ActivityHeuristicTest` (8 pure JVM tests) feeds worked numeric windows and
  checks every documented classification boundary, window pruning and the no-evidence case.
- `activityrecognition/ActivityRecognitionProducerTest` (7 Robolectric tests) registers a real
  producer against Robolectric's `SensorManager`, delivers real `SensorEvent` step/acceleration
  objects, and observes the emitted `ActivityEvent` both at the sink and through the service's
  public seam: all four transit kinds suspend a flat, covered recording, the capture boundary
  finalizes with `pauseCount == 1` and only the pre-transit seconds, a quiet source permits a fresh
  desk session after finalization while a continuing trip re-asserts and stays blocked, and an
  inactive/absent producer registers nothing and never requests a permission.
- `permissions/TransitGuardFrameworkTest` (10 Robolectric tests) observes the real checkbox,
  rationale dialog and permission callback: no request on open or while off, a titled/messaged
  explanation before any request, a request containing only `ACTIVITY_RECOGNITION`, cancel and
  denial both leaving the guard off and other settings/service arming still usable, grant
  persisting the guard, no request when disabling, and the stored flag reaching the service's
  domain so an injected WALKING event suspends only when the guard is on.

Finalization clears the last transit classification with the session: after a transit finalization
a valid desk placement starts a fresh recording without a new STILL report, while inside an open
suspension the last report still blocks a new recording. A producer still in transit re-asserts
within one second, so a continuing trip re-latches the guard after any finalization; a quiet
source leaves the latch clear. Spec line 215 says the prompt "must be
integrated into the existing permission onboarding flow only if the user enables the Activity
Transit Guard"; this build follows that flow's existing pattern (`PermissionChecks`, a rationale
`AlertDialog`, `requestPermissions`, `onRequestPermissionsResult`) but triggers it from Settings
at the moment of enable, as ticket 03's first checkbox requires. The two phrasings differ on
trigger point and are recorded here rather than silently reconciled; the human action is also
filed in `.scratch/audio-lifelog-v002/build-summaries/03-permission-prompt-placement-decision.md`.

Not verifiable on this host: no device, emulator or Google Play Services binary was present. The
Robolectric test delivers real `SensorEvent` objects to the producer through a `SensorManager`
shadow — that is framework evidence, not physical motion; real sensor cadence, OS permission-dialog
rendering and on-device latency remain unverified. No audio content was inspected — the
"walking noise excluded" claim is a capture-boundary/metadata result (PAUSE at the producer-driven
transit event, STOP at debounce expiry, metadata duration covering only the pre-transit segment),
not a recorded-file measurement. The default OFF value implements ticket 01's criterion 4; the
spec's ENABLED value and this ticket's own "defaults to on" checkbox are quoted verbatim in
`.scratch/audio-lifelog-v002/build-summaries/03-transit-default-decision.md` and left as an
explicit human decision.

## Optional Wi-Fi whitelist (AUD-002-04)

The filter is off with an empty allowed list on a fresh install. `SettingsActivity` is the only
requester of `ACCESS_FINE_LOCATION`: switching the filter on first shows a contextual explanation,
and a cancel or denial leaves the filter off with the saved list and ordinary offline desk
recording intact. With the filter off the app makes no runtime location request at all and no
network callback is registered. `ACCESS_FINE_LOCATION` and the normal `ACCESS_WIFI_STATE` are
declared; no `INTERNET` permission, cloud service, analytics or proprietary SDK is added.

The production network source is `wifi/WifiNetworkObserver`: it registers a real
`ConnectivityManager.NetworkCallback` for Wi-Fi networks while the stored filter is on and the
service is armed, reads the SSID locally through `WifiSsidReader`, and dispatches a
`NetworkFilterEvent` through `LifelogForegroundService.dispatch(DomainEvent)` — the same public
seam tests use. An SSID that cannot be read (including a revoked location grant) is reported as a
disconnect, never as an allowed network. The observer emits only on change; the domain keeps a
still-whitelisted network latched across session finalization, because connectivity is a steady
condition rather than a sporadic activity classification.

In the pure domain the guard is checked before either posture rule set. With the filter on, a
non-whitelisted network or a disconnect disarms an IDLE app immediately, and suspends an active
session through the existing PAUSE → debounce → STOP/metadata path (15/30/60 s from settings).
Arming after such a disarm is explicit; connecting to a whitelisted network alone does not re-arm
the app. Turning the master toggle off saves the filter as off without clearing the SSID list and
signals the running service (`ACTION_SETTINGS_CHANGED`), which applies only the Wi-Fi half of the
stored record to the live session; the other arm-time policies do not change mid-session.

Verified on this host (JVM/Robolectric framework observations — NOT device evidence):
`debounce/WifiWhitelistGuardTest` (12 pure JVM tests) injects network value events at
`DebounceStateMachine.onEvent` and observes state, commands, cues and the single metadata write;
`wifi/WifiNetworkObserverTest` (9 Robolectric tests) registers the real observer against
Robolectric's `ConnectivityManager` and `WifiManager` shadows and drives the real callback through
the service seam, including finalize at the debounce boundary and the immediate master toggle;
`permissions/WifiWhitelistFrameworkTest` (11 Robolectric tests) drives the real checkbox, rationale
dialog, permission callback and one-tap Add-current-network button and reads persistence through a
fresh repository. No router, location fix or OS dialog was present. The documentation conflicts on
prompt placement, reconnect arming and story numbering are quoted verbatim in
`.scratch/audio-lifelog-v002/build-summaries/04-*-decision.md` and left to a human ruling.

## Workstation ingestion receiver (AUD-002-05)

`ingestion_server.py` is a standalone local FastAPI/Uvicorn daemon. It is the same
process-independent receiver for every later phone-sync ticket: no phone, router,
cloud service or API key is needed to run or test it.

Start it with a local pre-shared token (the daemon refuses to start without one):

```
export LIFELOG_TOKEN='a-local-secret-shared-with-the-phone'
/usr/bin/python3 ingestion_server.py --host 0.0.0.0 --port 8765
```

`--port` and `LIFELOG_PORT` override the default 8765; `--host` / `LIFELOG_HOST`
default to `0.0.0.0` so a phone on the LAN can reach it. `--staging-dir` /
`LIFELOG_STAGING_DIR` default to `~/Lifelog/Ingestion/Staging`, and
`--transcripts-dir` / `LIFELOG_TRANSCRIPTS_DIR` to `~/Lifelog/Transcripts`.
`--model` / `LIFELOG_MODEL` selects the `verify_audio.py` model (`base` default).
The token is deliberately not a CLI flag, so it never appears in a process listing.

Upload contract: multipart `POST /api/v1/sessions/upload` with parts `audio`
(`.opus` or `.m4a`) and `metadata` (`.json`), plus headers
`X-Lifelog-Token`, `X-Lifelog-SHA256` (hex digest of the audio bytes),
`X-Lifelog-Metadata-SHA256` (hex digest of the companion JSON bytes) and
`X-Lifelog-Session-ID`. A wrong token returns 401; a missing, malformed or
mismatched digest for either part returns 400 before any session directory is
created, so a rejection cannot leave a partially staged session. Only after
BOTH digests match are the bytes renamed into `<staging>/<session_id>/` and the
audio handed to `verify_audio.py --json`; a timestamped transcript document is
written under `<transcripts>/<session_id>-<UTC-timestamp>.json`. The success
body echoes both verified digests:
`{"status": "verified", "sha256": "<audio>", "metadata_sha256": "<metadata>"}`.
A transcription backend failure is logged to stderr but does not turn a verified
upload into a retryable 5xx. Dispatch completes before the response; the spec's
"asynchronous" wording and the ticket's observable-outcome wording are quoted verbatim in
`.scratch/audio-lifelog-v002/build-summaries/05-dispatch-timing-decision.md`.
See `.docs/adr/0002-ingestion-receiver-seams.md` for the seams and decisions, and
`.scratch/audio-lifelog-v003/build-summaries/10-receiver-dual-digest-decision.md`
for the verbatim audio-only-versus-dual-digest conflict.

mDNS advertisement uses `_lifelog._tcp.local.` and is enabled by default;
`--no-advertise` or `LIFELOG_ADVERTISE=0` disables it. `zeroconf` is declared in
`requirements-ingestion.txt` but is **optional at runtime**: on this host it is
absent, so the daemon starts, serves uploads, prints one warning and skips
advertisement. No mDNS registration or discovery on a live LAN is claimed here —
the tests prove the production registration call through a fake zeroconf module.
The service-type spelling difference between the spec's decision and User Story
20 is recorded in `.scratch/audio-lifelog-v002/build-summaries/05-service-type-notation-decision.md`;
the single-digest-versus-per-file-checksum ambiguity is recorded in
`05-digest-scope-decision.md`. Ticket 10's dual-digest receiver ruling and the
verbatim source conflict are in
`.scratch/audio-lifelog-v003/build-summaries/10-receiver-dual-digest-decision.md`.

## Sync transport seam (AUD-002-06)

`com.audio.lifelog.sync` is the phone-side delivery path; every Android entry point lives in
`app/src/main`, not only in tests. `SyncTransport.upload(UploadRequest)` is the abstract client
seam. `HttpSyncTransport` is the one production adapter: a multipart POST to
`/api/v1/sessions/upload` with `X-Lifelog-Token`, `X-Lifelog-SHA256` (audio),
`X-Lifelog-Metadata-SHA256` (companion JSON) and `X-Lifelog-Session-ID`. Only a 200 response with
`{"status":"verified","sha256":"<computed audio digest>","metadata_sha256":"<computed metadata digest>"}`
can move a part to `SYNCED`. A wrong or missing companion digest, a mismatched audio digest, any
other response, a timeout or a 5xx after the bounded retry budget marks it `FAILED`. The receiver
now echoes both digests (v0.0.3 ticket 10); against the older v0.0.2 receiver the phone fails
closed rather than claiming a verified metadata transfer. The state is persisted per finalized
part by `SharedPreferencesSyncStateStore` so the badge and pruning tickets can read it after a
process restart.

`SyncCoordinator` owns target resolution, per-file SHA-256, bounded retry (three attempts, linear
backoff, timeout and 5xx only) and state mutation. It takes the whole `Settings` record: the
default workstation address is `AUTO_MDNS`, a manual host/port overrides discovery, and the
pre-shared token defaults to empty so an unconfigured device fails closed. The local pre-shared
token, workstation address and 48-hour retention all live in the same settings record and screen.
The `INTERNET` permission is declared for this local-network path only; no account, analytics,
telemetry or proprietary SDK is introduced, and no permission is requested at runtime for it.
The mDNS resolver and periodic worker are supplied by the next ticket (AUD-002-07).

Evidence is JVM/Robolectric only: `SyncCoordinatorTest` uses a fake transport at the public seam
(retries, timeout, 5xx, hash mismatch, 200 state mutation, metadata integrity);
`HttpSyncTransportTest` observes the production adapter through a fake HTTP connection;
`SharedPreferencesSyncStateStoreTest` is a Robolectric observation of durable state. No phone,
router, live workstation or device result is claimed. The source conflicts (INTERNET declaration
versus ticket 01's earlier test wording; per-file checksum versus the single-digest receiver
contract; durable state store versus the spec's "update of metadata to SYNCED" wording) are quoted verbatim in
`.scratch/audio-lifelog-v002/build-summaries/06-internet-permission-decision.md`,
`06-digest-scope-decision.md` and `06-sync-state-location-decision.md` and left to a human.

## Nightly offload worker (AUD-002-07)

`com.audio.lifelog.offload` is the automatic overnight path; all production scheduling,
constraints and discovery live in `app/src/main`, never only in tests. `LifelogApplication`
installs one unique periodic request on every launch with `ExistingPeriodicWorkPolicy.KEEP`.
`OffloadSchedule` specifies a 24 h cycle, `setRequiresCharging(true)`, `UNMETERED` network and a
15 min linear backoff; `WorkManagerOffloadScheduler` is the only translation to platform types.
WorkManager constraints are the OS-enforced guard against dispatch on battery or mobile data;
that guard is specified and packaged here but is not device-verified in this run. It re-reads the whole
`Settings` record on every run, so changing the nightly-sync toggle needs no re-install.

Each run skips finalized parts already `SYNCED` (via `SyncStateStore.all()`), resolves a receiver
only when work is pending, and hands each unsynced audio + companion JSON pair to the task-6
`SyncCoordinator`. A part is marked Synced only after a 200 `verified` response whose digest
echoes the computed audio checksum. `NsdServiceResolver` discovers `_lifelog._tcp` with a bounded
5 s wait; a complete manual host/port override takes precedence and bypasses discovery. An
unresolved automatic target fails closed. Retention stays in the one settings record; ticket 09
adds pruning to this same run (see below).

Evidence is JVM/Robolectric only: `NightlySchedulingTest` observes the injected scheduler spec,
`WorkManagerAdapterTest` observes the real production constraint/backoff mapping without dispatch,
`NightlyOffloadRunTest` observes the run through a fake resolver, fake transport, injected clock
and injected sleeper, and `SharedPreferencesSyncStateStoreTest` observes the new enumeration.
No real overnight wait, charging state, Wi-Fi metering, mDNS responder, socket, workstation or
device was used. The service-type notation, pruning/Sync-Now scope, "marked Synced" and
companion-digest source conflicts are quoted verbatim in
`.scratch/audio-lifelog-v002/build-summaries/07-service-type-notation-decision.md`,
`07-offload-scope-decision.md`, `07-sync-state-location-decision.md` and
`07-companion-digest-decision.md`, and left to a human.
See `.docs/adr/0004-nightly-offload.md` for the seams and decisions.

## Sync Now and dashboard status (AUD-002-08)

Every finalized part in the audit list carries a badge mapped from the durable `SyncStateStore`
record by `SyncBadge`: Pending (also when no record exists), Synced or Failed. The badge has a
content description for screen readers. Selecting a part shows its optional context tags — network
name, orientation mode and battery impact — read from the companion JSON; absent or blank values
are labelled "Not captured" and are never guessed.

The Sync Now button starts one immediate one-time offload. `ManualSyncSchedule` asks only for a
CONNECTED network, no charger, the same 15 min backoff and the *same* `NightlyOffloadWorker`
class, so the task-7 worker still owns the single production graph (transport, retry budget,
clock, sleeper, resolver, coordinator and skip-synced filter). A `manual` input flag bypasses only
the nightly-enabled setting; checksum verification and the 200 `verified` gate are unchanged.
WorkManager completion is observed by request id and the same controller re-reads the store, so
the badge updates without recreating the screen. The one-time request uses `REPLACE`, so a tap
always enqueues a fresh id that can be watched.

Evidence is JVM/Robolectric only: `SyncBadgeTest` maps all three states, `DashboardControllerTest`
drives the injected `SyncNowCommand` and reads the badge from injected state,
`ManualSyncSchedulingTest` observes the real one-time `Constraints`/worker/input mapping and the
command seam, `NightlyOffloadRunTest` proves the manual override still needs a verified transfer,
`FinalizedSessionScannerTest` reads real metadata files, and `AuditDashboardActivityTest` observes
the real rows, context panel and button click. No emulator, touch screen, live LAN, real WorkManager
dispatch or device result is claimed. The context-tag producer belongs to a later backend decision
and the brief's "US 29–32" pointer conflicts with the spec's stories 25–27; both are quoted in
`.scratch/audio-lifelog-v002/build-summaries/08-context-tags-producer-decision.md` and
`08-user-story-numbering-decision.md`. See `.docs/adr/0005-sync-now-and-dashboard-status.md`.

## Retention pruning (AUD-002-09)

The retention setting stays in the one `Settings` record and screen: 24 hours, 48 hours (default)
or manual-only. `RetentionPruner` runs inside `NightlyOffloadRun`, before the nightly-enabled gate,
so the periodic worker and Sync Now reclaim storage even when nothing is left to upload. It uses the
durable `SyncStateStore.all()` enumeration and the verification timestamp written by
`SyncCoordinator`: only a `SYNCED` part whose age reaches the chosen window is eligible. PENDING and
FAILED parts are never pruned; `MANUAL_ONLY` is a no-op. `SYNCED` is terminal — a later transient
failure cannot demote an already-verified part, and a malformed stored `SYNCED` row reads as
PENDING rather than authorising deletion.

The audio file is deleted first, then the companion JSON is rewritten atomically with an explicit
`audio_pruned: true` flag and every recorded field intact. A later pass repairs a missing flag
without rewriting an already-flagged record, so pruning is idempotent in both effects and bytes.
The audit screen keeps the historical row and shows "Audio pruned" (with a matching content
description) instead of "Synced"; it never offers playback of removed audio, and deleting the row
removes only the remaining JSON. Pruned rows are skipped by the offload pass.

Evidence is JVM/Robolectric only: `RetentionPrunerTest` observes real file effects with an injected
clock; `NightlyOffloadRunTest` proves pruning happens in the one worker path and that unsynced,
failed and already-pruned parts are never re-uploaded; `SyncCoordinatorTest` and
`SharedPreferencesSyncStateStoreTest` cover the terminal-`SYNCED` rule and corrupt-row fallback;
`FinalizedSessionScannerTest`, `SyncBadgeTest`, `DashboardControllerTest`, `SessionDeleterTest` and
`AuditDashboardActivityTest` observe the honest pruned read model. No device, real charging state,
workstation or wall-clock wait was used. The brief's "Decision 5 / stories 33–35" pointer and the
changed `SYNCED` semantics are quoted verbatim in
`.scratch/audio-lifelog-v002/build-summaries/09-spec-pointer-decision.md` and
`09-synced-transition-decision.md`; see `.docs/adr/0006-retention-pruning.md`.

## End-to-end acceptance run (AUD-002-10)

One deterministic command runs the whole v0.0.2 chain and writes real artifacts:

```bash
cd "<this worktree>"
./scripts/acceptance-v002.sh
```

It asserts the zero-bloat defaults and dependency set first, drives face-down, face-up, transit and
network-filter guards through the pure domain seam, carries one unsynced finalized part through
`NightlyOffloadRun` into an on-disk upload bundle, posts those exact bytes to the real ingestion
ASGI app (the production `SubprocessVerificationRunner` and cached `tiny` Whisper model produce a
timestamped transcript), consumes that receiver receipt through `SyncCoordinator` and checks the
dashboard badge changes Pending → Synced. It then re-runs the full Gradle gate and full Python
suite. Every stage writes a log and JSON trace under
`.scratch/audio-lifelog-v002/evidence/acceptance/`; `acceptance-report.json` aggregates the checks
and prints the device-only gaps. The committed speech fixture
`app/src/test/resources/acceptance/part01.opus` was generated once with
`bash scripts/make-verification-fixture.sh app/src/test/resources/acceptance/part01.opus` and
committed; the harness copies that fixed file rather than re-synthesising it. It is a host
ffmpeg/flite artifact, not an Android `MediaRecorder` recording.

Evidence boundary: JVM/Robolectric framework observations plus an **in-process ASGI** receiver
with real local inference. No device, live socket, router, mDNS responder, workstation on the LAN,
cloud account or proprietary SDK is used or claimed. Real sensors, real mDNS, a real Wi-Fi SSID
and permission dialogs, real WorkManager dispatch and a real phone-to-workstation transfer remain
device-only; the exact commands to close each are in the script's final output and in
`.scratch/audio-lifelog-v002/build-summaries/10.md`. The standalone Python suite does not
discover the acceptance relay (`tests/acceptance_chain.py` is not named `test_*.py`), so
`python3 -m unittest discover -s tests -v` stays self-contained.

