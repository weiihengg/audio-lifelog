<!--
PR title format: <type>(<scope>): <concise imperative summary>
Base branch: default `beta` for all feature/fix/ticket PRs. `main` accepts promotions ONLY from `beta` (ADR 0012).
See .agents/rules/AGENTS.md and .docs/standards/CODE_STANDARDS.md.
-->

### What changed
- 

### Docs & QA sync (mandatory on every build/change)
- [ ] `.docs/build-plan/` updated (status, verification outputs, follow-ups)
- [ ] `.docs/DESIGN.md`, `.docs/build-plan/intents/INTENT_*.md`, and `.docs/standards/UI_QA_CHECKLIST.md` updated for any user-facing/UI change (or `N/A — no UI/behavior change`)
- [ ] `.agents/qa_logs/<build_or_ticket>_qa_YYYYMMDD.md` updated with exact commands and observed outputs

### Tests that prove it works — and why they prove success
- Exact commands and results (mark hardware/OS gaps as `NOT EXECUTED (OS/hardware gap)`):
  - Android (`lintDebug`, `testDebugUnitTest`, `assembleDebug`, `assembleRelease`): 
  - Python (`ruff check backend release tests`, `python3 -m unittest discover -s tests -v`): 
  - Desktop/Rust (`cargo test`, `cargo clippy`, `npm run build`, `node --test`): 
  - Coverage (`>= 80%` line coverage for core suites): 

### UI/UX & Click-through simulation
- Walkthrough verifying `.docs/build-plan/intents/INTENT_UI_UX.md` ("Quiet Instrument", trust badge, minimal onboarding, zero clutter), or `NOT EXECUTED (OS/hardware gap)` / `N/A — no UI change`.

### Personas and situations tested — and why this proves it works
| Persona / Situation | Exercised | Observed Result | Why it gives confidence |
|---|---|---|---|
| | | | |

*(QA log committed at `.agents/qa_logs/<build_or_ticket>_qa_YYYYMMDD.md`)*

### Future breaking points, build robustness verdict, and risks
1. **Build robustness verdict:** Yes / No — why?
2. **Future breaking points:** 
3. **Known gaps & follow-up:** 
