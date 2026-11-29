# Ticket 11 — Builder self-check `/code-review`

Fixed point `8848d79`; reviewed commit `7e13d89` with `git diff 8848d79...HEAD` (26 files,
1729 insertions, 20 deletions). Two fresh subagents ran in parallel, one per axis. Neither changed
any file.

## Standards

No HARD violation of a documented standard. Verified by the reviewer: `LifelogRuntime.applyWifiFilter`
remains `synchronized` and no new public runtime entry point or read accessor was added; the new
3-value `Outcome` enum has production/test callers for every constant; all suites use public seams
(no private method/field, no mocked store) and the new Robolectric suite carries
`@ConscryptMode(OFF)`; the README shim inventory lists 22 classes and the count matches exactly
22 `@ConscryptMode` annotations; all three mandated artifacts exist, quote sources A–G verbatim,
and leave the conflict to a human. The build summary's "Pending" review line was acceptable at
review time because the summary precedes the review.

One JUDGEMENT finding (Fowler Duplicated Code):

> `WifiRejoinAutoArmer.onNetworkEvent` (L56–74) repeats `ArmedStateRestorer.restore` (L79–92):
> the three-way `RearmResult` → (row, outcome) map, the `Rearm` + `TriggerEventStore` fields,
> an `EVENT_MARKER`, the `STAYED_DISARMED`-style outcome and the "already armed invents no row"
> branch. Recommendation: extract a shared mapping helper.

Disposition: **not fixed, deliberate judgement call.** `ArmedStateRestorer` appends ONE outcome row
with restart-specific reasons; `WifiRejoinAutoArmer` appends an attempt and an outcome carrying the
SSID, and its gate and marker are rejoin-specific. A shared mapper would add a third enum tying two
independent decisions together for ~10 lines of similar shape. This matches the project precedent
of leaving small cross-adapter duplications as judgement calls (v0.0.2 ticket 04 summary). No
documented standard is breached.

## Spec

No findings. The reviewer verified all six ticket criteria in `app/src/main`, not only in tests:
the gates (`wifiAutoArmEffective()`, connected SSID, whitelist membership, `DISARMED`) cover
default-off, whitelisted-once, filter-off and non-whitelisted cases; rejoin calls the same
`armIfNeeded()` path; one `WifiNetworkObserver` is used through `dispatch`; attempt and outcome
rows reach the one `TriggerEventStore`; no new permission or `NetworkCallback` appears. The
architectural pitfall was explicitly checked and passed: on disarm the service stays alive,
`syncWifiObserver` keeps the one observer active while `DISARMED` only for an effective opt-in,
and `unregisterObservers()` leaves the Wi-Fi observer untouched, so a disarmed rejoin really is
delivered through `dispatch()`. The conflict note quotes every source verbatim and preserves the
human ruling; evidence is labelled JVM/Robolectric only. The README inventory correction is a
documentation fix, not a behaviour change. QA/Critique scoring is out of scope for this role.

## One-line summary

Standards: 1 finding (non-blocking judgement, not fixed with rationale); worst issue = the
`RearmResult` mapping duplication. Spec: 0 findings. Final gate after review was re-run and green.
