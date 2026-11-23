# Decision note — Wi-Fi user-story numbering (ticket 04)

Status: **human action still open.** Both sources are quoted verbatim. The Builder followed the
ticket file, as required by the project's conflict rule, and made no silent substitution.

## Source A — Head Engineer's build brief for this ticket

> "Spec: /home/ubuntu/Personal Projects/Audio-Lifelog_ProjectFolder/Audio-Lifelog/BuildPlan/Build_v0.0.2 (Implementation Decision 2, User Stories 18–21, Further Notes on location permission)"

## Source B — `BuildPlan/Build_v0.0.2`, actual story numbering

Lines 56–59 are the Wi-Fi stories:

> "7. As a student or corporate employee, I want an optional Wi-Fi Whitelist filter that I can enable in settings, so that the app only records when I am connected to my trusted campus or office networks."
> "8. As a user configuring the Wi-Fi filter, I want a one-tap button to add my currently connected Wi-Fi network to the whitelist, so that I do not have to type complex SSID names manually."
> "9. As a user with the Wi-Fi filter enabled, I want desk detection to immediately disarm when I disconnect from a whitelisted network, so that I never record conversations outside designated locations."
> "10. As a user who frequently travels, I want to easily disable the Wi-Fi filter with a single master toggle, so that desk recording immediately works in hotel meeting rooms without altering my saved whitelist."

Stories numbered 18–21 (spec lines 73–76), named in the brief, are nightly-offload stories instead:

> "18. As a user returning home, I want my recorded sessions to automatically upload to my home workstation overnight when my phone is plugged in and connected to home Wi-Fi, so that offloading requires zero daily effort."
> "19. As a user, I want background sync to execute strictly under `Charging` and `Unmetered Network` OS constraints, so that mobile data and battery life are never consumed."
> "20. As a user running a local workstation receiver, I want the phone app to automatically discover the ingestion server via local network mDNS (`_lifelog._tcp.local`), so that I do not need to reconfigure static IP addresses if my router reassigns them."
> "21. As an advanced user with a custom homelab setup, I want the ability to manually override the server host IP and port in the app settings, so that I can connect across specific subnets or VPNs."

## What is in code today

Implementation Decision 2's `Network Filter Guard`, lines 56–59 of the spec and all six checkboxes
of ticket 04 are implemented. No nightly-offload/sync story (18–21) was touched; those belong to a
later ticket. The brief's "18–21" pointer was not silently reinterpreted as 7–10.

## Human action requested

Confirm whether the brief intended the spec's Wi-Fi stories 7–10 or a separately numbered task
list, and update the brief or the spec accordingly. No code change is implied by the numbering alone.
