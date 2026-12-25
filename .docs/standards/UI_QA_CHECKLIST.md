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
| UX-AUD-01 | **Playing vs. paused visual cue** — clearly shows when audio is actively playing (active indicator, play/pause toggle state, calm status copy, no jargon header overwrite). | `MISSING` | `PASS` | Android uses dedicated `playback_state_dot`, live `playback_state_label` (`Ready`/`Playing`/`Paused`/`Unavailable`), muted `playback_codec_label`, and `play_button` (`Play`/`Playing`) without overwriting `dashboard_status` (`AuditDashboardUiQaTest`, `DashboardControllerTest`). Desktop needs inline audio playback component (requires local audio-stream IPC command in a separate functional PR). |
| UX-AUD-02 | **Voice waveform visualization** — shows real amplitude waveform from the recording (distinguishing speech vs. silence) with played vs. remaining progress fill. | `MISSING` | `PASS` | Android replaces raw `SeekBar` with `WaveformScrubView` (extends `SeekBar`) backed by pure-JVM `WaveformEnvelope` + off-thread `MediaCodecWaveformDecoder` (renders an honest hairline baseline when empty/unsupported — never fake random bars; `WaveformEnvelopeTest`, `AuditDashboardUiQaTest`). Desktop blocked on audio-stream IPC in a separate functional PR. |
| UX-AUD-03 | **Interactive scrubbing & tabular time** — drag/keyboard scrub updates `m:ss / m:ss` smoothly in `tabular-nums` with crisp tactile ticks on mobile. | `MISSING` | `PASS` | Android formats `m:ss / m:ss` (and `h:mm:ss` ≥ 1h) with `fontFeatureSettings="tnum"`, native `SeekBar` drag/keyboard/TalkBack semantics, and 5s tactile ticks (`AuditDashboardUiQaTest`, `AuditDashboardActivityTest`, `AuditDashboardRedesignTest`). |
| UX-AUD-04 | **Safe playback errors** — missing/corrupt audio surfaces an actionable plain-English message without crashing or leaving controls stuck. | `MISSING` | `PASS` | Android `DashboardUi.showError(...)` styles `dashboard_status` in `#C40014` WCAG AA error ink, sets `playback_state_label` to `"Audio pruned"`/`"Unavailable"`, disables `pause_button`, and clears stale errors when valid playback resumes (`AuditDashboardUiQaTest`, `DashboardControllerTest`). Desktop blocked on audio-stream IPC. |

## 2. Ease of Use, Intuitiveness & State Honesty

| ID | User-Facing Expectation | Desktop | Android | Automated Seam |
|---|---|---|---|---|
| UX-FLO-01 | **Content first on launch** — users land directly on recordings & notes (`Inbox` / `All Notes` / `Needs Retry`), with calm onboarding when empty. | `PASS` | `PASS` | `desktop/tests/views_a11y_ux.test.mjs`, `MainControlHubTest`. |
| UX-FLO-02 | **Zero stale selection on search/filter** — searching or switching folders never keeps a hidden recording open in the reading pane. | `PASS` | `N/A` | `desktop/tests/store.test.mjs` (`selectActiveSession`). |
| UX-FLO-03 | **Live progress & duplicate-click guard** — `Transcribe`, `Summarize`, `Test Connection`, `Save`, and `Check for Updates` disable while running and display active verbs (`Transcribing…`, `Summarizing…`). | `PASS` | `PASS` | `desktop/tests/views_a11y_ux.test.mjs`, `desktop/tests/store.test.mjs`. |
| UX-FLO-04 | **Actionable error recovery** — clipboard copy, folder reveal, token reset, storage picker, playback, and AI probe failures show clear messages instead of silent failure. | `PASS` | `PASS` | `desktop/tests/views_a11y_ux.test.mjs`, `AuditDashboardUiQaTest`, `DashboardControllerTest`. |
| UX-FLO-05 | **Destructive action confirmation** — `Reset Key` requires a two-step click; session delete requires confirmation dialog. | `PASS` | `PASS` | `desktop/tests/views_a11y_ux.test.mjs` (`Reset Key`), `AuditDashboardActivity.confirmDelete`. |
| UX-FLO-06 | **Plain-English copy** — zero engineer jargon (`Incoming`/`Processing`/`Archive`, `cert_sha256`, `WF · MO · PO`) on primary surfaces; technical credentials stay under *Connection details*. | `PASS` | `PASS` | `tests/unit/test_ui_qa_gate.py`, `desktop/tests/store.test.mjs`. |
| UX-FLO-07 | **True microphone honesty (room-distance readability)** — `DISARMED` renders all LEDs off (0 PWM); `RECORDING`, `IDLE`, and `SUSPENDED` have distinct form-only silhouettes on the 137-LED & 489-LED Glyph Matrix. | `PASS` | `PASS` | `desktop/tests/glyph_matrix.test.mjs`, `GlyphMatrixRendererTest`, `GlyphMatrixFramesTest`. |

