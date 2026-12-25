# Audio-Lifelog Design System

A single-page contract for humans and AI agents. Our standard is **Apple Human Interface Guidelines × Braun physical restraint × Nothing monochrome hardware honesty**.

## 1. Core Principles
- **Clarity:** Plain English first. If a teacher, journalist, or parent wouldn't recognize a word, move it into *Settings → Advanced* or rewrite it.
- **Deference:** Content wins over chrome. On Desktop, users open straight into **their recordings and notes** — never into a wall of setup controls.
- **Depth:** Use subtle surface shifts (`#F5F5F7` sidebar vs `#FFFFFF` canvas), crisp `1px` dividers, and native sheets (`⌘,`) instead of nested bordered cards.
- **Progressive Disclosure:** Configure once in Settings (`⌘,`), inspect technical details only when explicitly expanded (*Connection details*).
- **Physical Honesty:** The **Glyph Matrix** (`13×13` = 137 LEDs on Phone (4a) Pro; `25×25` = 489 LEDs on Phone (3)) belongs where hardware calm matters: full faceplate on the phone, refined **32px** live status mark in the Desktop sidebar.

## 2. Color Tokens (Light Monochrome Baseline)
| Token | Hex | Purpose |
|---|---|---|
| `--canvas` | `#FFFFFF` | Primary reading & recording surface |
| `--sidebar` | `#F5F5F7` | Quiet navigation rail & subtle controls |
| `--hover` | `#ECECEF` | Subtle pointer hover state |
| `--line` | `#E5E5EA` | Crisp 1px hairlines & dividers |
| `--ink` | `#1D1D1F` | Primary text & solid primary action |
| `--ink-2` | `#6E6E73` | Secondary text, metadata (WCAG AA on white/sidebar) |
| `--ink-3` | `#8E8E93` | Subtle placeholders & disabled labels |
| `--live` | `#D70015` | Active recording LED & blocking error ONLY |
| `--amber` | `#B25000` | Waiting / paused / active transcription ONLY |
| `--ok` | `#248A3D` | Ready / synced micro-dot ONLY |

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
| `OpenAI-Compatible /v1` | **AI Notes** (presets: Ollama, LM Studio, Custom) |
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
