# UI/UX QA Checklist & Agent Tracking Scorecard

Persistent single-source scorecard for agents and reviewers verifying **ease of use, intuitiveness, live visual feedback, accessibility, and Apple × Braun × Nothing visual craft**. Cross-linked from [DESIGN.md](../DESIGN.md).

**Status key:**
- `PASS` — implemented and verified by automated test on this branch.
- `PARTIAL` — exists, but has a documented visual/UX gap to close.
- `MISSING` — not yet built; tracked explicitly so agents never assume it works.
- `NOT EXECUTED (OS/hardware gap)` — requires physical device or native OS runner.

---

## 1. Audio Playback & Voice Waveform Feedback

| ID | User-Facing Expectation | Desktop | Android | Automated Seam / Next Action |
|---|---|---|---|---|
| UX-AUD-01 | **Playing vs. paused visual cue** — clearly shows when audio is actively playing (active indicator, play/pause toggle state, calm status copy, no jargon header overwrite). | `PASS` | `PASS` | Desktop uses `createAudioPlayer` (`Play`/`Pause` toggle with `aria-pressed`, live `role="status"` dot + `Ready`/`Playing`/`Paused`/`Finished`/`Unavailable`, pulsing playhead; persists across tab switches). Android uses dedicated `playback_state_dot`, live `playback_state_label`, muted `playback_codec_label`, and calm `dashboard_status` (`AuditDashboardUiQaTest`, `DashboardControllerTest`, `desktop/tests/views_a11y_ux.test.mjs`). |
| UX-AUD-02 | **Voice waveform visualization** — shows real amplitude waveform from the recording (distinguishing speech vs. silence) with played vs. remaining progress fill. | `PASS` | `PASS` | Desktop uses pure `desktop/src/core/waveform.js` (`computeWaveformPeaks` + global-normalized `mergeChannelPeaks`) fed by `AudioContext.decodeAudioData` over PR #105's `get_session_audio_bytes` IPC (`media-src 'self' blob:;` CSP), with honest flat baseline when decoding is unavailable. Android uses `WaveformScrubView` + `WaveformEnvelope` + `MediaCodecWaveformDecoder` (`WaveformEnvelopeTest`, `AuditDashboardUiQaTest`, `desktop/tests/waveform.test.mjs`). Never draws fake random bars. |
| UX-AUD-03 | **Interactive scrubbing & tabular time** — drag/keyboard scrub updates `m:ss / m:ss` smoothly in `tabular-nums` with crisp tactile ticks on mobile. | `PASS` | `PASS` | Desktop provides `role="slider"` (`ArrowLeft`/`ArrowRight` ±5s, `Home`/`End`, `Space`/`Enter`, pointer click) and `.tabular` `m:ss / m:ss` (`h:mm:ss` ≥ 1h). Android formats `m:ss / m:ss` with `fontFeatureSettings="tnum"`, native `SeekBar` semantics, and 5s tactile ticks. |
| UX-AUD-04 | **Safe playback errors** — missing/corrupt audio surfaces an actionable plain-English message without crashing or leaving controls stuck. | `PASS` | `PASS` | Desktop surfaces `role="alert"` errors in `--live` ink with retryable Play control and clean `URL.revokeObjectURL` disposal; backend enforces extension allowlist, traversal/symlink rejection, and 64 MB cap (`storage.rs`). Android `DashboardUi.showError(...)` renders `#C40014` WCAG AA error ink, sets `playback_state_label` to `"Audio pruned"`/`"Unavailable"`, disables `pause_button`, and clears stale errors when playback resumes. |

## 2. Ease of Use, Intuitiveness & State Honesty

