# Decision note — ticket 06: long-call vs permanent-loss policy (Critique 05 C3)

A documented source conflict; left for a human. All sources are quoted verbatim; the resolution
below is not a silent reconciliation.

**Source A — ticket 06 (`issues/06-call-interruption.md`):**

> - [ ] A short call resumes the same session; a call longer than the debounce window finalizes it once.

**Source B — v0.0.3 spec, Implementation Decision 2 (`BuildPlan/Build_v0.0.3`):**

> - If debounce expires during the call: finalizes session cleanly.

**Source C — Critique 05 C3 (`reviews/05-critique.md`):**

> Recommendation: Keep the placeholder, but make the assumption explicit in the machine's Javadoc and carry it into the 06 brief as the one behavioural open question. Add a comment on the `LOSS` case noting that a call-specific finalizer (ticket 06) may need to branch on call duration before relying on this path. Do not invent a permanent-LOSS policy now: the ticket and spec are silent.

**Source D — build summary 05, assumption 2 (`build-summaries/05.md`):**

> Neither the ticket nor the spec states what a permanent `LOSS` does. This build treats it like transient loss (same PAUSE path; a later GAIN may resume within the window), because the ticket asks all three inputs to use the existing pause/resume/finalize logic. Flagged, not silently decided as a platform policy.

**What this build did:** call start maps to the existing transient-loss input; the one shared
debounce timer decides whether the end is a resume (Source A, first half) or a finalization
(Source A second half and Source B). No call-specific finalizer and no new permanent-loss policy
were invented, following C3's "do not invent" instruction. Whether a permanent focus `LOSS` should
one day differ remains the unchanged Source D assumption.

**Human decision still open:** C3's suggested "call-specific finalizer" branch is deliberately not
implemented; if a future product rule says a long call must finalize immediately at call start
rather than at window expiry, that is a new behaviour requiring a ticket.
