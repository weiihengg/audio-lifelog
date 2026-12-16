# Desktop Release Pipeline, Light Monochrome UI & GitHub Self-Updater Spec

## 1. Overview
Deliver a simple, secret-free GitHub Actions release pipeline for the **Audio-Lifelog Workstation** desktop app (`desktop/`), producing **macOS `.dmg`** (`aarch64-apple-darwin`) and **Windows x64 `.exe`** (`x86_64-pc-windows-msvc`) installers on every push to `main`.

Desktop releases are **split from mobile** (`ci-release.yml` / `latest-main`) and published under versioned tags `desktop-v<version>.<run_number>` (e.g., `desktop-v0.0.8.42`). The Desktop UI is aligned with **"The Quiet Instrument"** light monochrome design (`INTENT_UI_UX.md`, ADR `0008`) and includes a working **Check Updates** button that fetches the latest `desktop-v*` release from GitHub.

---

## 2. Architecture & Design Decisions

### 2.1 CI & Release Pipeline (`.github/workflows/desktop-release.yml`)
- **Triggers:** `push` to `main`, `pull_request` (on `desktop/**` or workflow changes), and `workflow_dispatch`.
- **Gate (`test-core`):** Runs `cargo test --manifest-path desktop/Cargo.toml -p workstation-core` and `node --test` on `desktop/tests/*.test.mjs`. Release jobs `needs: test-core` and run only on `push` to `main` (or `workflow_dispatch`).
- **Build Matrix (`build-desktop`):**
  - `macos-latest` (`--target aarch64-apple-darwin`, `--bundles dmg`) -> produces `.dmg`
  - `windows-latest` (`--target x86_64-pc-windows-msvc`, `--bundles nsis`) -> produces `.exe`
- **Unsigned First:** `createUpdaterArtifacts` is set to `false` in `desktop/src-tauri/tauri.conf.json` so no `TAURI_SIGNING_PRIVATE_KEY` or OS code-signing secrets are required.
- **Versioned Release Tag (`publish-release`):**
  - Reads `version` from `desktop/src-tauri/tauri.conf.json` and computes `desktop-v<version>.<github.run_number>`.
  - Publishes `.dmg` and `.exe` assets to GitHub Releases using `softprops/action-gh-release@v2` (separate from mobile's `latest-main`).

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
  - Provide an inline update status indicator and action button in the header (`Check Updates` -> `Up to date` / `Download v0.0.8.42`).

### 2.3 In-App GitHub Release Updater (`desktop/src/updater.js`)
- Queries `https://api.github.com/repos/weiihengg/audio-lifelog/releases?per_page=20`.
- Filters to published (non-draft, non-prerelease) releases with tags matching `desktop-v*`.
- Compares numeric version segments (`[major, minor, patch, build]`) against the running app version from `get_status`.
- Selects the `.dmg` asset on macOS or `.exe` asset on Windows and triggers download/open when the user clicks **Download Update**.

---

## 3. TDD Seams (To Confirm Before Implementation)

| Seam | Interface | What It Catches | What It Misses |
| :--- | :--- | :--- | :--- |
| **1. Updater Logic** (`desktop/src/updater.js` via `node --test`) | `parseVersion`, `isNewerVersion`, `selectInstallerAsset`, `checkLatestDesktopRelease` | Tag parsing bugs, version comparison/downgrade bugs, wrong OS asset selection, API error handling | Live GitHub API network & Tauri webview DOM click |
| **2. Workflow Contract** (`tests/unit/test_desktop_release_workflow.py` via `unittest`) | Parsed YAML of `.github/workflows/desktop-release.yml` + `tauri.conf.json` | Missing `test-core` gate, accidental `latest-main` tag, missing `.dmg`/`.exe` targets, secret dependencies | Actual GitHub Actions macOS/Windows runner execution |
| **3. Rust Core** (`cargo test -p workstation-core`) | Existing Rust receiver & storage unit tests | Receiver HTTP/TLS/SHA-256 regressions | Tauri UI/bundle packaging |