| ID | User-Facing Expectation | Desktop | Android | Automated Seam |
|---|---|---|---|---|
| UX-FLO-01 | **Content first on launch** — users land directly on recordings & notes (`Inbox` / `All Notes` / `Needs Retry`), with calm onboarding when empty. | `PASS` | `PASS` | `desktop/tests/views_a11y_ux.test.mjs`, `MainControlHubTest`. |
| UX-FLO-02 | **Zero stale selection on search/filter** — searching or switching folders never keeps a hidden recording open in the reading pane. | `PASS` | `N/A` | `desktop/tests/store.test.mjs` (`selectActiveSession`). |
| UX-FLO-03 | **Live progress & duplicate-click guard** — `Transcribe`, `Summarize`, `Test Connection`, `Save`, `Check for Updates`, and `Check Tool Updates` disable while running and display active verbs (`Transcribing…`, `Summarizing…`, `Checking…`). | `PASS` | `PASS` | `desktop/tests/views_a11y_ux.test.mjs`, `desktop/tests/settings_ai_tools.test.mjs`, `desktop/tests/store.test.mjs`. |
| UX-FLO-04 | **Actionable error recovery** — clipboard copy, folder reveal, token reset, storage picker, playback, and AI probe failures show clear messages instead of silent failure. | `PASS` | `PASS` | `desktop/tests/views_a11y_ux.test.mjs`, `AuditDashboardUiQaTest`, `DashboardControllerTest`. |
| UX-FLO-05 | **Destructive action confirmation** — `Reset Key` requires a two-step click; session delete requires confirmation dialog. | `PASS` | `PASS` | `desktop/tests/views_a11y_ux.test.mjs` (`Reset Key`), `AuditDashboardActivity.confirmDelete`. |
| UX-FLO-06 | **Plain-English copy** — zero engineer jargon (`Incoming`/`Processing`/`Archive`, `cert_sha256`, `WF · MO · PO`) on primary surfaces; technical credentials stay under *Connection details*. | `PASS` | `PASS` | `tests/unit/test_ui_qa_gate.py`, `desktop/tests/store.test.mjs`. |
| UX-FLO-07 | **True microphone honesty (room-distance readability)** — `DISARMED` renders all rear LEDs off (0 PWM); `RECORDING`, `IDLE`, and `SUSPENDED` have distinct form-only silhouettes on the rear 137-LED & 489-LED Glyph Matrix, while on-screen surfaces show clean typographic status + micro-dots with zero simulated LED matrix. | `PASS` | `PASS` | `desktop/tests/views_a11y_ux.test.mjs`, `GlyphMatrixRendererTest`, `GlyphMatrixFramesTest`, `MainActivityUiQaTest`. |
| UX-FLO-08 | **Live trigger-condition readiness indicators (#112)** — Android Main Control Hub and Settings dry-run dialog show live semantic readiness for all 6 items (`Wi-Fi`, `Motion`, `Desk`, `Still`, `Private`, `Mic`): **green** (`#1A6E30` / `lifelog_accent_synced`) when satisfied, **amber** (`#9A4500`) while waiting/settling, **red** (`#C40014`) when actively blocking, and **neutral** (`#9CA3AF`) when disarmed/optional-off; always paired with `✓`/`✗`/progress text and TalkBack labels (never color alone). | `N/A` | `PASS` | Shared `ConditionReadinessModel` + `ConditionReadinessModelTest`, `MainActivityUiQaTest`, `MainControlHubTest`, `tests/unit/test_ui_qa_gate.py`. |
| UX-FLO-09 | **Transient surface parity — dialogs, popups & dropdowns (#113)** — every Android dialog, popup/list menu, Spinner dropdown, bottom sheet, and floating window renders on `#FFFFFF` (`lifelog_canvas`) with a hairline outline and app radius, matching the rest of the app; zero Material 3 baseline lavender/purple (`#ECE6F0`, `#F3EDF7`, `#E7E0EC`, `#6750A4`) or OEM stock surface tint leaks. | `PASS` | `PASS` | Desktop `.sheet-dialog` uses `var(--canvas)`; Android `ThemeFoundationTest.materialAlertDialogBuilder_usesCanvasWhiteBackgroundNotMaterialLavender` + `applicationTheme_mapsMaterial3ContainerTokensToMonochrome`; `tests/unit/test_ui_qa_gate.py`. Physical device check in `UX-HW-03`. |
| UX-FLO-10 | **Event Log day grouping, observed idle & live duration (#133)** — groups raw store events by local calendar day (newest first, refreshing across local midnight/DST), separates collapsible Recording blocks (`part`/`parts`, live duration to `now` when `RECORDING_NOW`) from compact **Observed idle** spans (bound symbol resource, explicit observed-span bounds, zero dropped events), preserves raw export fidelity, and uses 4dp spacing with TalkBack expand/collapse descriptions. | `N/A` | `PASS` | `EventTimelineGrouperTest`, `EventLogActivityTest` (JVM/Robolectric). Physical device visual/TalkBack verification tracked under `UX-HW-04`. |
| UX-CON-01 | **Phone-to-Desktop connection state visuals** — unmistakably distinguishes `Connected`, `Receiving audio…`, `Waiting for phone`, `Disconnected` / `Offline`, `Connection issue`, and `Local mode` with crisp Quiet Instrument hierarchy (not just a bare 7px dot), `tabular-nums` last-seen/upload text, reduced-motion-safe transfer pulse, dynamic `aria-label` + `role="status"`, and click-to-manage action. | `PASS` | `PASS` | Desktop sidebar uses `.connection-glyph` (6 distinct shapes), state-specific borders/surfaces, pulsing ring under `is-pulsing` paused by `prefers-reduced-motion`, trailing chevron, and dynamic `aria-label` (`desktop/tests/views_a11y_ux.test.mjs`, `tests/unit/test_ui_qa_gate.py`). Android `workstation_link_row` verified in `MainActivityUiQaTest`. |
| UX-GLYPH-05 | **Glyph brightness slider & dynamic rim animations** — `Settings → Glyph brightness` (`1%–100%`, default `15%`) persists cleanly and scales rear PWM ceiling; `RECORDING` lights only the 12-dot outer-rim snake (`3.0 s/dot`, 36/68 LED rim); start/stop emit expanding/collapsing water-drop ripples (`6 × 100 ms`); `DISARMED` stays strictly `0` PWM even at `100%` brightness. Physical visual feel tracked in `UX-HW-02`. | `N/A` | `PASS` | `GlyphMatrixRendererTest`, `GlyphHardwareFactoryTest` (unit contracts pass; physical look/feel remains `NOT EXECUTED` under `UX-HW-02`). |

## 2b. Long-Term Memory (Hindsight) — Desktop Phase 1

| ID | User-Facing Expectation | Desktop | Android | Automated Seam |
|---|---|---|---|---|
| UX-MEM-01 | **Quiet by default** — when Memory sync is disabled and a session has no prior status, no pill or Memory button appears in the Inspector. | `PASS` | `N/A` | `desktop/tests/hindsight_ui.test.mjs`. |
| UX-MEM-02 | **Settings Memory tab & key hygiene** — dedicated **Memory** tab exposes `enabled`, `auto_retain`, `include_transcript`, `include_summary`, `base_url`, `bank_id`, collapsible `Advanced (API key)` (collapsed when unset; expanded when saved to show `Saved for this address` + `Clear Key`), `Test Connection`, and `Save`; raw key never returns over IPC; corrupt config fails loud without overwriting. | `PASS` | `N/A` | `desktop/tests/hindsight_ui.test.mjs`, `desktop/tests/settings_ai_tools.test.mjs`, `hindsight_command_tests` (`src-tauri/src/lib.rs`), `hindsight.rs`. |
| UX-MEM-03 | **Status pill, retry & duplicate-click guard** — Inspector displays `Indexed` / `Pending` / `Sync failed`, `role="alert"` error callout, `Needs Retry` count/filter inclusion, `Indexing…` disabled button during active retain, and `Re-index` after clearing. | `PASS` | `N/A` | `desktop/tests/hindsight_ui.test.mjs`, `desktop/tests/store.test.mjs`. |
| UX-MEM-04 | **Live self-hosted Hindsight server & native WebView** — end-to-end `retain`, `recall`, and `reflect` against a running Hindsight server on macOS/Windows packaged apps. | `NOT EXECUTED (OS/hardware gap)` | `N/A` | Manual verification required with a running Hindsight server. |
| UX-MEM-05 | **Canonical audio metadata mapping & local search** — uploaded (`Incoming`), imported, and processed (`Archive`) sessions persist atomic `audio_metadata.json` (companion context, SHA-256, part offsets, language, `hindsight_document_id`), surface compact metadata lines and expandable `Recording metadata` in `Files`, and match local search queries. | `PASS` | `N/A` | `metadata.rs`, `receiver.rs`, `processor.rs`, `desktop/tests/hindsight_search_ui.test.mjs` (`.agents/qa_logs/hindsight_audio_metadata_qa_20270102.md`). |
| UX-MEM-06 | **Hindsight Recall / Reflect search & original audio jump** — **Ask Memory** stays calm with disabled controls when disabled (`Configure Memory…` link), guards duplicate submits and stale mode responses, displays Recall matches / Reflect synthesized answers with collapsible filters, surfaces honest integrity badges (`Verified audio` / `Unverified local audio` / `Audio checksum mismatch` / `Original audio missing`), and jumps straight to the matching audio part and timestamp offset in the Inspector waveform player (or `Open Notes`). | `PASS` | `N/A` | `hindsight.rs`, `hindsight_search.rs`, `desktop/tests/hindsight_search_ui.test.mjs` (`.agents/qa_logs/hindsight_audio_metadata_qa_20270102.md`). |
| UX-AI-01 | **AI Notes presets, Advanced disclosure & Memory link (#135)** — single Summarization `.settings-card` with `oMLX (Apple Silicon)` / `Ollama` / `LM Studio` / `Custom` presets (case/trailing-slash normalized), `Advanced (Address & API key)` collapsed for known presets (including when switching back from Custom), single-line `Long-Term Memory (Hindsight)` pointer whose `Configure Memory…` button switches to Memory and moves focus to the Memory tab button. | `PASS` | `N/A` | `desktop/tests/settings_ai_tools.test.mjs`. |
| UX-UPD-01 | **Local Tools & Updates card (#135)** — zero background network calls on AI, Memory, and Updates tabs; explicit `Check Tool Updates` queries GitHub Releases **only for configured tools** (active preset-matched `oMLX`/`Ollama` endpoint or Hindsight `enabled`), prunes stale results when tools become unconfigured, restores keyboard focus after re-render, skips drafts and prereleases (`-beta`, `-rc`, `prerelease: true`) while allowing SemVer `+build-meta` tags, falls back on unsafe non-GitHub `html_url`, and maps offline/429 cleanly. | `PASS` | `N/A` | `desktop/tests/settings_ai_tools.test.mjs`, `desktop/src/local_tools.js`. |

## 2c. Phone Metadata Discovery & Day-Grouped List (#131)

| ID | User-Facing Expectation | Desktop | Android | Automated Seam |
|---|---|---|---|---|
| UX-DAY-01 | **Default expand & collapse persistence** — recordings group newest-first (`Today`, `Yesterday`, formatted date, `Earlier`) with the most recent day expanded by default, older days collapsed, manual toggles persisting across refreshes, and the new first bucket auto-expanding if the prior first day empties. | `PASS` | `N/A` | `desktop/tests/views_a11y_ux.test.mjs`, `desktop/tests/store.test.mjs` (`groupRecordingsByDay`, `extractRecordingTimestampMs`). |
| UX-DAY-02 | **Search auto-expand without losing manual state** — typing a search query auto-expands matching days; clearing search restores prior manual expand/collapse choices. | `PASS` | `N/A` | `desktop/tests/views_a11y_ux.test.mjs`. |
| UX-DAY-03 | **`On phone` badge & disabled playback** — metadata-only phone recordings show `↗ On phone` (icon + text, never color alone) and disable Play in the Inspector with a plain-English note until imported. | `PASS` | `PASS` | `desktop/tests/views_a11y_ux.test.mjs`, `PhoneManifestBuilderTest`. |
| UX-DAY-04 | **Day-group keyboard accessibility & reduced motion** — day headers expose `aria-expanded` and `aria-controls` pointing at a live panel `id`, toggle in place without losing focus (and restore focus across re-renders), and disable header transitions under `prefers-reduced-motion: reduce`. | `PASS` | `N/A` | `desktop/tests/views_a11y_ux.test.mjs` (includes `prefers-reduced-motion` assertion on `desktop/src/styles/components.css`). |

## 2d. Phone Sync Queue, Progress & Cancel (#132)

| ID | User-Facing Expectation | Desktop | Android | Automated Seam / Next Action |
|---|---|---|---|---|
| UX-SYNC-01 | **Sync queue banner & split live regions** — persistent monochrome banner shows status copy (`role="status"`, `aria-live="polite"`) separate from the `role="progressbar"` (`aria-live="off"`), file count (`X of Y`), audio-only byte progress, speed, ETA, and respects `prefers-reduced-motion`. | `PASS` | `N/A` | `desktop/tests/views_a11y_ux.test.mjs`, `desktop/src/views/sync_banner.js`, `desktop/src/styles/components.css`. |
| UX-SYNC-02 | **Authoritative cancel & confirmation toast** — Cancel finishes the in-flight upload (kept as `Partial`) and rejects cancelled queued IDs with `409 Conflict` at the upload boundary without writing to `Incoming/`. Cancel-while-waiting returns to `Idle` with a dismissible `"Sync cancelled."` banner toast. | `PASS` | `PARTIAL` | `receiver.rs` (`upload_after_cancel_returns_conflict_and_writes_no_file`), `sync_queue.rs` (`cancel_sets_cancelled_message_and_active_percent_caps_below_100`), `desktop/tests/views_a11y_ux.test.mjs`. Android `SyncCoordinator` remains the push upload owner; polling `/api/v1/phone/sync-command` inside the worker is tracked as a follow-up. |
| UX-SYNC-03 | **Failure terminality, watchdog & duplicate protection** — truncated multipart uploads and client disconnects fail cleanly (drop guard + explicit `field.bytes()` failure), an idle watchdog expires stuck `Downloading` items, and duplicate/retried uploads for completed sessions return `409 Conflict` without overwriting existing audio. | `PASS` | `N/A` | `receiver.rs` (`truncated_multipart_marks_item_failed_and_finalizes_queue`, `audio_plus_metadata_upload_tracks_audio_only_bytes_and_rejects_duplicate`), `sync_queue.rs` (`watchdog_expires_stale_downloading_item_and_finalizes_cancelling`, `size_mismatch_fails_item_instead_of_raising_size_bytes`). |
| UX-SYNC-04 | **Live physical phone pull & native WebView** — end-to-end queued pull on a physical Nothing Phone against packaged `.dmg`/`.exe`/AppImage. | `NOT EXECUTED (OS/hardware gap)` | `NOT EXECUTED (OS/hardware gap)` | Requires physical Android device + native desktop installer. |

## 3. High-Quality Visual Design, Accessibility & Anti-Slop Gates

| ID | Standard | Status | Automated Seam |
|---|---|---|---|
| UX-VIS-01 | **WCAG AA text contrast (≥ 4.5:1)** for Desktop `tokens.css` (`--ink`, `--ink-2`, `--live`, `--amber`, `--ok`) and Android `colors.xml` (`lifelog_ink_*`, `lifelog_accent_*`) across all primary surfaces. | `PASS` | `tests/unit/test_ui_qa_gate.py`. |
| UX-VIS-02 | **Anti-slop layout hygiene** — no dot-grid wallpaper, no `backdrop-filter` glassmorphism, no monolithic `main.js`/`index.html` (> 300 lines), `68ch` reading measure, 4px spacing grid tokens. | `PASS` | `tests/unit/test_ui_qa_gate.py`. |
| UX-A11Y-01 | **ARIA semantics & keyboard navigation** — `role="tablist"`/`role="tab"`/`aria-selected` on segmented tabs, `htmlFor`/`id` label bindings, QR canvas `aria-label`, `role="status"`/`aria-live="polite"` feedback, `:focus-visible` ring, `⌘,` / `⌘F` / `↑/↓`. | `PASS` | `desktop/tests/views_a11y_ux.test.mjs`, `tests/unit/test_ui_qa_gate.py`. |
| UX-A11Y-02 | **Android TalkBack & reduced motion** — decorative `status_dot` / `workstation_link_dot` marked `importantForAccessibility="no"`, `status_text` and `workstation_link_text` use `accessibilityLiveRegion="polite"`, plain-English checklist labels (`Wi-Fi`, `Motion`, `Desk`, `Still`, `Private`, `Mic`), animations pause when hidden and respect `prefers-reduced-motion` / `ANIMATOR_DURATION_SCALE`. | `PASS` | `MainActivityUiQaTest`, `tests/unit/test_ui_qa_gate.py`. |
| UX-HW-01 | **Visual pixel/typography polish & codec playback on native macOS & Windows WebViews** | `NOT EXECUTED (OS/hardware gap)` | Manual inspection on macOS `.dmg` (WebKit) and Windows `.exe` (WebView2) before `beta` → `main`. See **Section 6** runbook below. |
| UX-HW-02 | **Physical Nothing Phone (3) / (4a) Pro Glyph Matrix brightness, PWM, and `EVENT_AOD`** | `NOT EXECUTED (OS/hardware gap)` | Research documented in [.docs/research/nothing-glyph-sdk.md](../research/nothing-glyph-sdk.md). Drop `GlyphMatrixSDK.aar` into `android/app/libs/` and test on hardware. See **Section 6** runbook below. |
| UX-HW-03 | **Physical Android dialog, popup & Spinner dropdown surface parity** — visual confirmation on device that every transient surface is `#FFFFFF` canvas (`lifelog_canvas`) with hairline outline and zero OEM/Material lavender tint. | `NOT EXECUTED (OS/hardware gap)` | Section 6 physical-device runbook; capture screenshots for each dialog/dropdown and record in `.agents/qa_logs/`. |
| UX-HW-04 | **Physical Android Event Log timeline visual, 48dp touch-target, contrast & TalkBack pass (#133)** — verify day headers, Recording vs. Observed idle hierarchy, expand/collapse animations, scroll focus, and TalkBack announcements on real hardware. | `NOT EXECUTED (OS/hardware gap)` | Manual inspection on Android device/emulator before merge; record screenshot notes in `.agents/qa_logs/`. |

## 4. CI QA Gate Enforcement

All automated rows above execute automatically in [test-gate.yml](../../.github/workflows/test-gate.yml):
1. `node --test desktop/tests/*.test.mjs` (`npm run test:qa` in `desktop/`) — store, copy, Glyph Matrix, updater, LLM helpers, and **Desktop views + accessibility + error-path behavioral tests**.
2. `python3 -m unittest discover -s tests -v` — includes [test_ui_qa_gate.py](../../tests/unit/test_ui_qa_gate.py) (WCAG AA contrast math, anti-slop CSS/HTML/JS contract, plain-English copy gate, Android `activity_main.xml` IDs & labels, `.docs` tracking contract).
3. `./gradlew testDebugUnitTest` — includes `dashboard.*` (`WaveformEnvelopeTest`, `AuditDashboardUiQaTest`, `DashboardControllerTest`, `AuditDashboardActivityTest`), `ui.*` (`MainActivityUiQaTest`, `MainControlHubTest`, `AuditDashboardRedesignTest`, `GlyphMatrixFramesTest`, `ThemeFoundationTest`), `glyph.*` (`GlyphMatrixRendererTest`), and `haptics.*`.

## 5. How Agents Update This File
- Never flip `MISSING` or `PARTIAL` to `PASS` without adding a **real failing-first (TDD)** test at the public seam and recording the exact command output in `.agents/qa_logs/`.
- Never fake waveforms, playback progress, or hardware passes.
- Keep `DESIGN.md` and this file in sync whenever a new user-facing surface is added (e.g. Hindsight memory view).

## 6. Native OS & Nothing Phone Hardware Sign-Off Runbook

Run these checks on real hardware before promoting `beta` → `main` (cannot be executed on headless Linux CI):

### macOS (`.dmg` WebKit) & Windows (`.exe` WebView2) — `UX-HW-01`
1. Download the `.dmg` / `.exe` artifact produced by the **Desktop package dry-run** CI job on PR #105 / #106.
2. Verify 3-pane layout at both default (`880×640`) and minimum (`720×520`) window sizes — zero horizontal overflow, clean `1px` dividers, crisp system sans-serif typography, `⌘,` / `Ctrl+,` Settings sheet focus trap and ESC close.
3. Import a real `.m4a`, `.wav`, and `.ogg`/`.opus` recording: confirm **Play** loads the waveform bars, **Playing** pulses the playhead, switching `Notes → Transcript → Files` keeps audio playing, keyboard arrows scrub ±5s, and any unsupported codec (e.g. Ogg Opus on older macOS WebKit) shows the honest plain-English alert instead of silent failure.
4. Open **Settings → Transcription** at both `720×520` minimum and `200%` zoom on WebKit/WebView2: verify the legacy faster-whisper selector, catalog card wrapping, `role="meter"` accuracy bars, `role="progressbar"` in-place progress updates, `Verify integrity`, and two-step Delete announcement without horizontal overflow or focus loss.
5. Record OS version, WebView engine, pass/fail, and screenshot notes in `.agents/qa_logs/`.

### Local Transcription Model Catalog — Automated Gate Rows
| ID | Check | Automated Test | Status |
| --- | --- | --- | --- |
| `UX-MODEL-01` | Legacy `whisperModel` stays engine-compatible (`base` default) and rejects GGML catalog IDs in `verify_audio.py` command | `settings_model_catalog.test.mjs` + `lib.rs::transcribing_guard_blocks_delete_mid_transcription_and_rejects_catalog_id` | PASS |
| `UX-MODEL-02` | In-place progress patching preserves card/Cancel DOM nodes and skips app-wide re-renders during download ticks | `settings_model_catalog.test.mjs` | PASS |
| `UX-MODEL-03` | Catalog fetch failure shows retryable error state (never eternal Loading); Parakeet stays honestly disabled until SHA-256 live-verified | `settings_model_catalog.test.mjs` + `models.rs::unverified_manifest_refuses_download_fail_closed` | PASS |
| `UX-MODEL-04` | Delete disabled while transcribing, two-step confirmation announced via `aria-live`, atomic `.backups` swap recovery & combined disk-space check | `settings_model_catalog.test.mjs` + `models.rs` swap/cancel/integrity tests | PASS |

### Physical Nothing Phone (3) / (4a) Pro — `UX-HW-02`
1. Download `GlyphMatrixSDK.aar` from Nothing's official `GlyphMatrix-Developer-Kit` and place it at `android/app/libs/GlyphMatrixSDK.aar` (gitignored — do not commit the binary).
2. Enable developer glyph mode on the connected device:
   ```bash
   adb shell settings put global nt_glyph_interface_debug_enable 1
   ```
3. Build and install debug APK (`cd android && ./gradlew installDebug`), enable **Audio Lifelog** in *Settings → Glyph Interface → Glyph Toys*.
4. Verify physically:
   - `DISARMED`: all rear LEDs strictly off (`0` PWM, zero faint glow in a dark room, even with `Glyph brightness` at `100%`).
   - `IDLE` (armed, watching desk): single quiet dim outer-rim anchor dot (`0` in AOD).
   - `RECORDING`: calm **12-LED outer-rim snake** advancing clockwise 1 dot every `3.0 s` (`108 s`/lap on Phone 4a Pro, `204 s`/lap on Phone 3); expanding water-drop ripple on start, collapsing ripple on stop/pause; `EVENT_AOD` stays dim (`≤ 240/2047` PWM).
   - `SUSPENDED`: two subtle opposing outer-rim dots (3 & 9 o'clock).
   - `Settings → Glyph brightness` slider (`1%–100%`, default `15%`): verify `1%` is whisper-dim and usable at night.
   - Rear Glyph Button long-press arms/disarms through `LifelogCommands` and matches on-screen status + linear haptic feel.
   - On-screen `WaveformScrubView` renders real speech vs. silence bars for a recorded `.ogg`/`.m4a` session with smooth 5s haptic ticks.
