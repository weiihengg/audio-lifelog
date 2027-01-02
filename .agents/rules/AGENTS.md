# Audio-Lifelog — Standing Agent Rules

> **Location:** the canonical rules live in `.agents/rules/AGENTS.md` inside the worktree.
> The worktree-root `AGENTS.md` is a relative symlink to this file so agents auto-load it.
> Edit this file, not the symlink.
>
> These rules apply to **every** AI agent and subagent working in this worktree, its
> `.scratch/worktrees/*` checkouts, and any folder beneath them. They are permanent and are an
> explicit standing instruction from the maintainer. They **override** the default "do not commit
> unless explicitly asked" behaviour: the maintainer has asked that completed work always be
> committed and shipped as a GitHub PR.

---

## 1. Definition of Done — ship every completed change as a PR

A unit of work (feature, bug fix, refactor, or behaviour-changing docs) is **not done** until it
is committed and opened as a pull request. When the work is complete and verified:

1. Confirm it builds, lints, and all tests pass (see §5).
2. **Auto-update `.agents/` and `.docs/` before committing (mandatory on every build/change):**
   - **`.docs/`:** update the relevant `.docs/build-plan/` file (status, verification outputs, remaining follow-ups), plus `.docs/DESIGN.md`, `.docs/build-plan/intents/INTENT_*.md`, and `.docs/standards/UI_QA_CHECKLIST.md` whenever user-facing behavior, copy, or UI surfaces change. Add or update an ADR in `.docs/adr/` when architecture or seams change.
   - **`.agents/`:** create or update `.agents/qa_logs/<build_or_ticket>_qa_YYYYMMDD.md` with required columns (`Persona`, `Scenario`, `Command / Steps`, `Observed Result`, `Verdict`) and exact command outputs from the current run. Record OS/hardware gaps as `NOT EXECUTED (OS/hardware gap)`.
   - Never open or update a PR with stale `.docs/` or `.agents/qa_logs/` — refresh both whenever follow-up commits change code or verification results.
3. Stage **only** the files that belong to the change. Never stage unrelated user edits, build
   artifacts, generated files, secrets, keystores, `.env` files, or credentials.
4. Commit on the current work branch with a clear message that matches the repo style
   (`<type>(<scope>): <summary>`).
5. Push the branch to `origin` (`github.com/weiihengg/audio-lifelog`).
6. Open a pull request against the correct base branch — default **`beta`** for all feature,
   fix, and ticket work; **`main`** accepts promotion PRs **only from `beta`** (see ADR 0012). Keep the PR body in sync with `.docs/` and `.agents/` on every follow-up push.
7. Return the **PR URL** to the user.

Do not leave finished work uncommitted. Do not commit or open a PR for half-finished work. If you
are blocked (missing credentials, no network), still prepare the commit and the full PR body, then
tell the user exactly what remains.

## 2. PR naming

Title format: `<type>(<scope>): <concise imperative summary>`

- `type` ∈ `feat`, `fix`, `refactor`, `perf`, `test`, `docs`, `chore`, `build`, `ci`
- `scope` is the affected area (`sync`, `settings`, `desktop`, `ingestion`, `ui`, …)
- Reference the build/ticket when relevant (`v0.0.7`, `AUD-001-10`, `#67`) in the title or body.
- Keep the title ≤ 72 characters, imperative mood, no trailing period.
- Branch names follow the repo convention: `feat/<version>-<slug>`, `ticket/<id>-<slug>`,
  `fix/<slug>`, `chore/<slug>`.

Example: `feat(sync): configurable auto-sync schedule for the workstation`.

## 3. Required PR body — all five sections are mandatory

Every PR description MUST contain these sections. Do not omit, and do not fabricate results.

### What changed
A bullet list of the concrete changes: affected modules/files and the user-facing behaviour.
Distinguish what is new, what changed, and what was removed.

### Tests that prove it works — and why they prove success
The **exact commands** you ran, their **actual results** (e.g. `./gradlew testDebugUnitTest` → PASS (NN/NN)), and **why** those tests prove the change works.
Map each test back to the acceptance criteria / ticket it covers. Never claim a test passed unless you ran it and saw it pass. If a check is impossible in this environment, mark it `NOT EXECUTED (OS/hardware gap)`.

