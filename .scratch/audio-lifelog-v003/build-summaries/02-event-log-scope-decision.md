# Decision note — event log scope (ticket 02)

Status: **human action still open.** Both sources are quoted verbatim. The ticket's
value was implemented; the documents were not silently reconciled.

## Conflict 1 — viewer/export and export-format tests

Source A, task brief for ticket 02 (authoritative for this build):

> "Do NOT build the viewer/export (ticket 03) or make later tickets' behaviours (chunking, focus, calls, restore) emit events — provide the seam they will use."

Also from the ticket itself (`issues/02-event-store.md`, acceptance criterion 1):

> "- [ ] Every event carries a real timestamp, an event type, the from/to state where relevant, a reason where relevant, battery percentage where available, and optional detail text."

Source B, `Build_v0.0.3` spec, Testing Decision 2:

> "2. **Diagnostic Event Log Tests (`TriggerEventLoggerTest`)**:
>    - Assert throttling of repeated identical guard rejections, bounded retention, battery % capture, and export output format."

Source B, `Build_v0.0.3` spec, Solution item 2:

> "   - Provides an in-app **Event Log** viewer with an **Export Log** action for post-day debugging."

What is in code today: the store persists structured JSONL entries and exposes a read-only
`entries()` seam. There is no viewer, no Export Log action and no export-format assertion.
Ticket 03 owns those. The conflict is left for a human to rule on; nothing was reconciled in prose.

## Conflict 2 — injection into the live domain/service

Source A, task brief for ticket 02:

> "Entries are appended through one small owner that later tickets call"
> "Do NOT build the viewer/export (ticket 03) or make later tickets' behaviours (chunking, focus, calls, restore) emit events — provide the seam they will use."

Source B, `Build_v0.0.3` spec, Testing Seam 2:

> "   - **Seam Definition**: `TriggerEventLogger` appends immutable structured events (`EventType`, timestamp, reason, batteryPct) to a bounded ring/file store injected into `DebounceStateMachine` and `LifelogForegroundService`."

What is in code today: `com.audio.lifelog.events.TriggerEventStore` is the single owner, with a
production `forApp(Context)` factory rooted in app-private `filesDir` and all `record*` append
methods in `app/src/main`. It is **not** injected into `DebounceStateMachine`,
`LifelogForegroundService` or `LifelogRuntime`, and the domain is unchanged. That keeps this
ticket to a seam; injecting it and making guards/transitions emit entries is a human/next-ticket
decision. The class name also differs from the spec's `TriggerEventLogger` because it owns both
the append policy and the bounded file; no second logger class was introduced.

## Human action requested

Rule on whether ticket 02 was meant to include export-format tests and live domain injection,
or confirm that the ticket brief's seam-only scope is authoritative. The current code is unchanged
until that ruling arrives; adding export is ticket 03's work, and wiring producers touches later
tickets.
