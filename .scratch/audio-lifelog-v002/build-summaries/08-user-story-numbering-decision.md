# Decision note — user-story numbers in the ticket brief (08)

Status: **document conflict recorded; no code change implied.**

## Source A — Head Engineer's brief for ticket 08

> "Spec: BuildPlan/Build_v0.0.2 (User Stories 29–32, dashboard and status section)"

## Source B — BuildPlan/Build_v0.0.2

The dashboard section is "Dashboard Observability & Manual Control", lines 81–84:

> "25. ... clear sync badge (Pending, Synced, or Failed) next to each session part"
> "26. ... a 'Sync Now' button in the dashboard, so that I can immediately offload the session"
> "27. ... session details to display enriched context tags ..."

Story 28 is the workstation ingestion daemon; 29 is transcription dispatch, not a dashboard story.
There is no story 30–32 anywhere in the spec.

## What is in code

Ticket 08's five checkboxes, stories 25–27 and Implementation Decision 4 (line 154: "Manual sync
invocations run as immediate one-time work requests with relaxed network constraints
(`NetworkType.CONNECTED`)") are implemented. The brief's "29–32" was not silently reinterpreted.

## Human action requested

Correct the brief's pointer to stories 25–27 and Decision 4, or add the intended stories to the
spec. This mirrors the earlier ticket-04 numbering note and needs a human ruling only.
