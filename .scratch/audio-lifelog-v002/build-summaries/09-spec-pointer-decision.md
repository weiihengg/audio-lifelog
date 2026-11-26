# Decision note — spec pointers in the ticket brief (09)

Status: **document conflict recorded; no code change implied.** Both sources are quoted verbatim;
the brief's pointers are not silently reinterpreted.

## Source A — Head Engineer's brief for ticket 09

> "Spec: /home/ubuntu/Personal Projects/Audio-Lifelog_ProjectFolder/Audio-Lifelog/BuildPlan/Build_v0.0.2 (retention section, Implementation Decision 5, User Stories 33–35)"

## Source B — BuildPlan/Build_v0.0.2, Implementation Decision 4 (line 160-162)

> "**Pruning Policy**:
>   - Files marked `SYNCED` have their local timestamp recorded.
>   - A maintenance routine prunes audio files older than the user-configured retention threshold (default 48 hours). Companion JSON metadata files remain locally as historical audit records with an updated flag `audio_pruned: true`."

## Source C — BuildPlan/Build_v0.0.2, User Story 24 (line 79)

> "24. As a user with limited phone storage, I want files marked as successfully synced to be automatically pruned from my phone after a configurable retention period (e.g. 24 hours, 48 hours, or manual only), so that local storage never fills up."

## Source D — BuildPlan/Build_v0.0.2, Implementation Decision 5 (line 164)

> "### 5. Workstation Ingestion Receiver"

The spec has five implementation decisions (retention is Decision 4, not 5) and 29 user stories
(no 33–35). Decision 5 and stories 30–35 concern different subjects or do not exist.

## What is in code

Ticket 09 implements the ticket checklist and Sources B–C: 24 h / 48 h default / manual-only,
pruning of `SYNCED` audio only, a retained companion JSON with `audio_pruned: true`, and an honest
dashboard state. The brief's "Decision 5 / stories 33–35" pointer was not silently reconciled.

## Human action requested

Correct the brief's pointer to Implementation Decision 4 and User Story 24, or add the intended
decision/stories to the spec. This mirrors the earlier ticket-08 story-numbering note
(`08-user-story-numbering-decision.md`).
