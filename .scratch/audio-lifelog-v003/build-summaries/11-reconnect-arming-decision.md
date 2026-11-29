# Decision note — Wi-Fi reconnect arming: historical conflict and its opt-in form (ticket 11)

Status: **human ruling still requested.** Every source below is quoted verbatim; the conflict is
not silently reconciled in code or prose. This ticket keeps the TICKET's value (an opt-in toggle,
off by default) and records the older disagreement for a human to close formally.

## Source A — v0.0.2 spec (`BuildPlan/Build_v0.0.2`, Implementation Decision 2 state diagram, line 113)

> "│ (User Arms OR Whitelisted Wi-Fi Connected)"

The same source's guard rule (line 139):

> "`Network Filter Guard`: If the Wi-Fi filter is enabled, `NetworkFilterEvent(isAllowed=false)` inhibits transition to `RECORDING` and forces active sessions to pause/finalize. If disabled, network state is ignored."

## Source B — v0.0.2 ticket (`.scratch/audio-lifelog/issues/04-optional-wifi-whitelist.md`, line 11)

> "- [ ] While enabled, recording is allowed only on a whitelisted network; disconnecting or joining a non-whitelisted network disarms idle recording and pauses or finalizes an active session."

## Source C — v0.0.2 README (`Optional Wi-Fi whitelist (AUD-002-04)`, line 644)

> "Arming after such a disarm is explicit; connecting to a whitelisted network alone does not re-arm the app."

## Source D — v0.0.2 decision note (`build-summaries/04-reconnect-arming-decision.md`, lines 30–32)

> "A product/spec owner must rule whether joining a whitelisted network should auto-arm a previously
> disarmed app (spec diagram) or whether an explicit arm action remains mandatory (ticket wording and
> the existing arm/disarm contract). Until then neither source is silently preferred."

## Source E — v0.0.3 spec (`BuildPlan/Build_v0.0.3`, Implementation Decision 1, line 80)

> "- `wifiAutoArmOnRejoin`: `false` (OFF by default; active only when `wifiFilterEnabled` is `true`)."

## Source F — v0.0.3 spec (User Story 9, line 70)

> "9. As a user with the Wi-Fi Whitelist enabled, I want an optional toggle (OFF by default) to auto-arm the app when I rejoin a whitelisted Wi-Fi network (e.g., coffee shop or office), so I can choose between hands-free auto-arming and manual arming."

## Source G — v0.0.3 ticket (`issues/11-wifi-rejoin-auto-arm.md`, lines 3, 9–11)

> "**What to build:** With the network whitelist enabled and this new toggle on, reconnecting to an allowed network arms the app automatically. With the toggle off (the default), reconnecting changes nothing and the user still arms manually."

> "- [ ] Default off; no auto-arm occurs when the toggle is off even if the network is allowed."

> "- [ ] With the toggle on, rejoining a whitelisted network moves the app from disarmed to idle once."

> "- [ ] Rejoining a non-whitelisted network, or a network while the whitelist is off, never auto-arms."

## What this ticket does

- Implements Source E/F/G: `wifiAutoArmOnRejoin` stays off on a fresh install, is inert unless the
  filter is on, and only then permits one `DISARMED -> IDLE` transition on a whitelisted rejoin.
- Leaves Source C true for the default: with the toggle off, connecting to a whitelisted network
  still does not re-arm the app. Source B's safety rule is unchanged.
- Reuses the one observer, the one arm path and the one event store; no new permission is requested.
- Does NOT claim that Source A's unconditional `DISARMED -> IDLE` is now generally true. It is true
  only behind the opt-in of Sources E–G.

## Human action requested

Confirm that the v0.0.3 opt-in closes the earlier open ruling (Source D). If a product owner wants
the unconditional spec diagram instead, that is a behaviour change to this ticket and must be
issued as a new decision — it is not inferred here.
