# Nothing OS Glyph Matrix SDK Research (`#111`)

> **Status:** Research complete (primary-source findings from `Nothing-Developer-Programme/GlyphMatrix-Developer-Kit`). Implementation remains **blocked on hardware & proprietary AAR** — do **not** commit `GlyphMatrixSDK.aar` to this repository.

## 1. Official SDK Distribution & Licensing

- **Repository:** `Nothing-Developer-Programme/GlyphMatrix-Developer-Kit`
- **Artifact:** `glyph-matrix-sdk-2.0.aar` placed manually in `android/app/libs/glyph-matrix-sdk-2.0.aar` (gitignored; `build.gradle` also accepts `libs/GlyphMatrixSDK.aar` as a legacy fallback name).
- **License:** Governed by Nothing's proprietary **Glyph SDK EULA** (not MIT/Apache). Unauthorized redistribution of the compiled `.aar` is prohibited, so open-source repos and CI builds **must not** commit the AAR.
- **CI-safe integration strategy:**
  1. Keep `GlyphHardwareSink` / `NoOpGlyphHardwareSink` as the public domain seam.
  2. When building locally or on a private signing runner with the AAR present, attach via conditional `implementation files(glyphSdkAar)` in `android/app/build.gradle` (so the AAR is packaged into the APK for real hardware runs; public CI stays unaffected because the AAR is gitignored).
  3. On standard public CI and non-Nothing devices (Pixel, Samsung, etc.), `GlyphHardwareFactory.isSdkPresent()` returns `false` and falls back to `NoOpGlyphHardwareSink.INSTANCE` with zero crash or startup overhead.
  4. Prefer `Common.getDeviceMatrixLength()` and `Glyph.DEVICE_*` constants when the SDK is linked; return `NoOpGlyphHardwareSink.INSTANCE` for unrecognized devices instead of assuming Phone (4a) Pro.

## 2. Supported Hardware & Device IDs

| Device | GDK Constant | Matrix Geometry | Input Support |
|---|---|---|---|
| Nothing Phone (3) | `Glyph.DEVICE_23112` | `25×25` (489 LEDs, 68-LED outer rim) | Full Glyph Button + Toy + AOD |
| Nothing Phone (4a) Pro | `Glyph.DEVICE_25111p` | `13×13` (137 LEDs, 36-LED outer rim, ~57% larger physical area, up to 3,000 nits peak) | AOD-focused (no active touch Glyph button on some variants) |

### Brightness & In-App Slider Findings
- **`GlyphMatrixObject.Builder`:** documents an 8-bit `0..255` range.
- **Raw frame arrays (`setMatrixFrame(int[])` / `setAppMatrixFrame(int[])`):** Phone (4a) Pro stock apps/toys use wider PWM values (commonly `0..2047`, 11-bit; kernel drivers up to `0..4095`).
- **In-app brightness slider (`Settings → Glyph brightness`, `1..100%`, default `15%`):** **100% feasible** because every rendered frame directly scales non-zero LEDs inside `[1, MAX_PWM_DISCREET]` (or `[1, MAX_PWM_AOD]` in AOD). Nothing OS's global Glyph brightness slider can still cap peak physical output externally.
- **Motion design (dynamic, ultra-dim):**
  - `DISARMED`: strictly `0` PWM across all LEDs.
  - `RECORDING`: calm outer-edge **snake trail** (`12` consecutive perimeter LEDs, advancing clockwise 1 dot every `3.0 s` — 108 s/lap on Phone 4a Pro, 204 s/lap on Phone 3).
  - Start / Stop transitions: transient expanding/contracting **water-drop ripple** (`~600 ms`, 6 frames) rather than persistent steady-state stop/start icons.

## 3. Required `GlyphMatrixManager` Lifecycle

Implemented CI-safely via `java.lang.reflect.Proxy` inside `GlyphHardwareFactory.ReflectiveGlyphHardwareSink` (zero compile-time dependency on the proprietary AAR):

