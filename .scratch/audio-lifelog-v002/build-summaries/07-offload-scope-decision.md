# Decision note — nightly worker scope: pruning and Sync Now (ticket 07)

Status: **scope boundary recorded for the human; no code change implied.** Each source is quoted
verbatim; the conflict is not silently reconciled.

## Source A — ticket 07

> "- [ ] A periodic task runs on a 24 h cycle with charging and unmetered-network constraints; it cannot run on battery or mobile data."

The ticket's six criteria contain no pruning or manual-sync requirement.

## Source B — v0.0.2 Solution

> "- **Automated WorkManager Nightly Offload**: A scheduled background worker that automatically offloads captured audio and metadata to a local workstation when the phone is charging and connected to unmetered Wi-Fi, paired with an automated 48-hour local storage retention and pruning policy."

## Source C — User Story 26

> "26. As a user who just finished an important meeting, I want a \"Sync Now\" button in the dashboard, so that I can immediately offload the session without waiting for the overnight charging window."

## Source D — Implementation Decision 4

> "- Manual sync invocations run as immediate one-time work requests with relaxed network constraints (`NetworkType.CONNECTED`)."

## Source E — task 06 build summary (Known limitations)

> "- Ticket 07 still has to wire the worker, discover `_lifelog._tcp.local.`, and choose how the badge/pruning tickets read the state store; ticket 09 still has to implement pruning itself."

## What is in code

Ticket 07 builds the periodic worker, discovery and the state-store enumeration used to skip
synced parts. It does **not** prune audio and does **not** add the one-time `CONNECTED` work
request. Retention remains a field of the single `Settings` record, read but not acted on here.

## Human action requested

Confirm that pruning and Sync Now stay in their later tickets as Source E states. If QA scores
ticket 07 against Sources B–D instead, the scope must be re-cut by the Head Engineer, not by this
builder.
