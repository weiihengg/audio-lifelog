# Audio-Lifelog Design System

A single-page contract for humans and AI agents. Our standard is **Apple Human Interface Guidelines × Braun physical restraint × Nothing monochrome hardware honesty**.

## 1. Core Principles
- **Clarity:** Plain English first. If a teacher, journalist, or parent wouldn't recognize a word, move it into *Settings → Advanced* or rewrite it.
- **Deference:** Content wins over chrome. On Desktop, users open straight into **their recordings and notes** — never into a wall of setup controls.
- **Depth:** Use subtle surface shifts (`#F5F5F7` sidebar vs `#FFFFFF` canvas), crisp `1px` dividers, and native sheets (`⌘,`) instead of nested bordered cards.
- **Progressive Disclosure:** Configure once in Settings (`⌘,`), inspect technical details only when explicitly expanded (*Connection details*).
- **Physical Honesty:** The **Glyph Matrix** (`13×13` = 137 LEDs on Phone (4a) Pro; `25×25` = 489 LEDs on Phone (3)) runs exclusively on physical Nothing rear-panel hardware via `glyph/` — never simulated as a noisy LED canvas on the phone screen or Desktop sidebar. Primary screens use calm typography and crisp semantic micro-dots (`--ok`, `--amber`, `--live`, `--ink-3`).

## 2. Color Tokens (Light Monochrome Baseline)
| Token | Hex | Purpose |
|---|---|---|
| `--canvas` | `#FFFFFF` | Primary reading & recording surface |
| `--sidebar` | `#F5F5F7` | Quiet navigation rail & subtle controls |
| `--hover` | `#ECECEF` | Subtle pointer hover state |
| `--line` | `#E5E5EA` | Crisp 1px hairlines & dividers |
| `--ink` | `#1D1D1F` | Primary text & solid primary action |
| `--ink-2` | `#5E5E63` | Secondary text, metadata (≥ 5.2:1 WCAG AA on white/sidebar/selected) |
| `--ink-3` | `#86868B` | Subtle placeholders & disabled labels |
| `--live` | `#C40014` | Active recording LED & blocking error ONLY (≥ 5.1:1 WCAG AA on all surfaces) |
| `--amber` | `#9A4500` | Waiting / paused / active transcription ONLY (≥ 5.3:1 WCAG AA on all surfaces) |
| `--ok` | `#1A6E30` | Ready / synced micro-dot ONLY (≥ 5.1:1 WCAG AA on all surfaces) |

## 3. Typography & Spacing
- **Sans-serif for all UI and prose.** System font stack (`-apple-system, BlinkMacSystemFont, "SF Pro Text", "Segoe UI", sans-serif`).
- **Reading measure:** Summary & transcript prose capped at `68ch`, `14px`, `line-height: 1.62`.
- **`tabular-nums` strictly for numeric timestamps, durations, byte sizes, and counters.**
- **Monospace strictly for cryptographic keys, URLs, and file paths** inside *Connection details* / *Settings*.
- **Spacing scale:** `4 · 8 · 12 · 16 · 20 · 24 · 32`.

## 4. Plain-English Copy Map
| Avoid (Engineer Jargon) | Use Instead |
|---|---|
| `Incoming / Processing / Archive` | **Inbox / Working / Notes** |
| `Process / Retry Process` | **Transcribe / Try Again** |
| `Extract .txt / Re-extract .txt` | **Summarize / Regenerate** |
| `OpenAI-Compatible /v1` | **AI Notes** (presets: oMLX (Apple Silicon), Ollama, LM Studio, Custom) |
| `Ingestion Token / Rotate` | **Pairing Key / Reset Key** *(Connection details)* |
| `cert_sha256` | **Security fingerprint** *(Connection details)* |
| `WF · MO · PO · ST · PR · MIC` | **Wi-Fi · Motion · Desk · Still · Private · Mic** |

## 5. Explicit Anti-Slop Checklist (Fail PR Review If Violated)
- [ ] No decorative dot-grid, gradient glow, or glassmorphism wallpaper.
- [ ] No stacked card-in-card dashboard grid on the primary workspace.
- [ ] No pill-badge soup (`999px` capsules only for true segmented controls or micro-status).
- [ ] No giant hero widget pushing user recordings/notes below the fold.
- [ ] No >300-line monolithic UI scripts (`main.js` stays thin orchestration).
- [ ] Every interactive element has a clear `:focus-visible` ring and accessible label.
- [ ] Motion respects `prefers-reduced-motion` / `ANIMATOR_DURATION_SCALE`.

