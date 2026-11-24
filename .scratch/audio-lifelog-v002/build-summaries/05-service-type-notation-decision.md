# Decision note — mDNS service-type notation (ticket 05)

Status: **recorded for the human; no code change implied.** Both sources are
quoted verbatim because the two strings differ by a trailing dot.

## Source A — Implementation Decision 5

> "- Advertises service via Zeroconf/mDNS under service type `_lifelog._tcp.local.`."

## Source B — User Story 20

> "20. As a user running a local workstation receiver, I want the phone app to automatically discover the ingestion server via local network mDNS (`_lifelog._tcp.local`), so that I do not need to reconfigure static IP addresses if my router reassigns them."

## What is in code today

`SERVICE_TYPE = "_lifelog._tcp.local."` — the fully qualified DNS form from
Decision 5, with the trailing dot. Python-zeroconf expects the trailing dot on
`type_`, and a fully qualified instance name is built as
`lifelog-ingestion._lifelog._tcp.local.`.

## Human action requested

Confirm that the phone-side mDNS browser treats the trailing-dot form as
canonical (DNS does: the two names are equivalent). No behaviour changes either
way; this note only prevents a future reader from "fixing" one spelling.