### UI/UX & Click-through simulation
Document the interactive click-through walkthrough simulating a real user across affected screens/controls, and verify alignment with `.docs/build-plan/intents/INTENT_UI_UX.md` ("Quiet Instrument" light monochrome design, permanent privacy trust badge, minimal onboarding, zero clutter). If a native OS UI (e.g. macOS `.dmg` or Windows `.exe`) cannot run in the current container, explicitly record `NOT EXECUTED (OS/hardware gap)`.

### Personas and situations tested — and why this proves it works
A table or list of every persona/scenario exercised. For each one, state:
1. the persona or situation,
2. what it exercised,
3. the observed result (pass/fail + evidence),
4. **why that result gives confidence the feature works for real users.**

### Future breaking points, build robustness verdict, and risks
Explicitly state:
1. **Build robustness verdict**: Is this build robust enough for end-users right now? (Yes/No + why.)
2. **Future breaking points**: What assumptions, OS updates, dependency/PATH changes, or scale edges could break this in the future?
3. **Known gaps & follow-up**: Hardware-dependent paths not covered here and any deliberate deviation from the ticket wording.

## 4. Rigorous multi-agent QA gate — required before any PR

No PR is opened until the change has survived **plural, independent** verification:

- Spin up **multiple independent subagents / a swarm** (use the Task/subagent tools), each acting
  as a **distinct persona**. Do not let one agent review its own work from the same viewpoint.
- The swarm must be adversarial and diverse. At minimum include a happy path, a hostile /
  edge-case pass, a domain/technical reviewer, and — where relevant — accessibility, and
  privacy/security/battery passes.
- Each subagent independently verifies the feature from its own perspective and returns a
  pass/fail verdict **with evidence**.
- Log every persona run under
  `.agents/qa_logs/<build_or_ticket>_qa_YYYYMMDD.md` (persona, scenario, command/steps,
  observed result, verdict).
- Fix every flagged issue and re-run the affected personas. Repeat until the **whole swarm is
  green**.
