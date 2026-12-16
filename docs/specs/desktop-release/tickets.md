# Desktop Release, Light Monochrome UI & GitHub Self-Updater — Tickets

Derived from [spec.md](./spec.md). Each ticket is implemented test-first (`/tdd`) on its own branch with a focused Pull Request.

---

## Ticket 1 — In-App GitHub Release Updater (`ticket/89-desktop-updater-logic`)
**Goal:** Replace the unconfigured `tauri-plugin-updater` call with a zero-secret GitHub Releases API updater so the **Check Updates** button works with unsigned `.dmg` and `.exe` releases.

- **TDD Seam:** `desktop/src/updater.js` (`parseVersion`, `isNewerVersion`, `selectInstallerAsset`, `checkLatestDesktopRelease`) tested via `node --test` in `desktop/tests/updater.test.mjs`.
- **Implementation:**
  - Pure ESM module `desktop/src/updater.js` that parses `desktop-v<version>.<build>` tags, compares against the running `currentVersion`, selects `.dmg` (macOS) or `.exe` (Windows) assets, and returns structured status.
  - Wire `#check-update-btn` and inline `#update-status` in `desktop/index.html` and `desktop/src/main.js` to show `Checking…`, `Up to date (vX.Y.Z)`, or a `Download vX.Y.Z.N` action that opens/downloads the installer URL.
- **Acceptance Criteria:**
  - `node --test desktop/tests/updater.test.mjs` passes all unit tests.
  - `cargo test --manifest-path desktop/Cargo.toml -p workstation-core` passes.

---

## Ticket 2 — Light Monochrome UI Alignment (`ticket/90-desktop-light-monochrome-ui`)
**Goal:** Align the Desktop Workstation UI with **"The Quiet Instrument"** light monochrome design (`INTENT_UI_UX.md`, ADR `0008`).

- **Implementation:**
  - Update `desktop/src/styles.css` to Pure Paper White (`#FFFFFF`) canvas, Warm Off-White (`#F9FAFB`) cards with `#E5E7EB` hairline borders, Jet Black (`#111827`) typography/primary actions, Medium Slate (`#4B5563` / `#6B7280`) muted text, and Forest Green (`#059669`) verified/running status dot.
  - Add the permanent Trust Badge (`Sandboxed · Local Ingestion Only · Zero Cloud Telemetry`) in `desktop/index.html`.
  - Change `Reveal in Finder` to OS-neutral `Open Folder`.
- **Acceptance Criteria:**
  - Visual tokens in `desktop/src/styles.css` match `INTENT_UI_UX.md` Section 3.
  - All existing DOM IDs and event handlers in `desktop/src/main.js` remain intact.

---

## Ticket 3 — Split Desktop Release Pipeline (`ticket/91-desktop-release-pipeline`)
**Goal:** Configure `.github/workflows/desktop-release.yml` to run tests and publish unsigned `.dmg` (macOS `aarch64`) and `.exe` (Windows `x86_64`) installers to `desktop-v<version>.<run_number>` on every push to `main`, split from mobile's `latest-main`.

- **TDD Seam:** `tests/unit/test_desktop_release_workflow.py` (`unittest`) validating `.github/workflows/desktop-release.yml` and `desktop/src-tauri/tauri.conf.json`.
- **Implementation:**
  - Set `"createUpdaterArtifacts": false` in `desktop/src-tauri/tauri.conf.json` so no `TAURI_SIGNING_PRIVATE_KEY` secret is required.
  - Update `.github/workflows/desktop-release.yml`:
    - `test-core` job: runs `cargo test --manifest-path desktop/Cargo.toml -p workstation-core` and `node --test desktop/tests/*.test.mjs`.
    - `build-desktop` job (`needs: test-core`, `push` to `main` or `workflow_dispatch`): builds `macos-latest` (`--target aarch64-apple-darwin --bundles dmg`) and `windows-latest` (`--target x86_64-pc-windows-msvc --bundles nsis`) via `tauri-apps/tauri-action@v0` (upload-only / artifact staging, no draft release).
    - `publish-release` job (`needs: build-desktop`): computes `desktop-v<version>.<github.run_number>` from `desktop/src-tauri/tauri.conf.json` and publishes `.dmg` and `.exe` assets via `softprops/action-gh-release@v2`.
- **Acceptance Criteria:**
  - `python3 -m unittest discover -s tests -v` passes.
  - `cargo test --manifest-path desktop/Cargo.toml -p workstation-core` passes.
  - `node --test desktop/tests/*.test.mjs` passes.
