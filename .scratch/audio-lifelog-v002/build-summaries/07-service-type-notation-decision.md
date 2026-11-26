# Decision note — mDNS service-type notation (ticket 07)

Status: **recorded for the human; code uses the NsdManager form of the agreed type.**

## Source A — Implementation Decision 5

> "- Advertises service via Zeroconf/mDNS under service type `_lifelog._tcp.local.`."

## Source B — User Story 20

> "20. As a user running a local workstation receiver, I want the phone app to automatically discover the ingestion server via local network mDNS (`_lifelog._tcp.local`), so that I do not need to reconfigure static IP addresses if my router reassigns them."

## What is in code

`NsdServiceResolver.SERVICE_TYPE = "_lifelog._tcp"`. Android's `NsdManager.discoverServices`
expects the type without the `.local` suffix and appends it during DNS-SD; the trailing-dot form
in Decision 5 is the fully qualified DNS spelling. Ticket 05 already recorded the equivalent
notation difference in `05-service-type-notation-decision.md`.

## Human action requested

Confirm that `_lifelog._tcp` is the correct phone-side argument for the agreed service. No
behaviour differs between the two spellings at the DNS level; this note prevents a future
reader from silently "correcting" the constant to a form NsdManager rejects.
