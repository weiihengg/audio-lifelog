# Decision note — ticket 07: task-6 call-state carry-over (restore-call vs inert-on-reboot)

This is a HUMAN DECISION, deliberately left open. The two options are quoted verbatim; this ticket
does not silently reconcile or silently pick either behaviour.

**Source A — Critique 06, concern 2 (`reviews/06-critique.md`):**

> **Location:** `call/CallStateManager.handle` → `LifelogRuntime.dispatchFocus` (shared decision path) + `reset()` on detach.
>
> **Issue:** The call manager reuses the one focus decision path and the shared pre-event debounce tick — this is the ticket's core value and is delivered correctly. The residual cost is the reset-on-detach behaviour: `AndroidCallStateListener.unregister` calls `manager.reset()`, which forgets an in-flight call so a re-arm during the same call can observe its next state change afresh.
>
> **Risk:** A real reboot/restore ticket (07/08) must decide whether to restore an in-flight call or treat it as inert; the call is not persisted anywhere, so there is no state to restore.
>
> **Recommendation:** Leave the reset as the smallest-seam behaviour, but record the reboot ticket's decision point explicitly: restore-call vs. inert-on-reboot, and whether a granted `READ_PHONE_STATE` flow is required for real-device delivery.

**Source B — build summary 06, assumption 4 (`build-summaries/06.md`):**

> The observer is registered on every arm and detached on every disarm/teardown; an in-flight call is forgotten on detach so a re-arm during the same call can observe its next change.

**Source C — Critique 06, concern 6 (`reviews/06-critique.md`), the linked permission gap:**

> **Location:** `call/AndroidCallStateListener` + `call/CallStateManager` — `READ_PHONE_STATE` gap (best-effort registration, `SecurityException` swallowed).
>
> **Issue:** Documented per `06-permission-decision.md` (verbatim sources A/B/C). On a real device without the permission, the OS refuses registration and call state is never observed; the telephony half is inert there. Not a seam failure — the ticket's criteria are about the seam and testability, and the spec's testing seams disclaim real telephony/device.
>
> **Risk:** A real-device call-driven pause/resume cannot be delivered without a just-in-time `READ_PHONE_STATE` flow in a later ticket.
>
> **Recommendation:** Leave as an open human decision; a later ticket adding the permission flow (and its explanation dialog) would be required before device delivery. Do not re-litigate.

**The two options, as named in Source A:**

1. **restore-call** — persist an in-flight call across the restart and re-apply its suspension after re-arming. This ticket does NOT do it: call state has no persisted representation in task 6 (Source A), and adding one would be a new behaviour beyond this ticket's scope.
2. **inert-on-reboot** — treat the pre-restart call as gone; the freshly-built observer sees only call-state changes that arrive after the restart.

**What this build does, stated explicitly rather than silently:** the restore path re-arms the persisted *armed* flag only. It builds a fresh `CallStateManager` (whose `callActive` latch starts clear) and re-registers the observer through the existing arm path, so no pre-restart call state is carried into the new session. Future call callbacks are observed as before. This is the unavoidable consequence of Source B's reset-on-detach plus the absence of any persisted call state — it is NOT a product decision made by this ticket. Both options above remain open for a human to choose; choosing restore-call would require a separate ticket that defines what is persisted and how a resumed call re-suspends capture.

**Linked permission gap:** this ticket adds no `READ_PHONE_STATE` declaration or prompt. Source C's human decision stands unchanged; on a real device without that grant the telephony half remains inert and only call-driven audio focus (ticket 05) is available. The JVM/Robolectric evidence proves wiring, not real telephony.

No device, emulator, SIM or live call is claimed.