1. Obtain `GlyphMatrixManager.getInstance(applicationContext)`.
2. Call `init(GlyphMatrixManager.Callback)`.
3. Buffer the latest frame pushed while disconnected.
4. Inside `onServiceConnected(ComponentName)`, call `register(deviceId)` (`Glyph.DEVICE_23112` or `Glyph.DEVICE_25111p`, resolved reflectively) and flush the buffered frame.
5. Prefer **`setAppMatrixFrame(int[])`** for foreground app rendering so it never conflicts with active system-level Glyph Toys (falling back to `setMatrixFrame(int[])` on older SDKs).
6. Handle `onServiceDisconnected(ComponentName)` by pausing direct pushes and re-buffering.
7. Call `turnOff()` (or zero-frame fallback) + `closeAppMatrix()` (optional) + `unInit()` cleanly on `close()`.

## 4. Glyph Toy Service & Always-On Display (`EVENT_AOD`)

- **Manifest permission & API key:**
  - `<uses-permission android:name="com.nothing.ketchum.permission.ENABLE" />` (declared in `AndroidManifest.xml`).
  - `<meta-data android:name="NothingKey" android:value="${nothingKey}" />` inside `<application>` (defaults to `"test"` via Gradle `manifestPlaceholders`, overridable via `-PnothingKey` / `LIFELOG_NOTHING_KEY`). Note: API key restriction is removed on Android 16 (API 36+) when targeting API 36+.
- **Service declaration & action (confirmed against `Nothing-Developer-Programme/GlyphMatrix-Developer-Kit`):**
  - Intent filter action **must** be **`com.nothing.glyph.TOY`** (not `com.nothing.glyph.action.TOY`, which prevents Nothing OS from discovering the toy in *Settings → Glyph Interface → Glyph Toys*).
  - Do **not** gate the `<service>` with `android:permission="com.nothing.ketchum.permission.ENABLE"` (only declare `<uses-permission>` at manifest root).
  - Required/recommended metadata keys:
    - `com.nothing.glyph.toy.name` (`android:resource="@string/app_name"`)
    - `com.nothing.glyph.toy.summary` (`android:resource="@string/glyph_toy_summary"`)
    - `com.nothing.glyph.toy.image` (`android:resource="@mipmap/ic_launcher"`)
    - `com.nothing.glyph.toy.aod_support` (`android:value="1"` enables Always-On Glyph Toy)
  - `com.nothing.glyph.toy.longpress` is intentionally omitted because Phone (4a) Pro (`DEVICE_25111p`) has no Glyph Touch hardware and is AOD-only.
- **Event delivery via `Messenger`/`Handler`:**
  - `LifelogGlyphToyService.resolveProtocol(...)` resolves official `GlyphToy.MSG_GLYPH_TOY`, `GlyphToy.MSG_GLYPH_TOY_DATA`, `GlyphToy.EVENT_CHANGE`, `GlyphToy.EVENT_ACTION_DOWN`, and `GlyphToy.EVENT_AOD` reflectively when the AAR is present, falling back to documented defaults in CI.
  - **`EVENT_AOD` cadence:** Fires approximately **once per minute** when selected under *Settings → Glyph Interface → Flip to Glyph → Always-on Glyph Toy*. Do **not** run continuous high-FPS animation loops while in AOD mode; render a static low-PWM status frame (`≤ 240/2047` PWM) per tick and strictly `0` PWM when `DISARMED`.
- **Foreground recording interaction:** Rear button long-press events must continue delegating through `LifelogCommands` so API 34+ `FOREGROUND_SERVICE_TYPE_MICROPHONE` permission checks are always enforced.

## 5. Gaps & Next Steps (Hardware Verification Required)

Cannot be verified on headless Linux CI (`NOT EXECUTED (OS/hardware gap)`):
1. Obtain `glyph-matrix-sdk-2.0.aar` under Nothing's EULA into a local/gitignored `android/app/libs/`.
2. Confirm exact `GlyphToy.*` constant integer/string values and `GlyphMatrixFrame` API signatures against the downloaded AAR version.
3. Implement `GdkGlyphHardwareSink` behind an optional Gradle source set/flavor (zero impact on public CI builds).
4. Execute physical runbook `UX-HW-02` in `.docs/standards/UI_QA_CHECKLIST.md` on Nothing Phone (3) and Phone (4a) Pro (PWM brightness, `DISARMED` zero-glow check, `EVENT_AOD` thermal/battery drain over 8h desk session, Flip-to-Glyph handoff).
