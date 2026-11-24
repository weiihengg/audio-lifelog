# Decision note — reconnect arming after a Wi-Fi disarm (ticket 04)

Status: **human action still open.** Both sources are quoted verbatim. No reconciliation was made
in code or in prose.

## Source A — spec (`BuildPlan/Build_v0.0.2`, Implementation Decision 2 state diagram, line 113)

> "│ (User Arms OR Whitelisted Wi-Fi Connected)"

The same source's guard rule on line 139 adds:

> "`Network Filter Guard`: If the Wi-Fi filter is enabled, `NetworkFilterEvent(isAllowed=false)` inhibits transition to `RECORDING` and forces active sessions to pause/finalize. If disabled, network state is ignored."

## Source B — ticket (`.scratch/audio-lifelog-v002/issues/04-optional-wifi-whitelist.md`, line 11)

> "- [ ] While enabled, recording is allowed only on a whitelisted network; disconnecting or joining a non-whitelisted network disarms idle recording and pauses or finalizes an active session."

## What is in code today

- Loss of an allowed network disarms an IDLE app (returning it to `State.DISARMED`) and suspends an
  active session through the existing PAUSE → debounce → STOP/metadata path.
- A later whitelisted `NetworkFilterEvent` satisfies the guard but does **not** by itself move
  `DISARMED` → `IDLE`. The user must arm explicitly (tile/intent). This keeps an explicit user
  disarm authoritative and avoids a phone silently re-arming when it joins a familiar network.
- `WifiWhitelistGuardTest` asserts both the immediate disarm and that a whitelisted event cannot
  arm a disarmed app; no test was weakened to hide the spec's alternative transition.

## Human action requested

A product/spec owner must rule whether joining a whitelisted network should auto-arm a previously
disarmed app (spec diagram) or whether an explicit arm action remains mandatory (ticket wording and
the existing arm/disarm contract). Until then neither source is silently preferred.