## 6. Ease-of-Use, Live Feedback & Visual Craft QA
A calm monochrome UI is only high quality if a first-time user can **immediately tell what the app is doing** without reading logs or guessing:
- **Audio Playback State Visibility:** When audio is playing, the UI must unmistakably show *playing* vs. *paused* vs. *idle* (active play/pause state swap, moving playhead, tabular elapsed/total time, and screen-reader state announcement — never a static button or silently overwritten header).
- **Voice Waveform Scrubber:** Recordings playable in the app should render a calm monochrome voice waveform with a clear played/unplayed split and tactile/keyboard scrubbing so users can spot speech vs. silence at a glance (no fake random bars pretending to be real audio).
- **Long-Running Action Feedback:** Transcribing, summarizing, importing, checking updates, and syncing must disable duplicate clicks, show active verbs (`Transcribing…`, `Summarizing…`, `Checking…`), and surface actionable errors without losing context.
- **Phone-to-Desktop Connection Visuals:** Both apps must make phone-link state immediately glanceable (`Connected`, `Receiving audio…`, `Waiting for phone`, `Disconnected` / `Offline`, `Connection issue`, and `Local mode`) with distinct monochrome surface/border/dot weight, plain-English primary label, `tabular-nums` relative last-seen/last-upload subtext, and a gentle transfer pulse that pauses under `prefers-reduced-motion`. Never rely on a tiny isolated 7px dot alone or introduce noisy dashboard cards or simulated LEDs.
- **Zero Stale Selection:** Filtering or searching must never keep an unrelated hidden recording open in the reading pane as if it matched the query.
- **Glyph Brightness & Dynamic Animations (Nothing hardware only):** `Settings → Glyph brightness` scales rear LED intensity from `1%` to `100%` (default `15%`, capped externally by Nothing OS global brightness). While `RECORDING`, only the **12 consecutive outer-rim LEDs** light up (36-LED rim on Phone (4a) Pro `13×13`, 68-LED rim on Phone (3) `25×25`), advancing clockwise by 1 dot every `3.0 s` with a gamma-curved trail fade. Start/stop transitions play a brief **water-drop ripple** (`6 × 100 ms`, expanding on start, collapsing on stop) instead of persistent heavy stop/start icons. `IDLE` shows a single dim rim anchor dot (`0` in AOD), `SUSPENDED` shows two subtle opposing rim ticks, and `DISARMED` stays strictly `0` PWM.
- **Functional Condition Readiness Indicators (#112):** The Android Main Control Hub and Settings "Test Trigger & Sensors" dry-run dialog always show live per-condition readiness for **Wi-Fi · Motion · Desk · Still · Private · Mic** using semantic micro-dots + symbols/text + TalkBack labels (`--ok` green when satisfied, `--amber` while waiting/settling, `--live` red when blocking, neutral when disarmed/optional-off). Removing simulated on-screen Glyph LEDs must never remove this functional readiness checklist.
- **Transient Surface Parity (#113):** Every Android dialog, popup menu, Spinner dropdown, and floating surface renders on `#FFFFFF` (`lifelog_canvas`) with hairline outline and app radius — never stock Material 3 lavender (`#ECE6F0` / `#F3EDF7` / `#E7E0EC` / `#6750A4`).
- **Event Log Timeline Hierarchy (#133):** `EventLogActivity` groups raw store entries by local calendar day (newest first, refreshing day labels and live durations from `Clock` on every `refresh()`/`onResume()`), renders prominent Recording blocks (`●` live / `✓` finalized / `!` interrupted, using plain-English `part`/`parts`) separate from compact muted **Observed idle** spans (`—`), keeps raw events collapsed until tapped, uses the 4dp spacing scale (`4 · 8 · 12 · 16`), and exports the exact unaltered store snapshot.
- **Live QA Scorecard:** Track every check's honest status (`PASS`, `PARTIAL`, `MISSING`, or `NOT EXECUTED (OS/hardware gap)`) in [UI_QA_CHECKLIST.md](standards/UI_QA_CHECKLIST.md). Automated checks run in `test-gate.yml` via `desktop/tests/*.test.mjs`, `tests/unit/test_ui_qa_gate.py`, and Android `ui.*` / `glyph.*` / `haptics.*` tests.
- **Memory (Hindsight) Surface:** Configured under the dedicated **Memory** Settings tab (disabled by default for zero Inspector clutter). The API key field lives inside `Advanced (API key)` (collapsed when no key is saved; expanded when a key is saved so `Saved for this address` and `Clear Key` stay visible). When enabled or when a session has prior status, the Inspector shows a subtle status pill (`Indexed` / `Pending` / `Sync failed`), contextual action (`Save to Memory` / `Retry Sync` / `Re-index`), and `role="alert"` error recovery with secrets redacted. **Ask Memory** (4th sidebar view) stays in a calm setup state when disabled (`Configure Memory…` link, disabled inputs), and when enabled supports **Recall** (matching moments) and **Reflect** (synthesized answer with cited sources), collapsible filters (`Location / Wi-Fi`, `Tag`, `Search depth`), semantic integrity badges (`Verified audio` / `Unverified local audio` / `Audio checksum mismatch` / `Original audio missing`), `Open Notes` when audio is absent locally, `Audio not on this computer` when unmatched, and direct `Play at M:SS` / `Open Original Audio` jumps into the Inspector waveform player and matching audio part.
- **Local Tools & Updates Surface (#135):** Lives under the **Updates & Privacy** Settings tab in a calm monochrome `.settings-card`. Lists supported external local tools (`oMLX`, `Hindsight`, `Ollama`) with static official release links, zero background network calls, and an explicit **Check Tool Updates** button that queries GitHub Releases **only for configured tools**, skipping drafts/prereleases and rejecting non-GitHub `html_url` values. On the **AI Notes** tab, presets (`oMLX (Apple Silicon)`, `Ollama`, `LM Studio`, `Custom`) collapse `Advanced (Address & API key)` automatically when switching to a known preset, paired with a single-line pointer (`Configure Memory…`) that switches to the Memory tab and moves keyboard focus to the Memory tab button.
- **Local Transcription Model Catalog (Settings → Transcription):** Clearly separates the active faster-whisper profile selector (`tiny`, `base`, `small`, `medium` used by `backend/verify_audio.py`) from the offline GGML model catalog for the upcoming `transcribe-rs` engine. Cards use monochrome hairline tokens, `role="meter"` accuracy bars (LibriSpeech test-clean `100% − WER` with quantized caveats), non-color status badges, in-place `role="progressbar"` updates (preserving focus during downloads), retryable catalog error states, `Verify integrity` SHA-256 re-hashing, two-step Delete with `aria-live="polite"` announcement (disabled while transcribing), and fail-closed unverified Parakeet cards.
- **Day-Grouped Expandable Session List & `On phone` State (#131):** The recordings list groups entries into ordered collapsible day buckets (`Today`, `Yesterday`, formatted date, and `Earlier` for undated items) with `tabular-nums` item counts and accessible `aria-expanded` toggle buttons. The most recent day expands by default while older days stay collapsed; searching auto-expands matching days without overwriting manual toggle state once search clears. Metadata-only recordings discovered via the phone manifest show an `↗ On phone` badge (icon + text, never color alone), time taken, duration/size, and a disabled playback notice in the Inspector until imported.
- **Phone Sync Queue, Progress Banner & Cancel Policy (#132):** The desktop exposes a persistent monochrome progress banner (`sync_banner.js`) on the 4px spacing grid (`>= 12px` type) with split live regions (`role="status"` on copy, `aria-live="off"` on `role="progressbar"`). Desktop buttons honestly read `Queue Phone Sync (N)` / `Waiting…` because Android `SyncCoordinator` remains the single push upload owner until periodic `/api/v1/phone/sync-command` polling is wired in a follow-up. **Cancel policy:** *finish in-flight, reject cancelled queued items* — queued items are marked `Cancelled` and rejected with `409 Conflict` under the `sync_queue` lock before writing to `Incoming/`; cancel-while-waiting returns to `Idle` with a dismissible `"Sync cancelled."` confirmation toast. Byte accounting tracks audio-only bytes against the manifest's `size_bytes`, failing on mismatch rather than silently inflating expected size. Duplicate/retried uploads for completed sessions are serialized per session and rejected with `409 Conflict` to protect existing imports.
