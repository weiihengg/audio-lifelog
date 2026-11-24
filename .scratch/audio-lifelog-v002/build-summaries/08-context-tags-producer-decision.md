# Decision note — context tag producer is not in this display ticket (08)

Status: **gap routed to the Head Engineer; no silent reconciliation.** Sources quoted verbatim.

## Source A — ticket 08

> "- [ ] Session details show the captured context tags — network name, orientation mode and battery impact — and represent missing values honestly instead of inventing them."

## Source B — v0.0.2 User Story 27

> "27. As a user reviewing metadata, I want session details to display enriched context tags (connected Wi-Fi SSID, orientation mode used, and battery impact), so that I understand the environment in which the recording took place."

## What is in code

`SessionContext` defines the three optional fields; `PartMetadata`/`MetadataJson` can persist them
and `FinalizedSessionScanner` reads them from a real companion JSON. Absent values render as
"Not captured". No production call site computes a real SSID, orientation mode or battery figure:
`AudioCaptureCoordinator` still writes the task-5 constructor, which defaults to
`SessionContext.missing()`.

## Why the producer was not implemented here

The Senior Designer profile forbids building backend logic and inventing a second transport.
Capturing an SSID touches the optional Wi-Fi/location permission path; capturing battery impact
needs a new measurement policy that neither the spec nor an ADR defines. Both are backend/Head
Engineer decisions, not display decisions.

## Human action requested

Decide where the record-time producer lives (recorder service, settings snapshot or a new sensor
adapter), which permission justification covers the SSID, and what unit the battery-impact tag
uses. Until then the UI honestly says "Not captured" for every real session; the display path is
verified with files that carry genuine tag values.
