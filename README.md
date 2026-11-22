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

Unit tests run with `./gradlew testDebugUnitTest`. Two suites use Robolectric to observe the
real Android framework on the JVM: `OnboardingDialogTest` (battery dialog display and button
behaviour) and `ForegroundNotificationTest` (channel importance, ongoing flag, foreground
notification posting). Robolectric's bundled Conscrypt has no aarch64 JNI, so those suites are
annotated `@ConscryptMode(OFF)` — BouncyCastle alone is used on this host.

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
- The battery-exemption prompt is consumed only by "Allow". "Later", back and outside taps
  defer it so a later onboarding pass can ask again.

## Evidence status for AUD-001-01

Verified here: `assembleDebug` produces the APK; 16 JVM/Robolectric tests pass, including
dialog display, "Later" and back deferral, "Allow" once-only consumption, channel `IMPORTANCE_LOW`,
`FLAG_ONGOING_EVENT`, notification posting and the POST_NOTIFICATIONS-denied stop path.
The deferral tests were first run against a temporary any-dismissal implementation of
`FirstRunGate.recordBatteryPromptResponse` and failed (`FirstRunGateTest.java:59`), then passed
after the acceptance-only fix — the red/green pair for the reported defect.
"Allow" records acceptance intent when the exemption screen is launched; the Settings API does
not reliably report whether the user finally granted the exemption, so that is verified on a
device rather than claimed here.

Not verifiable on this host (no device, no emulator, no system image, only API 34 platform):

1. Install/launch on API 31, 32 and 33 — requires those SDK platforms plus a device or
   emulator: `adb devices -l`, then `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
2. The system `RECORD_AUDIO`/`POST_NOTIFICATIONS` runtime dialog and a real denial outcome —
   Robolectric grants permissions directly and does not show OS dialogs. With a fresh install:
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
