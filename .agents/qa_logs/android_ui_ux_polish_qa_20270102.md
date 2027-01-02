# Swarm QA Log — Apple HIG × Braun 100× Polish (`feat/ui-ux-android-polish`)

**Date:** 2027-01-02
**Base branch:** `origin/beta` (`782b7de`)
**Swarm:** 3 independent review subagents invoked in parallel + Builder fix pass.

## Swarm Review Matrix

| Agent Role | Key Findings Returned | Status After Builder Pass |
|---|---|---|
| **Senior Apple HIG Engineer** | 19 findings: align `colors.xml` to `DESIGN.md` (`#F5F5F7`/`#E5E5EA`/`#1D1D1F`/`#5E5E63`/`#86868B`), fix `row_detail` contrast, unify card radii (`12dp` cards, `10dp` inputs), `bg_input_surface` in `dialog_pairing_paste.xml`, full-height `recording_rail`, remove `maxLines="1"` truncation on `recording_summary`, `1dp` `timeline_line`, add `GLYPH MATRIX` header on Card 5, unify `paddingTop="16dp"` & `back_button` tint. | **FIXED** |
| **Adversarial QA Engineer** | Verified Event Log immutability (**PASS**), Arm/Disarm toggle (**PASS**), `UX-FLO-08` (**PASS**). Caught: Debounce `minAllowed=1L` mismatch in `customTimingWatcher`, IME show/hide & `clearFocus` on `Custom`, missing `contentDescription` on custom inputs, Quiet Schedule strict `HH:mm` + `>= 1` day + delete confirmation + UUID IDs, `MainActivity.onResume` wiping permission messages, `permissionRequestInFlight` & `expandedBlockIds` `onSaveInstanceState`, `alpha=0.72f` WCAG drop, double TalkBack announcements (`noHideDescendants`), `deskMode`/`retention` initial bind save guard, `AuditDashboardActivity` null guard. | **FIXED** |
| **Copy, Privacy & Design-System Reviewer** | Verified `UX-FLO-09` transient surface parity (**PASS** — 0 lavender leaks across 11 dialogs & 3 spinners) and monospace usage (**PASS** — 3 justified fields only). Caught: `RECORD_AUDIO` raw constant in strings, `mDNS`/`SSID`/`metadata JSON`/`pre-shared token` jargon, `"Invalid TLS/connection config"` leak in `MainActivity`, raw `invalid.getMessage()` in invalid-QR dialog, `"  •  "` → `" · "` in `AuditDashboardActivity`, `"..."` → `"…"` in `ConditionReadinessModel`, Sentence case consistency, `"replace the phone"` wording, stale `Incoming/Processing/Archive` in `INTENT_UI_UX.md`. | **FIXED** |

## Deferred Low-Risk Follow-ups
- Wrapping `activity_main.xml` centerpiece in `ScrollView` + replacing `dialog_quiet_schedule.xml` day checkboxes with a 7-day chip strip (verify carefully against Robolectric layout tests in a follow-up ticket).
- Physical device screenshot verification (`UX-HW-03`): `NOT EXECUTED (OS/hardware gap)`.
