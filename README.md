<div align="center">

<a href="https://github.com/weiihengg/audio-lifelog">
  <img src="https://img.shields.io/badge/-1D1D1F?style=for-the-badge&amp;logo=data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHZpZXdCb3g9IjAgMCA1MTIgNTEyIj48cmVjdCB3aWR0aD0iNTEyIiBoZWlnaHQ9IjUxMiIgcng9IjExMiIgZmlsbD0iIzFEMUQxRiIvPjxwYXRoIGQ9Ik0xMzYgMzg4VjIzNmExMjAgMTIwIDAgMCAxIDI0MCAwdjE1MiIgZmlsbD0ibm9uZSIgc3Ryb2tlPSIjZmZmIiBzdHJva2Utd2lkdGg9IjI4IiBzdHJva2UtbGluZWNhcD0icm91bmQiLz48cGF0aCBkPSJNMTg0IDM4OFYyNDhhNzIgNzIgMCAwIDEgMTQ0IDB2MTQwIiBmaWxsPSJub25lIiBzdHJva2U9IiNmZmYiIHN0cm9rZS13aWR0aD0iMTYiIHN0cm9rZS1saW5lY2FwPSJyb3VuZCIgb3BhY2l0eT0iLjU1Ii8%2BPHBhdGggZD0iTTIwNyAyODZoMTRsMTYtMzggMjYgNzYgMjAtNTAgMTQgMTJoOCIgZmlsbD0ibm9uZSIgc3Ryb2tlPSIjZmZmIiBzdHJva2Utd2lkdGg9IjE4IiBzdHJva2UtbGluZWNhcD0icm91bmQiIHN0cm9rZS1saW5lam9pbj0icm91bmQiLz48cGF0aCBkPSJNMTEyIDM4OGgyODgiIHN0cm9rZT0iI2ZmZiIgc3Ryb2tlLXdpZHRoPSIyOCIgc3Ryb2tlLWxpbmVjYXA9InJvdW5kIi8%2BPC9zdmc%2B&amp;logoColor=white" alt="MemoryPalace logo" width="60" height="48" />
</a>

# MemoryPalace

**Your voice, remembered locally.**

MemoryPalace is a private, local-first audio lifelog. It captures audio while your Android phone rests on a desk, syncs it to your own computer, and turns it into timestamped transcripts and AI notes — with no cloud service, no accounts, and no telemetry.

<p>
  <a href="https://github.com/weiihengg/audio-lifelog/releases"><img src="https://img.shields.io/github/v/release/weiihengg/audio-lifelog?include_prereleases&amp;sort=semver&amp;label=release&amp;color=1D1D1F" alt="Latest release" /></a>
  <a href="https://github.com/weiihengg/audio-lifelog/actions/workflows/release.yml"><img src="https://github.com/weiihengg/audio-lifelog/actions/workflows/release.yml/badge.svg?branch=beta" alt="Release workflow" /></a>
  <a href="#license"><img src="https://img.shields.io/badge/license-MIT-1D1D1F" alt="MIT License" /></a>
  <img src="https://img.shields.io/badge/platform-macOS%20Apple%20Silicon%20%C2%B7%20Windows%20x64%20%C2%B7%20Android%2012%2B-1D1D1F" alt="Platforms: macOS Apple Silicon, Windows x64, Android 12+" />
</p>

</div>

---

## Why MemoryPalace

- **Private by architecture.** No cloud accounts, no analytics, no telemetry. Audio, transcripts, and summaries are stored on hardware you own by default; AI Notes sends transcript text only to the AI server you configure.
- **Quiet by design.** It is not a 24/7 recorder. Capture triggers only when your phone rests on a desk and is still — optionally restricted to a whitelist of trusted Wi-Fi networks. The interface follows a calm, monochrome "Quiet Instrument" aesthetic.
- **Yours to keep.** Recordings and notes live in ordinary local folders (`Lifelog` in your home directory by default) as audio files, JSON transcripts, and plain-text summaries. Bring your own local AI models.
- **A complete pipeline.** Context-aware capture, QR-paired encrypted phone-to-computer sync, local transcription, and local-by-default AI summaries — from pocket to readable notes.

