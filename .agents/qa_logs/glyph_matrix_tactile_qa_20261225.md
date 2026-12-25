# QA Log — `feat/ui-glyph-matrix-tactile` (2026-12-25)

## Automated Checks (post QA-fix pass)
- `cd desktop && npm run build && npm test` → **PASS** (Vite build + 17/17 JS tests including 137-LED mask, zero-crimson listening, touch ripple, headlines, and booting `RCV: "off"`)
- `cd android && ./gradlew testDebugUnitTest --tests "com.audio.lifelog.ui.*" --tests "com.audio.lifelog.haptics.*"` → **BUILD SUCCESSFUL** (includes `GlyphMatrixFramesTest` 137-LED mask & `DISARMED` zero-crimson privacy invariant)
- Zero new dependencies added in `package.json`, `Cargo.toml`, or `build.gradle*`
- Native macOS `.dmg` / Windows `.exe` / physical Nothing Phone (4a) hardware haptics → **NOT EXECUTED (OS/hardware gap)**

## Independent Multi-Agent Persona Matrix

| Persona | Checks | Initial Result | Resolution & Final Verdict |
|---|---|---|---|
| **Privacy, Regression & Spec QA Reviewer** (`2fb73ccc`) | Zero crimson in `DISARMED`/`listening`; all 15 `activity_main.xml` IDs intact; HTML validity; zero `innerHTML` with untrusted strings; clean diff. | **PASS (5/5)** (minor note: `RCV` started `"error"` before initial status load) | Fixed `computeGlyphBarSegments()` to return `"off"` when `status === null` + added regression assertion. **PASS** |
| **UI/UX, Accessibility & Tactile QA Reviewer** (`fe1240c0`) | 137-LED mask parity, Quiet Instrument aesthetic, tactile engine, reduced-motion, accessibility, zero bloat. | **4/5 PASS, 1 FAIL** (3 blocking a11y items: 2.43:1 `9sp` Glyph Bar labels, unlabelled `GlyphBarView`, unlabelled clickable `state_disc`; plus minor reduced-motion/visibility nits) | Fixed all 3 blocking a11y issues (`10sp` `lifelog_ink_secondary` ~7.2:1 contrast, live `GlyphBarView.setAccessibilitySummary(...)`, `state_disc` `contentDescription` + `glyph_matrix` `importantForAccessibility="no"`), plus `onWindowVisibilityChanged` pause, `phase` clamp when animations off, `document.hidden` pause, `aria-hidden` on canvas, equality-guarded DOM writes, and reduced-motion transitions. **PASS** |

## Apple HIG 3-Pane Redesign & Nothing Glyph Matrix SDK Architecture Pass (2026-12-25)
- Added canonical `.docs/DESIGN.md` with tokens, plain-English copy map, and explicit anti-slop checklist.
- Rebuilt Desktop into a modular 3-pane Apple Notes / Voice Memos shell (`index.html` 21 lines, `main.js` 136 lines, `core/{copy,store,ipc}.js`, `views/{sidebar,session_list,inspector,settings_modal}.js`, `components/glyph_indicator.js`, `styles/{tokens,layout,components}.css`) — removed dot-grid wallpaper, card soup, pill monoculture, and jargon.
- Added real Nothing Glyph Matrix SDK architecture on Android (`glyph/` package): `GlyphMatrixRenderer` (`13×13` = **137 LEDs** Phone (4a) Pro + `25×25` = **489 LEDs** Phone (3) + `6`-bar Phone (4a)), `GlyphHardwareSink`, `NoOpGlyphHardwareSink`, reflective `GlyphHardwareFactory`, `LifelogGlyphToyController`, and exported `LifelogGlyphToyService` (`aod_support="1"`).
- `cd desktop && npm run build && npm test` → **PASS** (Vite 637ms; 20/20 JS tests)
- `cd android && ./gradlew testDebugUnitTest --tests "com.audio.lifelog.glyph.*"` → **BUILD SUCCESSFUL** (exact `137` & `489` LED masks, `DISARMED` all-zeros invariant, AOD PWM cap, rear-button routing)
- Previously passed `com.audio.lifelog.ui.*` & `com.audio.lifelog.haptics.*` (39/39)
- Physical Nothing Phone (3) / (4a) Pro LED brightness (`0..2047` PWM) & `EVENT_AOD` hardware verification → **NOT EXECUTED (OS/hardware gap)**


## TDD UI/UX & QA Gate Enforcement Pass (2026-12-25)
- Added Section 6 to `.docs/DESIGN.md` and created `.docs/standards/UI_QA_CHECKLIST.md` tracking ease of use, intuitiveness, **audio playback state indicator**, **voice waveform visualization**, live progress feedback, accessibility, WCAG AA contrast, anti-slop hygiene, and honest `MISSING` / `PARTIAL` gaps.
- Wired `UI/UX design system, contrast & anti-slop QA gate` (`tests/unit/test_ui_qa_gate.py`) and `Desktop UI/UX, Glyph Matrix & updater QA tests` (`npm run test:qa`) into `.github/workflows/test-gate.yml` and `desktop/package.json`.
- **Real bugs caught RED → fixed GREEN:**
  1. `desktop/src/core/store.js`: `selectActiveSession` returned a stale hidden session when `search` filtered it out → scoped lookup to `visible`.
  2. `desktop/src/views/inspector.js` & `settings_modal.js`: missing `role="tablist"`/`role="tab"`/`aria-selected`, missing `aria-label` on tablists & QR canvas, missing `htmlFor`/`id` bindings, missing `role="status"`/`aria-live="polite"`, and unhandled clipboard/IPC errors on `Copy`, `Reset Key`, `Choose Folder…`, `Show in Folder`, `Download Update` → fixed and covered in `desktop/tests/views_a11y_ux.test.mjs`.
  3. `desktop/src/styles/tokens.css`: WCAG AA contrast on `--selected` (`#e8e8ed`) failed for `--live` (`#d70015` 4.41:1), `--amber` (`#b25000` 4.26:1), and `--ok` (`#1d7a36` 4.42:1) → refined to `#c40014` (5.12:1), `#9a4500` (5.33:1), and `#1a6e30` (5.18:1); synced `.docs/DESIGN.md`.
  4. `android/.../GlyphMatrixView.java`: constructor unconditionally called `setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES)`, overwriting XML `android:importantForAccessibility="no"` and causing double TalkBack announcements → guarded behind `IMPORTANT_FOR_ACCESSIBILITY_AUTO` check and skipped `setContentDescription` when `NO`.
- **Verified results:**
  - `cd desktop && npm run build && npm run test:qa` → **PASS (Vite 1.91s; 26/26 JS tests across 8 suites)**.
  - `python3 -m unittest tests/unit/test_ui_qa_gate.py tests/unit/test_packaging_sanity.py tests/unit/test_ci_release_contract.py -v` → **PASS (31/31)**.
  - `ruff check --no-cache tests/unit/test_ui_qa_gate.py` → **All checks passed!**.
  - `cd android && ./gradlew testDebugUnitTest --tests "com.audio.lifelog.ui.*" --tests "com.audio.lifelog.glyph.*" --tests "com.audio.lifelog.haptics.*"` → **BUILD SUCCESSFUL (46/46 passed, 0 failures, 0 errors, 0 skipped)**.
  - **Known gaps tracked honestly (not claimed passing):** Desktop inline audio playback & voice waveform (`MISSING`), Android voice waveform scrubber (`MISSING`), Android calm playing-state header (`PARTIAL`), native macOS/Windows WebView & physical Nothing Phone (3)/(4a) Pro hardware (`NOT EXECUTED (OS/hardware gap)`).
