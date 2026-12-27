# Audio-Lifelog Code Standards

Single-page engineering standard for humans and AI agents. Keep diffs focused, fail loud, and enforce what can be automated via [test-gate.yml](../../.github/workflows/test-gate.yml). For release, branching (`beta` → `main`), and packaging rules, see [ADR 0012](../adr/0012-beta-to-main-semver-and-build-standard.md) and [AGENTS.md](../../.agents/rules/AGENTS.md).

## 1. Error Handling & Reliability (All Languages)
- **Fail loud; zero silent failures:** never swallow exceptions, ignore `Result`/`Option`, or silently fall back when an OS command, file write, or network call fails. Surface actionable errors in the UI and/or structured logs.
- **No `unwrap()` or `expect()` in non-test Rust:** return `Result<T, E>` using `?` or `.map_err(...)`. Poisoned locks and missing external tools must return explicit errors, not panic the app.
- **Atomic persistence:** write audio companion metadata and state/config files to a temporary sibling file and atomically rename into place. Never leave half-written JSON.
- **Packaged paths only:** never depend on `CARGO_MANIFEST_DIR`, repo-relative `../../` paths, or developer `PATH` in packaged runtime code. Resolve bundled scripts via `app.path().resource_dir()`.

## 2. Language Conventions
- **Android / Java 17 (`android/`):**
  - Keep pure domain/state-machine logic decoupled from Android framework APIs so it runs directly on the JVM.
  - Validate with `./gradlew lintDebug`, `testDebugUnitTest`, `assembleDebug`, and `assembleRelease` (`minifyEnabled true`, `shrinkResources true`). Keep explicit ProGuard rules in `proguard-rules.pro` for any reflection or serialization.
  - Do not hardcode user-facing strings or release constants; read shared release contract fields from `release-contract.json`.
- **Rust / Tauri (`desktop/crates/workstation-core`, `desktop/src-tauri`):**
  - Keep core HTTP/TLS/storage/processing logic in `workstation-core`; keep `src-tauri` a thin command/UI bridge.
  - Pass `cargo clippy --manifest-path desktop/Cargo.toml --all-targets -- -D warnings`.
  - Keep dependencies minimal; justify any new crate or bundle size increase in the PR.
- **Python 3.10+ (`backend/`, `release/`, `tests/`):**
  - Keep `release/` **stdlib-only** so CI needs zero extra packages.
  - Use `from __future__ import annotations` and type hints on public functions.
  - Pass `ruff check backend release tests` (configured in [pyproject.toml](../../pyproject.toml)).
- **JavaScript ESM (`desktop/src/`, `desktop/tests/`):**
  - Pure, testable modules for update checks, version comparison, and asset selection (`node --test desktop/tests/*.test.mjs`).
  - No heavy frontend frameworks or unused dependencies; keep the UI aligned with [INTENT_UI_UX.md](../build-plan/intents/INTENT_UI_UX.md).

## 3. Testing & Coverage Standards
- **Seam-first & offline-by-default:** every bugfix adds a regression test; every core logic change tests the seam directly without live network, real hardware, or external GitHub calls (keep `lifelog.updateCheck.disabled=true` on Android unit tests).
- **Contract & packaging tests:** changes to `.github/workflows/`, `release/`, or `tauri.conf.json` must update workflow/contract tests and packaging sanity checks.
- **Coverage gate (`>= 80%` line coverage):** CI targets **at least 80% line coverage** for core unit-test suites alongside seam/contract tests. When adding code to a core module, add tests in the same PR so coverage stays at or above the threshold.
- **No fabricated passes:** any check requiring physical hardware or another OS (e.g. macOS `.dmg` or Windows `.exe` on Linux) must be recorded as `NOT EXECUTED (OS/hardware gap)`.

## 4. Security & Privacy Checklist
Verify every PR touching recording, network, auth, storage, or updates against this list:
- **No silent recording:** microphone starts only through an explicit armed posture/trigger and shows clear visible status/notification.
- **Transport policy:** allow `https://` for any host (TLS required + non-empty `X-Lifelog-Token`); allow `http://` **only** on encrypted tunnels (Tailscale `100.64.0.0/10`, `*.ts.net`) or local networks (RFC1918, loopback, `*.local`). Fail closed on public cleartext `http://`.
- **Constant-time auth:** compare `X-Lifelog-Token` using constant-time equality (`subtle` in Rust / `hmac.compare_digest` in Python).
- **Integrity checks:** verify SHA-256 digests on uploaded audio and downloaded release artifacts before trusting or installing.
- **Zero secrets in git:** never commit keystores, passwords, tokens, `.env` files, or placeholder all-zero signing keys.
- **No third-party cloud/telemetry:** preserve the zero-cloud guarantee (`INTENT.md`).

## 5. Automated Config Map
| Tool / Gate | Config | Scope |
|---|---|---|
| Editor formatting baseline | [.editorconfig](../../.editorconfig) | All text files |
| Python lint (`ruff check`) | [pyproject.toml](../../pyproject.toml) | `backend/`, `release/`, `tests/` |
| Rust lint (`clippy -D warnings`) | `desktop/Cargo.toml` | `workstation-core`, `src-tauri` |
| Android lint & R8 (`lintDebug`, `assembleRelease`) | `android/app/build.gradle`, `proguard-rules.pro` | `android/` |
| PR body template | [.github/pull_request_template.md](../../.github/pull_request_template.md) | All PRs (`beta`, promotion to `main`) |