---

## Features

### Android capture (Android 12+)

- **Context-aware recording** — starts when the phone is still and resting face-up or face-down on a desk. An optional Wi-Fi whitelist (off by default) narrows capture to trusted networks; desk trigger mode and a 15/30/60-second pause-and-resume grace window are configurable.
- **Guards against noise** — transit motion guard (walking, running, cycling, vehicles), call/audio-focus interruptions, optional auto-arm when rejoining an allowed Wi-Fi network (requires the Wi-Fi whitelist), and optional 30/60-minute session chunking.
- **Efficient audio** — 16 kHz mono Opus in Ogg (AAC fallback), typically 11–14 MB per recorded hour.
- **Transparent controls** — a persistent low-priority notification while armed or recording, a Quick Settings tile, an explicit battery-optimization prompt, haptic feedback, and an audit dashboard with playback and a real waveform scrubber. The service never auto-arms after a reboot or force-stop.
- **Nothing Glyph Matrix hooks (experimental)** — reflection-based scaffolding for the rear-panel Glyph Matrix on compatible Nothing phones (13×13 and 25×25 matrices). Full integration requires the proprietary Nothing Glyph SDK and is on the roadmap.
- **Sync, storage, and updates** — scheduled WorkManager sync (Off / Daily / Weekly) with independent charging and unmetered-Wi-Fi requirements, manual **Sync Now**, **Test Connection**, local audio retention (24 h / 48 h / manual), and a Stable / Beta update channel.

### Desktop workstation (macOS · Windows)

- **Native Tauri v2 app** — a Rust core with a lightweight frontend, organized as a quiet three-pane workspace: **Inbox**, **All Notes**, and **Needs Retry**, plus search and Settings (`⌘,` on macOS).
- **Read and listen** — Notes, Transcript, and Files tabs; timestamped transcript segments; a real-amplitude waveform scrubber for playback; copy, save, and reveal-in-folder actions.
- **Import audio** — bring in `.ogg`, `.opus`, `.m4a`, `.wav`, or `.mp3` files alongside phone captures.
- **Live phone link** — sidebar status distinguishes waiting for phone, connected, receiving audio, transcribing, writing notes, offline, and connection issues, with relative last-seen times.
- **Protected local receiver** — HTTPS receiver with a self-signed certificate whose SHA-256 fingerprint is pinned during QR/setup-code pairing, a shared pairing token, and SHA-256 digest verification when the client supplies checksums (the Android app does).
- **Local storage you control** — choose any storage folder (default: `Lifelog` in your home directory, `~/Lifelog` on macOS). On disk, sessions move through `Incoming` → `Processing` → `Archive`; the interface calls these **Inbox**, **Working**, and **Notes**.
- **Two update channels** — Stable and Beta channels with in-app update checks from GitHub Releases.

### AI Notes — bring your own model