- Only then open the PR, and summarise the persona matrix in the PR body (§3).
- **UI/UX & Click-through simulation (required for any UI change)**: Simulate a real user clicking through every affected screen, button, dialog, and error state, and verify compliance with `.docs/build-plan/intents/INTENT_UI_UX.md` ("Quiet Instrument" aesthetic, trust badge, zero clutter), `.docs/DESIGN.md` (color/typography tokens, plain-English copy, anti-slop checklist, phone-connection visuals), and `.docs/standards/UI_QA_CHECKLIST.md` (update scorecard rows with honest status). Any OS/hardware target that cannot be launched in the current environment (e.g. macOS `.dmg` or Windows `.exe` on Linux) must be recorded as `NOT EXECUTED (OS/hardware gap)`—never marked as passed.
- **Functional condition readiness indicators (standing rule; #112)**: Removing a simulated on-screen Glyph Matrix/Bar must never remove the functional trigger-readiness UI. On Android, the Main Control Hub and the Settings dry-run trigger dialog must show live per-condition indicators for **Wi-Fi, Motion, Desk, Still, Private, Mic** (6 aligned items, each with a small semantic dot + symbol/text readout + TalkBack description, zero simulated Glyph LEDs). Each satisfied mandatory condition shows **green** (`lifelog_accent_synced` / `#1A6E30`), waiting/settling shows **amber** (`lifelog_accent_armed` / `#9A4500`), actively blocking shows **red** (`lifelog_accent_recording` / `#C40014`), and disarmed/optional-off is **neutral** (`lifelog_accent_disarmed` / `#9CA3AF`). Derive state from one shared pure-Java readiness model reading `LifelogStatusSnapshot`, Quiet Schedule, and mic state — never a second trigger gate (`DebounceStateMachine` / `placementConfirmed()` remains authoritative). Never use color alone (`✓` / `✗` / progress text + TalkBack required). Guard this contract with `ConditionReadinessModelTest`, `MainActivityUiQaTest`, `MainControlHubTest`, and `tests/unit/test_ui_qa_gate.py`; see `.docs/DESIGN.md` §6 and `UX-FLO-08`.
- **Transient surface parity — dialogs, popups, dropdowns, menus (standing rule; zero tolerance; #113)**: Every Android dialog, alert, popup menu, Spinner dropdown, bottom sheet, and floating window MUST use the same monochrome surface palette as the rest of the app: `#FFFFFF` canvas (`lifelog_canvas`) with hairline outline, app radius, and ink colors. Never ship or close a UI ticket while any popup renders stock Material 3 lavender/purple (`#ECE6F0`, `#F3EDF7`, `#E7E0EC`, `#6750A4`) or any OEM-stock color. Always override the `colorSurfaceContainer*` family and define `Widget.Lifelog.AlertDialog` (`backgroundTint=@color/lifelog_canvas`) wired via `alertDialogStyle` in BOTH `Theme.Lifelog` and `ThemeOverlay.Lifelog.Dialog`, plus `popupMenuBackground`, `Widget.Lifelog.PopupMenu`, `Widget.Lifelog.PopupMenu.ListPopupWindow`, and `Widget.Lifelog.Spinner` popup drawables. Regression cover: `ThemeFoundationTest.materialAlertDialogBuilder_usesCanvasWhiteBackgroundNotMaterialLavender`, `ThemeFoundationTest.applicationTheme_mapsMaterial3ContainerTokensToMonochrome`, and `tests/unit/test_ui_qa_gate.py`; record `UX-FLO-09` / `UX-HW-03`.
- **Memory (Hindsight) Surface & Settings IA:** Keep **Settings** clean and task-oriented across tabs: transcription model catalog selection and Hindsight Memory configuration live under dedicated Settings tabs rather than cluttering primary views (`#134`, `#135`).
- **Metadata-First Phone Discovery & Day-Grouped List (`#131`):** Desktop discovers recordings on the phone via lightweight metadata manifests (`POST`/`GET /api/v1/phone/manifest`, never reading audio bytes; merged by `(device_id, session_id)` with staleness guards) and displays recordings grouped into collapsible day buckets (`Today`, `Yesterday`, formatted date) with the most recent day expanded by default, older days collapsed, auto-expansion on search, and playback disabled for `On phone` items until imported.
- **Android Event Log Chunking (`#133`):** Keep Android's Event Log / diagnostics display bounded and chunked so long session histories stay fast and readable without unbounded string or view growth.
- **No CI gate on `.agents/qa_logs/`**: QA logs are verified by independent reviewing agents, not by a CI workflow job; keep them accurate and complete.
- If the harness genuinely cannot launch multiple agents, simulate several independent persona
  passes, log them, and state the limitation in the PR body. Never silently skip this gate.

Suggested personas for this project (adapt per change):

- **Happy-path Android user** on a supported API level / device profile.
- **Hostile / edge-case user**: denied permissions, no network, backend down, rotation, low
  memory, malformed input, interrupted flows, rapid repeated actions.
- **Battery / privacy-conscious user**: foreground-service behaviour, battery exemption,
  notification visibility, no silent recording.
- **Accessibility user**: TalkBack, large font, contrast, touch-target size.
- **Strict spec / QA reviewer**: acceptance criteria, ticket wording, contract edges.
- **Desktop / Workstation operator**: pairing, sync, tray presence, release/update flow.
- **Packaged App / First-Launch user** (mandatory for any change to `desktop/`, `android/`, or `.github/workflows/`): trace the installed artifact end-to-end — download from GitHub Releases → OS security gate (macOS Gatekeeper/notarization & universal arch, Windows SmartScreen, Android APK signature) → first launch → core feature execution (bundled resources, tray icon, subprocess `PATH`).
- **Backend / ingestion engineer**: encoding, metadata atomicity, server error handling.

## 5. Testing and quality gates

Run **all** of the project's real CI gates before committing or opening a PR (not just the module you touched):

- **Android:** `cd android && ./gradlew clean lintDebug testDebugUnitTest assembleDebug` (plus `assembleRelease` with `minifyEnabled true` and `shrinkResources true` to catch ProGuard/R8 shrinking issues; validate shrunk APKs on-device from `beta` before promoting to `main`).
- **Python / backend / release contract:** `ruff check backend release tests` and `python3 -m unittest discover -s tests -v` (plus any
  relevant `scripts/acceptance-*.sh` or `tests/acceptance_*.py` suites).
- **Desktop / Rust:** `cargo test --manifest-path desktop/Cargo.toml -p workstation-core`, `cargo check --manifest-path desktop/Cargo.toml`, `cargo clippy --manifest-path desktop/Cargo.toml --all-targets -- -D warnings`, and `cd desktop && npm run build` + `node --test desktop/tests/*.test.mjs`.
- **Build-Minimum / No-Bloat Rule:**
  - Build the minimum needed to get the job done cleanly—never add heavy bundled runtimes (e.g. embedded Python/ML sidecars), unused dependencies, or unnecessary bloat to the app or installers. Justify any new dependency or bundle size increase in the PR.
- **Packaging & Runtime Invariants (Desktop & Mobile):**
  - Target `aarch64-apple-darwin` (Apple Silicon only) on macOS; maintain Homebrew casks in `Casks/` (`audio-lifelog.rb` for Stable, `audio-lifelog@beta.rb` for Beta).
  - Desktop updates offer a Stable / Beta channel switcher in the UI and **must update the app in place** via the **Update & Restart** button — **never** a fresh reinstall (all existing user state, settings, pairings, and recordings must be preserved), **never** open the browser to download a `.dmg` as the primary update action, and **never** ask users to drag apps into `/Applications` or run `xattr` manually.
    - **Fail-closed verification:** automatic updates require a strict official GitHub Releases HTTPS URL (no traversal or percent/double-encoding such as `%25`), HTTPS-only GitHub asset redirects, and a **required valid SHA-256 checksum** (`asset.digest`). Installers stream directly to a private staging directory (512 MiB cap, incremental SHA-256 hash) and are deleted on any error. Releases missing a valid SHA-256 digest are refused automatically.
    - macOS: always uses the direct verified `.dmg` swap path today (Homebrew cask upgrade is deferred until `release.yml` auto-syncs `Casks/`). A **detached helper** waits for the running PID to exit, mounts the `.dmg` silently (`hdiutil attach -nobrowse -readonly`), atomically swaps the `.app` bundle (with rollback backup), preserves all existing user data/settings, runs `/usr/bin/xattr -cr` automatically, cleans up temp files, and relaunches (`open -n`).
    - Windows: detached helper waits for PID exit, runs the NSIS `.exe` installer silently (`/S`, falling back to interactive only if silent exit code is non-zero) as an in-place upgrade that preserves all existing user data/settings, cleans up temp files, and relaunches.
    - Linux: detached helper waits for PID exit, atomically swaps `$APPIMAGE`, `chmod +x`, cleans up temp files, and relaunches.
    - Opening the release page in a browser is allowed **only** as a secondary manual recovery link shown after an automatic update failure, when a release is missing its required SHA-256 checksum, or when no installer exists for the OS.
  - Never rely on `CARGO_MANIFEST_DIR`, repo-relative `../../` paths, or developer `PATH` in packaged runtime code; bundle lightweight runtime scripts (e.g. `backend/verify_audio.py`) via `tauri.conf.json` `bundle.resources` and resolve them via `app.path().resource_dir()`.
  - Account for OS environment differences when invoking external tools (`python3` vs `python`/`py` on Windows; Finder-launched `.app` bundles omitting Homebrew/venv `PATH` on macOS; allow an optional user override) and surface spawn/runtime errors in the UI rather than failing silently.
  - Never merge placeholder assets (e.g. tiny/missing `.icns`/`.ico`/`.png` icons, unused updater plugins, or all-zero updater keys). Enforce this via the CI packaging sanity check.
  - **Two-channel promotion (ADR 0012):** `beta` publishes **Beta Releases** (`vX.Y.Z-beta.N`, `prerelease: true`, `make_latest: false`); only `beta` promotes into `main`, which publishes **Stable Releases** (`vX.Y.Z`, `prerelease: false`, `make_latest: true`). Android keeps `versionCode = 100000 + github.run_number` across both channels.
- **Lint / format:** enforce `lintDebug`, `cargo clippy --all-targets -- -D warnings`, `ruff check`, and the packaging sanity check in `test-gate.yml`. Do not skip.
- **Coverage:** target `>= 80%` line coverage in CI for core unit-test suites alongside seam/contract tests.
- **CI workflow parity:** whenever you move directories, rename packages, or change
  `Cargo.toml` workspace members, Gradle paths, or test entrypoints, check `.github/workflows/*.yml`
  and run the exact workflow commands locally so CI cannot break on stale names or paths.

Follow the on-host build notes in the repo `README.md` (JDK 17, Android SDK 34, and the
`QEMU_LD_PREFIX` sysroot workaround on this aarch64 host). Never fabricate a green run.

## 6. General

- Follow [.docs/standards/CODE_STANDARDS.md](../../.docs/standards/CODE_STANDARDS.md) (fail-loud errors, no `unwrap()` in non-test Rust, atomic writes, offline seam tests, security/privacy checklist) and keep diffs focused.
- Never commit secrets, keys, keystores, or generated build output.
- If instructions conflict, the most recent explicit user request wins; otherwise this file is
  the source of truth for the commit → PR workflow.