## 3. High-Quality Visual Design, Accessibility & Anti-Slop Gates

| ID | Standard | Status | Automated Seam |
|---|---|---|---|
| UX-VIS-01 | **WCAG AA text contrast (≥ 4.5:1)** for Desktop `tokens.css` (`--ink`, `--ink-2`, `--live`, `--amber`, `--ok`) and Android `colors.xml` (`lifelog_ink_*`, `lifelog_accent_*`) across all primary surfaces. | `PASS` | `tests/unit/test_ui_qa_gate.py`. |
| UX-VIS-02 | **Anti-slop layout hygiene** — no dot-grid wallpaper, no `backdrop-filter` glassmorphism, no monolithic `main.js`/`index.html` (> 300 lines), `68ch` reading measure, 4px spacing grid tokens. | `PASS` | `tests/unit/test_ui_qa_gate.py`. |
| UX-A11Y-01 | **ARIA semantics & keyboard navigation** — `role="tablist"`/`role="tab"`/`aria-selected` on segmented tabs, `htmlFor`/`id` label bindings, QR canvas `aria-label`, `role="status"`/`aria-live="polite"` feedback, `:focus-visible` ring, `⌘,` / `⌘F` / `↑/↓`. | `PASS` | `desktop/tests/views_a11y_ux.test.mjs`, `tests/unit/test_ui_qa_gate.py`. |
| UX-A11Y-02 | **Android TalkBack & reduced motion** — `glyph_matrix` marked `importantForAccessibility="no"`, `state_disc` has live `contentDescription`, `glyph_bar` has plain-English summary, animations pause when hidden and respect `prefers-reduced-motion` / `ANIMATOR_DURATION_SCALE`. | `PASS` | `MainActivityUiQaTest`, `tests/unit/test_ui_qa_gate.py`. |
| UX-HW-01 | **Visual pixel/typography polish on native macOS & Windows WebViews** | `NOT EXECUTED (OS/hardware gap)` | Manual inspection on macOS `.dmg` and Windows `.exe` before `beta` → `main`. |
| UX-HW-02 | **Physical Nothing Phone (3) / (4a) Pro Glyph Matrix brightness, PWM, and `EVENT_AOD`** | `NOT EXECUTED (OS/hardware gap)` | Drop `GlyphMatrixSDK.aar` into `android/app/libs/` and test with `nt_glyph_interface_debug_enable=1`. |

## 4. CI QA Gate Enforcement

All automated rows above execute automatically in [test-gate.yml](../../.github/workflows/test-gate.yml):
1. `node --test desktop/tests/*.test.mjs` (`npm run test:qa` in `desktop/`) — store, copy, Glyph Matrix, updater, LLM helpers, and **Desktop views + accessibility + error-path behavioral tests**.
2. `python3 -m unittest discover -s tests -v` — includes [test_ui_qa_gate.py](../../tests/unit/test_ui_qa_gate.py) (WCAG AA contrast math, anti-slop CSS/HTML/JS contract, plain-English copy gate, Android `activity_main.xml` IDs & labels, `.docs` tracking contract).
3. `./gradlew testDebugUnitTest` — includes `dashboard.*` (`WaveformEnvelopeTest`, `AuditDashboardUiQaTest`, `DashboardControllerTest`, `AuditDashboardActivityTest`), `ui.*` (`MainActivityUiQaTest`, `MainControlHubTest`, `AuditDashboardRedesignTest`, `GlyphMatrixFramesTest`, `ThemeFoundationTest`), `glyph.*` (`GlyphMatrixRendererTest`), and `haptics.*`.

## 5. How Agents Update This File
- Never flip `MISSING` or `PARTIAL` to `PASS` without adding a **real failing-first (TDD)** test at the public seam and recording the exact command output in `.agents/qa_logs/`.
- Never fake waveforms, playback progress, or hardware passes.
- Keep `DESIGN.md` and this file in sync whenever a new user-facing surface is added (e.g. inline Desktop audio waveform player, Android `WaveformScrubView`, Hindsight memory view).