- Summarizes transcripts through any OpenAI-compatible `/v1` chat-completions server. Local models are the default; remote **HTTPS** endpoints can be used through **Custom Server**, and transcript text is sent only to the server you configure.
- Built-in presets for **Ollama** (`http://127.0.0.1:11434/v1`), **LM Studio** (`http://127.0.0.1:1234/v1`), and **Custom Server**, with connection testing, model discovery, and an optional API key stored only in local app configuration.
- Summaries can be run per recording on demand, or automatically after transcription with the opt-in **Summarize automatically after transcribing** toggle (off by default).
- [oMLX](https://github.com/jundot/omlx) (Apple Silicon, macOS 15+) is supported today through **Custom Server** at `http://127.0.0.1:8000/v1` and is planned to become the default macOS preset.

### Local transcription

- **Current beta:** click **Transcribe** on a recording (or let automatic summarization follow it). The desktop app runs the bundled `backend/verify_audio.py` script, which uses `faster-whisper` with word timestamps and VAD on CPU (`int8`), with accuracy profiles `tiny`, `base`, `small`, and `medium`. This beta path needs host Python, FFmpeg, and the Python requirements listed under [Transcription setup](#transcription-setup-current-beta).
- **In development:** a native Rust transcription engine with Whisper (GGML) and Parakeet models, in-app verified model downloads, and Metal/Vulkan acceleration — no host Python or FFmpeg required. See [Roadmap](#roadmap) for the planned engine and model catalog.

### Headless and developer toolkit

- **`backend/ingestion_server.py`** — a standalone FastAPI ingestion receiver for headless workstations: pre-shared token authentication (`LIFELOG_TOKEN`), required SHA-256 verification of audio and metadata, local staging, optional mDNS advertisement (`_lifelog._tcp.local.`), and handoff to the verifier. It serves plain HTTP, so run it only on trusted local/private networks or behind a TLS proxy.
- **`backend/verify_audio.py`** — an offline verifier CLI that probes audio with `ffprobe`, runs `faster-whisper`, and emits a JSON report with duration, container/codec facts, dropped-frame gaps, timestamped segments, and average word confidence.

---

## Architecture

```text
┌────────────────────────────────────────────┐
│ Android phone — MemoryPalace capture       │
│ sensor fusion → trigger → Opus recording   │
│ audit · retention · HTTPS sync             │
└──────────────────────┬─────────────────────┘
                       │ HTTPS · paired token · pinned cert (QR pairing)
                       │ LAN or Tailscale
┌──────────────────────▼─────────────────────┐
│ Desktop workstation — Tauri v2 + Rust      │
│ HTTPS receiver → Lifelog storage folder    │
│ Incoming → Processing → Archive            │
│ local transcription · AI Notes             │
└──────────────────────┬─────────────────────┘
                       │ OpenAI-compatible /v1 (configured server)
              ┌────────▼─────────┐
              │ Local LLM server │
              │ Ollama / LM      │
              │ Studio / oMLX    │
              └──────────────────┘
```

**Edge capture, local compute.** The phone is deliberately a low-power sensor and buffer: it records locally, shows an honest persistent notification, and syncs in the background. The desktop workstation handles storage, transcription, and summarization.

**Storage layout.** The default storage root is the `Lifelog` folder in your home directory (`~/Lifelog` on macOS, and on Linux when building from source; `%USERPROFILE%\Lifelog` on Windows; configurable in Settings):

```text
~/Lifelog/
├── Incoming/<session_id>/   # uploads waiting to be processed (Inbox)
├── Processing/              # sessions currently being transcribed (Working)
└── Archive/<session_id>/    # audio, transcript.json, optional summary.txt (Notes)
```

**Transport.** The desktop receiver listens over HTTPS on port 8765 with a generated self-signed certificate. Its QR code and setup code share `{ url, token, cert_sha256 }`; the Android app pins that certificate fingerprint for the paired connection and sends the token with every request. The receiver verifies `X-Lifelog-SHA256` and `X-Lifelog-Metadata-SHA256` whenever the client supplies them and rejects mismatches. The Android client supplies both; the standalone Python ingestion server requires both. Uploads without digest headers are accepted but recorded as unverified, and locally imported files are not hashed.

**Standalone mode.** The Python ingestion server and verifier in `backend/` remain supported tools for headless or scripted workflows. The planned native Rust transcription engine replaces only the desktop app's dependency on host Python for transcription; it does not remove these standalone tools.

---

## Installation

> **Note on names:** MemoryPalace builds are currently published from the legacy [`weiihengg/audio-lifelog`](https://github.com/weiihengg/audio-lifelog) repository and still use the `Audio-Lifelog Workstation` app name, `audio-lifelog` Homebrew cask, and legacy bundle identifiers while the MemoryPalace rename rolls out across releases. The downloads and commands below work today.

Prebuilt installers are on the [Releases page](https://github.com/weiihengg/audio-lifelog/releases):

| Platform | Requirements | File |
|---|---|---|
| macOS | macOS 13 Ventura or later, Apple Silicon (M-series) | `Audio-Lifelog.Workstation_<version>_aarch64.dmg` |
| Windows | Windows 10 or 11, x64 | `Audio-Lifelog.Workstation_<version>_x64-setup.exe` |
| Android | Android 12 (API 31) or later | `lifelog-release.apk` |

The `beta` branch publishes **Beta** prereleases (`vX.Y.Z-beta.N`, marked Pre-release). Stable releases are promoted from `beta` to `main` (`vX.Y.Z`, marked Latest). Both channels are selectable in the apps' update settings.

### macOS (Apple Silicon)

1. Download the latest `.dmg` from [Releases](https://github.com/weiihengg/audio-lifelog/releases) (or choose a Beta prerelease for the newest changes).
2. Open the disk image and drag **Audio-Lifelog Workstation** into **Applications**.
3. macOS builds are currently unsigned and not notarized, so Gatekeeper will block a normal first launch. Clear the quarantine flag once after installing:

   ```bash
   xattr -cr "/Applications/Audio-Lifelog Workstation.app"
   ```

   If Gatekeeper still blocks launch, go to **System Settings → Privacy & Security** and click **Open Anyway** (on macOS 13–14 you can also right-click the app in Finder and choose **Open**).
4. Launch the app and open **Settings** (`⌘,` on macOS) → **Phone & Sync**.

**Homebrew (alternative).** The Homebrew cask clears the quarantine flag for you:

```bash
brew tap weiihengg/audio-lifelog https://github.com/weiihengg/audio-lifelog
brew install --cask audio-lifelog
```

The in-repo casks currently pin `v0.0.5` and are updated separately from GitHub Releases; for the newest Stable or Beta build, use the direct `.dmg` above. The `audio-lifelog` and `audio-lifelog@beta` casks conflict with each other, so install one at a time. `brew uninstall --zap` also removes `~/Lifelog`, so back up your archive first.

### Windows (x64)

1. Download `Audio-Lifelog.Workstation_<version>_x64-setup.exe` from [Releases](https://github.com/weiihengg/audio-lifelog/releases).
2. Run the installer. Builds are currently unsigned, so Windows SmartScreen may warn you: choose **More info** → **Run anyway**.
3. Launch the app and open **Settings** → **Phone & Sync**.

### Android (12+)

1. Download `lifelog-release.apk` from [Releases](https://github.com/weiihengg/audio-lifelog/releases) on your phone. The APK is signed with the project release key.
2. Allow installs from your browser or file manager when prompted ("Install unknown apps") and install the APK.
3. On first launch, allow microphone and notifications. Additional permissions are requested only when you enable the related feature: activity recognition for the transit motion guard, and location for the optional Wi-Fi whitelist. You will also be offered the battery-optimization exemption so the sensor listener can survive Doze.
4. Tap **Arm service**. A persistent low-priority notification appears whenever capture is armed or recording.

The app is distributed by direct APK sideload; it is not on Google Play. Updates use the same Stable / Beta channel selector found in Settings → About & Updates.

---

## Getting started

### 1. Pair your phone with your computer

1. Start the desktop app and open **Settings** (`⌘,` on macOS) → **Phone & Sync**. Pick an address your phone can reach (your LAN IP or Tailscale address).
2. Pair using either method:
   - **Scan the QR code:** on Android, open **Settings → Scan Pairing QR**. The built-in CameraX + ZXing Core scanner works fully offline, uses no Google Play Services, and only asks for camera permission when opened.
   - **Use a setup code:** expand **Connection details** on the desktop, click **Copy Setup Code**, and paste it in the Android pairing fallback dialog.
3. Tap **Test Connection** on the phone, then use **Sync Now** or enable a Daily / Weekly Auto-Sync schedule. The desktop sidebar shows the live connection state.

The pairing QR and setup code contain the receiver URL, the pairing token, and the TLS certificate fingerprint (`cert_sha256`), which the Android app pins for the paired connection. The pairing key can be rotated at any time with **Reset Key** on the desktop; re-pair the phone afterward.

### 2. Transcribe a recording

Select a recording in the desktop app and click **Transcribe**. Until the native in-house engine ships, the beta desktop transcription path needs a few prerequisites on the computer running the workstation.

#### Transcription setup (current beta)

**macOS:**

```bash
# from a clone of this repository
brew install python ffmpeg
python3 -m pip install --user --break-system-packages -r backend/requirements-verify.txt
```

**Windows** (install Python 3 and FFmpeg first, then from a clone of this repository):

```powershell
py -m pip install --user -r backend\requirements-verify.txt
```

**Linux / other:**

```bash
python3 -m pip install --user -r backend/requirements-verify.txt
```

The app looks for `python3` in standard Homebrew and system locations on macOS (`/opt/homebrew/bin/python3`, `/usr/local/bin/python3`, `/usr/bin/python3`, then `python3` on `PATH`), and for `python` / `py` / `python3` on Windows. `ffmpeg` and `ffprobe` must be on `PATH`. On macOS, a Finder-launched app does not inherit your shell `PATH` or environment; to point it at a specific interpreter, run once, then quit and relaunch the app (repeat after reboot or set it in a LaunchAgent):

```bash
launchctl setenv PYTHON_BIN /opt/homebrew/bin/python3
```

The first transcription downloads the selected Whisper model from Hugging Face into a local cache; transcription itself then runs offline. Choose the accuracy profile in **Settings → Transcription**, and optionally change the storage folder there as well.

### 3. Configure AI Notes (optional)

AI Notes sends transcript text only to the server you configure. Run a local OpenAI-compatible server (or use a remote HTTPS endpoint via **Custom Server**), then open **Settings → AI Notes**:

| Provider | Server address | Notes |
|---|---|---|
| **Ollama** | `http://127.0.0.1:11434/v1` | Built-in preset |
| **LM Studio** | `http://127.0.0.1:1234/v1` | Built-in preset |
| **oMLX** | `http://127.0.0.1:8000/v1` | Select **Custom Server**; Apple Silicon Macs on macOS 15+ (16 GB+ RAM recommended) |
| **Custom** | Any OpenAI-compatible `/v1` | `https://` for remote hosts; `http://` only on loopback, private/local addresses, Tailscale, or `.local` |

Click **Test Connection** to probe `/models`, choose or type a model name, optionally add an API key, and click **Save**. Leave **Summarize automatically after transcribing** off if you prefer to run **Summarize** manually from each recording.

### 4. Read, export, and organize

- **Inbox** holds recordings that have arrived from your phone or were imported locally.
- **All Notes** holds transcribed recordings; switch between **Notes**, **Transcript**, and **Files** in the inspector.
- **Needs Retry** collects failed transcriptions or summaries with their error message so you can try again without losing the original audio.
- Use **Copy**, **Save As…**, or **Show in Folder** to export or locate files. Everything in the archive stays readable without MemoryPalace.

---

## Privacy & security

- **Local by default.** No cloud service, no accounts, no analytics, and no telemetry. Transcription and local AI run on your computer; AI Notes sends transcript text only to the server you configure (local by default; remote HTTPS endpoints are allowed through Custom Server). The apps contact Hugging Face for first-time Whisper model downloads and GitHub for release/update checks (Android checks for updates on launch by default; desktop checks on request).
- **Protected phone-to-desktop sync.** The desktop receiver serves HTTPS with a generated self-signed certificate. The desktop QR/setup code includes the certificate's SHA-256 fingerprint (`cert_sha256`), which the Android app pins for the paired connection; every request is authenticated with the shared pairing token (`X-Lifelog-Token`). Manual connection settings that omit the fingerprint or use plain HTTP are not pinned — use the desktop QR/setup code for pairing.
- **Integrity checks when supplied.** The Android client sends SHA-256 digests for both audio and metadata (`X-Lifelog-SHA256`, `X-Lifelog-Metadata-SHA256`). The desktop receiver verifies both when those headers are present, rejects mismatches, and records each stored file as verified or unverified; digest-less uploads are accepted as unverified. The standalone Python ingestion server requires both digests. Locally imported files are not hashed.
- **No silent recording.** Capture requires arming — manually in the app or through the opt-in Wi-Fi-rejoin auto-arm — and shows a persistent foreground notification. The service never auto-arms after reboot or force-stop. Recordings live in app-private storage on the phone and are removed according to your retention setting after successful sync.
- **Network boundaries (client-side).** In the Android sync transport and desktop AI client, `https://` is allowed to any host, while cleartext `http://` is permitted only for loopback, private/local network addresses, Tailscale (`100.64.0.0/10`, `*.ts.net`), and `*.local`; public cleartext HTTP fails closed. The standalone Python ingestion server itself serves plain HTTP on port 8765, so run it only on trusted local/private networks or behind a TLS proxy.
- **Offline QR pairing.** The Android QR scanner runs entirely on-device with CameraX and ZXing Core (no Play Services, no network), requests camera permission only when opened, and does not log scanned payloads.
- **Local secrets and files.** Pairing tokens and optional AI API keys are stored in local app configuration, never in the repository. The archive folder (`~/Lifelog` on macOS) contains plain files you can inspect, back up, or delete.
- **Responsible disclosure.** Please report security vulnerabilities privately through GitHub's security advisory feature on this repository rather than opening a public issue with exploit details.

---

## Roadmap

MemoryPalace is under active development. The `beta` branch is the default development line and publishes prereleases; stable releases are promoted from `beta` to `main`.

### MemoryPalace rename

The project is moving from its legacy `Audio-Lifelog` name to **MemoryPalace** across code, package and bundle identifiers, release artifact names, Homebrew casks, and repository metadata. Until the rename ships, existing release files, installed app names, local archives, pairing tokens, and bundle identifiers continue to work with their legacy identifiers as noted in [Installation](#installation).

### Native local transcription (in development)

The desktop transcription path is moving from host-Python `faster-whisper` to an in-process Rust engine:

- **Engines:** Whisper GGML models via whisper.cpp, plus Parakeet TDT 0.6B v3 (int8 ONNX) for fast transcription of 25 European languages. Audio decoding moves to pure Rust (Opus, AAC/M4A, WAV, MP3, FLAC) — no Python sidecar and no `ffprobe` subprocess for desktop transcription.
- **Model manager:** Settings → Transcription will list curated models with size, language coverage, license, benchmark-backed accuracy bars, and a hardware-aware recommendation. Downloads are explicit (never automatic), show live progress with cancel and retry, verify SHA-256 checksums, install atomically, check free disk space, and work offline once installed.
- **Default model:** `whisper-large-v3-q5_0` (Whisper Large v3, 99 languages) is preselected for fresh installs and is never downloaded without a click. The retired `medium` profile maps to it; existing `tiny`/`base`/`small` choices are preserved.
- **Acceleration:** Metal on macOS Apple Silicon; Vulkan by default on Windows with automatic CPU fallback (CUDA optional and off by default); CPU on Linux for development and CI. The active backend is shown in the app.
- **Long audio:** bounded chunking with overlap and monotonic timestamps, with the final chunk always transcribed.
- **Scope:** replaces only the desktop app's transcription path. AI Notes, ingestion, and the standalone Python verifier/ingestion server remain unchanged.

<details>
<summary><strong>Planned transcription model catalog</strong></summary>

| Model | Family | Languages | Download size | Accuracy (LibriSpeech clean, 100% − WER) | License |
|---|---|---|---|---|---|
| `whisper-tiny` | Whisper | 99 | 74 MiB | 93.1% | MIT |
| `whisper-base` | Whisper | 99 | 141 MiB | 95.19% | MIT |
| `whisper-small` | Whisper | 99 | 465 MiB | 96.63% | MIT |
| `whisper-large-v3-turbo-q5_0` | Whisper | 99 | 547 MiB | 98.08% | MIT |
| `whisper-large-v3-q5_0` **(default)** | Whisper | 99 | 1.01 GiB | 98.15% | MIT |
| `parakeet-tdt-0.6b-v3-int8` | Parakeet | 25 European | 630 MiB | 98.07% | CC-BY-4.0 (NVIDIA) |

Accuracy bars are English LibriSpeech test-clean scores (`100% − WER`); Whisper numbers come from the whisper.cpp LibriSpeech benchmark (quantized `q5_0` builds may differ slightly from reference weights), and Parakeet's figure comes from NVIDIA's model card. Parakeet TDT 0.6B v3 is licensed CC-BY-4.0 by NVIDIA; attribution will be included wherever the model is distributed. The catalog, sizes, and hashes are pinned at implementation time.

</details>

### oMLX as the macOS default for AI Notes

On Apple Silicon Macs (macOS 15+, 16 GB+ RAM recommended), oMLX provides a fast local MLX-backed OpenAI-compatible server at `http://127.0.0.1:8000/v1`. It works with MemoryPalace today through **Custom Server**, and it is planned to become the default macOS preset in a future update. Ollama, LM Studio, and custom servers remain available.

### Hindsight long-term memory (planned)

Optional integration with a self-hosted Hindsight instance for long-term memory (`retain`, `recall`, `reflect`), defaulting to a local endpoint such as `http://127.0.0.1:8888`. It will remain an external service — never bundled into the desktop installer — with per-session indexing status and retry support.

### Nothing Glyph SDK (research)

The official Nothing OS Glyph Matrix SDK is proprietary and not included in this repository. MemoryPalace keeps reflection-based hardware Glyph hooks for compatible Nothing phones; full official SDK integration is tracked as research pending SDK access and physical-device testing on Phone (3) / Phone (4a) Pro.

### Phone connection polish

Ongoing polish of the live phone-to-desktop link states and pairing flow across Android and Desktop, including built-in offline QR scanning and hardened pairing payload validation.

### Known limitations

- macOS builds are Apple Silicon only (macOS 13+) and are currently unsigned and not notarized.
- Windows builds are unsigned NSIS installers, so SmartScreen warnings are expected.
- Android is sideload-only (Android 12+); no Play Store distribution.
- Desktop transcription in the current beta requires Python 3, FFmpeg, and the verifier requirements until the native engine lands.
- Full Nothing Glyph Matrix SDK integration is not yet available.

---

## Repository structure

```text
.
├── android/          # Android app (Java): capture service, sensor fusion, sync, audit
├── desktop/          # Tauri v2 workstation app
│   ├── crates/workstation-core/   # Rust core: receiver, TLS, storage, processor, LLM, network policy
│   ├── src-tauri/                 # Tauri commands, bundling, resources
│   └── src/                       # Desktop UI (vanilla JS + Vite)
├── backend/          # Python ingestion server + standalone verify_audio.py verifier
├── release/          # Release contract, versioning, release notes helpers
├── Casks/            # Homebrew casks: audio-lifelog (stable) and audio-lifelog@beta
├── scripts/          # Acceptance and fixture tooling
├── tests/            # Python unit and acceptance test suites
└── .github/          # CI, test gate, and release workflows
```

---

## Development

### Prerequisites

- **Desktop:** Node.js 20+, Rust stable, and Tauri v2 system dependencies. On Debian/Ubuntu:
  ```bash
  sudo apt-get install -y build-essential pkg-config libssl-dev libgtk-3-dev \
    libwebkit2gtk-4.1-dev libayatana-appindicator3-dev librsvg2-dev
  ```
- **Android:** JDK 17, Android SDK platform 34, and build-tools 34.0.0. Point `local.properties` at the SDK (`sdk.dir=/path/to/Android/Sdk`).
- **Python (backend, release tooling, tests):** Python 3.10+ with `backend/requirements-ingestion.txt` and `backend/requirements-verify.txt`, plus `ruff` (`python3 -m pip install --user ruff`) for the lint check.

### Running from source

```bash
# Desktop workstation (Tauri dev + Vite)
cd desktop
npm ci
npm run tauri dev
```

```bash
# Android debug APK
cd android
./gradlew assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk
```

Python tools live in `backend/`: `python3 backend/verify_audio.py --help` and `python3 backend/ingestion_server.py --help`.

### Tests and checks

```bash
# Python
ruff check backend release tests
python3 -m unittest discover -s tests -v

# Desktop frontend and Rust
cd desktop && npm ci && npm run build && node --test tests/*.test.mjs && cd ..
cargo test --manifest-path desktop/Cargo.toml -p workstation-core
cargo check --manifest-path desktop/Cargo.toml
cargo clippy --manifest-path desktop/Cargo.toml --all-targets -- -D warnings

# Android
cd android && ./gradlew clean testDebugUnitTest assembleDebug --console=plain
```

On an aarch64 Linux host, Android's AGP downloads an x86_64 `aapt2` binary that runs under qemu-user; supply an amd64 sysroot to run resource tasks:

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
export QEMU_LD_PREFIX="$HOME/.local/share/aapt2-amd64-sysroot"
```

Without `QEMU_LD_PREFIX`, resource processing fails with `qemu-x86_64: Could not open '/lib64/ld-linux-x86-64.so.2'`.

---

## Contributing

Contributions are welcome — bug reports, platform testing, accessibility fixes, design polish, and documentation improvements alike.

1. Open an issue to discuss substantial features or changes before starting.
2. Branch from `beta` (for example `fix/<slug>`, `feat/<version>-<slug>`, or `chore/<slug>`) and keep changes focused.
3. Follow the project's default boundaries:
   - Keep everything local-first and privacy-preserving: no telemetry, no required cloud services, and no silent network calls.
   - Keep dependencies and installer size minimal; avoid bundled runtimes that are not essential.
   - Respect the monochrome "Quiet Instrument" design language: plain-English labels, accessible contrast and focus states, honest status feedback, and no decorative UI noise.
   - Never commit secrets, keystores, tokens, or generated build output.
4. Run the relevant tests and lint checks above. In your pull request, describe what changed, how it was verified, any user-interface walkthrough performed, which scenarios and edge cases you checked, and any platform/hardware gaps you could not execute (for example macOS or Windows installers on a Linux host).
5. Open pull requests against **`beta`**. Stable releases are promoted from `beta` to `main` by maintainers.

Use Conventional Commit-style summaries (`feat:`, `fix:`, `docs:`, `refactor:`, `test:`, `chore:`) and keep PR titles imperative and concise.

---

## Brand & logo

MemoryPalace's logo is a **palace arch enclosing a voice waveform** — a quiet "memory palace" for spoken moments. It is a monochrome glyph (white strokes on an ink `#1D1D1F` rounded tile) designed to stay legible from a phone home screen down to a small status-bar icon. Pair it with the tagline **"Your voice, remembered locally."**; no separate wordmark or custom typeface is required.

<details>
<summary><strong>Logo SVG source (512 × 512)</strong></summary>

```xml
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512" role="img" aria-labelledby="mp-title mp-desc">
  <title id="mp-title">MemoryPalace</title>
  <desc id="mp-desc">A palace arch enclosing a voice waveform on an ink tile.</desc>
  <rect width="512" height="512" rx="112" fill="#1D1D1F"/>
  <path d="M136 388V236a120 120 0 0 1 240 0v152" fill="none" stroke="#FFFFFF" stroke-width="28" stroke-linecap="round"/>
  <path d="M184 388V248a72 72 0 0 1 144 0v140" fill="none" stroke="#FFFFFF" stroke-width="16" stroke-linecap="round" opacity=".55"/>
  <path d="M207 286h14l16-38 26 76 20-50 14 12h8" fill="none" stroke="#FFFFFF" stroke-width="18" stroke-linecap="round" stroke-linejoin="round"/>
  <path d="M112 388h288" stroke="#FFFFFF" stroke-width="28" stroke-linecap="round"/>
</svg>
```

For light surfaces, remove the `<rect>` tile and render the strokes in `#1D1D1F`. For the app icon, keep the `#1D1D1F` rounded tile with white strokes.

</details>

---

## Acknowledgements

MemoryPalace builds on excellent open-source work:

- [Whisper](https://github.com/openai/whisper) (MIT) and [whisper.cpp](https://github.com/ggerganov/whisper.cpp) (MIT)
- [faster-whisper](https://github.com/SYSTRAN/faster-whisper) and CTranslate2 (MIT), used by the current beta verifier
- [FFmpeg](https://ffmpeg.org/) for audio probing/decoding in the current beta verifier
- NVIDIA **Parakeet TDT 0.6B v3** (CC-BY-4.0) and its [community ONNX export](https://huggingface.co/istupakov/parakeet-tdt-0.6b-v3-onnx), planned for the native transcription engine
- [oMLX](https://github.com/jundot/omlx), planned as the default macOS AI server preset
- [Tauri](https://tauri.app/) and the Rust, Android, and Python ecosystems that power the apps

Third-party models and tools remain under their own licenses. Model weights are not distributed in this repository.

---

## License

MemoryPalace is released under the **MIT License**.

```text
MIT License

Copyright (c) 2026 weiihengg

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
