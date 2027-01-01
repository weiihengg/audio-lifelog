# Desktop Release Pipeline, Light Monochrome UI & GitHub Self-Updater Spec

> **Note:** The release branching (`beta` → `main`), SemVer tagging (`vX.Y.Z-beta.N` → `vX.Y.Z`), Homebrew cask distribution, detached updater, and removal of `tauri-plugin-updater` are now governed by [ADR 0012](../../adr/0012-beta-to-main-semver-and-build-standard.md). Where this earlier spec describes ADR 0011 (`main`-only, `v0.0.<run_number>`, registered `tauri-plugin-updater`), ADR 0012 takes precedence.

## 1. Overview
Deliver a simple, secret-free GitHub Actions release pipeline for the **Audio-Lifelog Workstation** desktop app (`desktop/`), producing **macOS `.dmg`** (`aarch64-apple-darwin`) and **Windows x64 `.exe`** (`x86_64-pc-windows-msvc`) installers on every push to `main`.

Desktop and Android ship from **one unified release line** (`.github/workflows/release.yml`). Every merge to `main` publishes tag `v<version>` (e.g. `v0.0.42`, version = `0.0.<github.run_number>`) containing the Android APK, `version.json`, the macOS `.dmg` and the Windows `.exe`. The release is marked "latest" so both updaters resolve it. See ADR `0011`.

---

## 2. Architecture & Design Decisions

### 2.1 CI & Release Pipeline (`.github/workflows/release.yml`)
- **Triggers:** `push` to `main` and `workflow_dispatch`. Pull requests run the shared `test-gate.yml` via `ci.yml`.
- **Gate (`test-gate.yml`, reusable):** Runs Gradle, Python, `cargo test` on workstation-core, and `node --test` on `desktop/tests/*.test.mjs`. Build jobs `needs` the version job, which itself `needs` the gate.
- **Build Matrix (`build-desktop`):**
  - `macos-latest` (`--target aarch64-apple-darwin`, `--bundles dmg`) -> produces `.dmg`
  - `windows-latest` (`--target x86_64-pc-windows-msvc`, `--bundles nsis`) -> produces `.exe`
- **Unsigned First:** `createUpdaterArtifacts` is `false` in `desktop/src-tauri/tauri.conf.json`. The unused `tauri-plugin-updater` plugin is removed per ADR 0012; updates are handled by the app's own self-updater (`desktop/src/updater.js` + `workstation-core::updater`), so no `TAURI_SIGNING_PRIVATE_KEY` or OS code-signing secrets are required.
- **Version Injection:** `release/set_version.py` writes the tag version into `tauri.conf.json`, `src-tauri/Cargo.toml` and `package.json`; Gradle receives `-PlifelogVersionName`/`-PlifelogVersionCode`. No version is hard-coded or committed.
- **Publish:** one `softprops/action-gh-release` step attaches all artifacts, writes a `git-cliff` body with a platform download table, and sets `make_latest: true`.

### 2.2 Desktop UI Alignment ("The Quiet Instrument")
- **Palette (`desktop/src/styles.css`):**
  - Canvas: `#FFFFFF` (Paper White)
  - Surfaces / Cards: `#F9FAFB` with `1px solid #E5E7EB` hairline borders
  - Primary Text & Actions: `#111827` (Jet Black)
  - Secondary / Muted Text: `#4B5563` / `#6B7280`
  - Status Dot (Verified / Running): `#059669` (Forest Green)
- **Trust & Clarity (`desktop/index.html`):**
  - Display the privacy Trust Badge: `Sandboxed · Local Ingestion Only · Zero Cloud Telemetry`.
  - Use OS-neutral folder action label (`Open Folder` instead of `Reveal in Finder`).
  - Provide update controls inside **Settings → Updates & Privacy** (`Check for Updates` -> `Up to date` / `Update & Restart`).

### 2.3 In-App GitHub Release Self-Updater (`desktop/src/updater.js` + `workstation-core::updater`)
- Queries `https://api.github.com/repos/weiihengg/audio-lifelog/releases?per_page=50`.
- Filters to published (non-draft; prereleases included only on the `beta` channel) releases with unified `v*` tags.
- Compares SemVer segments (including `-beta.N` prerelease ordering) against the running app version from `get_status`.
- Selects the `.dmg` (macOS), `.exe` (Windows), or `.AppImage` (Linux) asset and requires `asset.digest` (`sha256:...`). Releases missing a valid SHA-256 digest fail closed and are blocked from automatic installation.
- Clicking **Update & Restart** invokes the `install_desktop_update` Tauri IPC command — it does **not** open the browser to download a `.dmg` or perform a fresh reinstall. All existing user state, settings, pairings, and recordings are preserved across updates on both macOS and Windows.
- Rust validates the official GitHub Releases URL (rejecting traversal and percent/double-encoding such as `%25`), streams the installer directly to a private staging directory (512 MiB cap, incremental SHA-256 verification), deletes staged files on any error, spawns a detached platform helper, and exits cleanly so the helper can update in place:
  - **macOS:** always uses silent `.dmg` mount (`hdiutil attach -nobrowse -readonly`), atomic `.app` swap with backup rollback, automatic `/usr/bin/xattr -cr`, temp cleanup, and `open -n` relaunch (Homebrew upgrade is deferred until `release.yml` auto-syncs `Casks/`).
  - **Windows:** silent NSIS `/S` in-place upgrade (interactive fallback on non-zero exit), temp cleanup, and relaunch.
  - **Linux:** atomic `$APPIMAGE` swap, temp cleanup, and relaunch.
- If the app fails to exit after the helper spawns, a restart watchdog re-enables the Settings controls and reveals the secondary **Open release page** link.
- A secondary **Open release page** button appears only if automatic installation fails, the release is missing a required SHA-256 checksum, or no matching OS installer is attached to the release.

---

## 3. TDD Seams (To Confirm Before Implementation)

| Seam | Interface | What It Catches | What It Misses |
| :--- | :--- | :--- | :--- |
| **1. Updater Logic** (`desktop/src/updater.js` via `node --test`) | `parseVersion`, `isNewerVersion`, `selectInstallerAsset`, `checkLatestDesktopRelease` | Tag parsing bugs, version comparison/downgrade bugs, wrong OS asset selection, API error handling | Live GitHub API network & Tauri webview DOM click |
| **2. Workflow Contract** (`tests/unit/test_desktop_release_workflow.py` + `tests/unit/test_ci_release_contract.py` via `unittest`) | Parsed YAML of `.github/workflows/release.yml`, `ci.yml`, `test-gate.yml` + `tauri.conf.json` | Missing gate, legacy rolling tags, missing `.dmg`/`.exe` targets, secret dependencies, stale version literals | Actual GitHub Actions macOS/Windows runner execution |
| **3. Rust Core** (`cargo test -p workstation-core`) | Existing Rust receiver & storage unit tests | Receiver HTTP/TLS/SHA-256 regressions | Tauri UI/bundle packaging |
