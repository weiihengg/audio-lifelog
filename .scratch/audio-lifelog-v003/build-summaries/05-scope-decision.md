# Ticket 05 / spec scope conflict — verbatim sources (human decision)

This build keeps the TICKET's scope. Both sources are quoted verbatim; the disagreement is left
explicit rather than silently reconciled.

## Source A — ticket assignment (authoritative for this build)

From `.scratch/audio-lifelog-v003/issues/05-audio-focus.md`:

> **What to build:** When another app briefly claims the microphone, the recording pauses instead of failing, and resumes automatically when focus returns inside the debounce window. If focus does not return in time, the session finishes cleanly rather than hanging.

From the task 05 builder brief:

> Do NOT implement telephony/call handling (ticket 06), service reboot (07/08), or viewer changes (03).

## Source B — `BuildPlan/Build_v0.0.3`, Implementation Decision 2

> - **Audio Focus & Call Interruption Handling**: Listens for `AudioManager` focus loss / telephony call state, pausing capture cleanly during phone calls and resuming when focus returns (or finalizing cleanly if the interruption outlasts the debounce window).

> - `AudioFocusManager` requests `AUDIOFOCUS_GAIN` / listens for focus loss and `TelephonyCallback` / `PhoneStateListener`:

## Source C — `BuildPlan/Build_v0.0.3`, Testing Decision 1

> 1. **Chunking & Call Focus Tests (`ChunkedSessionTest`, `AudioFocusLifecycleTest`)**:
>    - Assert part rotation at 30/60 min without losing `session_id`, pause on transient focus loss, resume on focus gain, finalize on debounce expiry, and armed-state restoration across service restart.

The ticket's checklist contains no telephony or restart-restoration item; the brief explicitly
assigns those to tickets 06/07/08. This build therefore implements only the focus path and does
not claim call-state or boot/service-restart evidence. Whether the spec paragraphs above should be
moved into those tickets, or treated as a v0.0.3 umbrella requirement, is a human decision.
