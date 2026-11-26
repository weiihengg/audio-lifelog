# Decision note — ticket 08: task-6 call-state carry-over (verbatim)

This remains a HUMAN DECISION. The sources are quoted verbatim from the task-07 note; ticket 08
does not silently reconcile or silently pick either behaviour, and adds no call persistence and no
call permission.

**Source A — Critique 06, concern 2 (`reviews/06-critique.md`), quoted verbatim in
`build-summaries/07-call-state-carry-over.md`:**

> **Issue:** The call manager reuses the one focus decision path and the shared pre-event debounce tick — this is the ticket's core value and is delivered correctly. The residual cost is the reset-on-detach behaviour: `AndroidCallStateListener.unregister` calls `manager.reset()`, which forgets an in-flight call so a re-arm during the same call can observe its next state change afresh.
>
> **Risk:** A real reboot/restore ticket (07/08) must decide whether to restore an in-flight call or treat it as inert; the call is not persisted anywhere, so there is no state to restore.
>
> **Recommendation:** Leave the reset as the smallest-seam behaviour, but record the reboot ticket's decision point explicitly: restore-call vs. inert-on-reboot, and whether a granted `READ_PHONE_STATE` flow is required for real-device delivery.

**Source B — build summary 06, assumption 4 (`build-summaries/06.md`), quoted verbatim:**

> The observer is registered on every arm and detached on every disarm/teardown; an in-flight call is forgotten on detach so a re-arm during the same call can observe its next change.

**Source C — Critique 06, concern 6 (`reviews/06-critique.md`), quoted verbatim:**

> **Issue:** Documented per `06-permission-decision.md` (verbatim sources A/B/C). On a real device without the permission, the OS refuses registration and call state is never observed; the telephony half is inert there. Not a seam failure — the ticket's criteria are about the seam and testability, and the spec's testing seams disclaim real telephony/device.
>
> **Risk:** A real-device call-driven pause/resume cannot be delivered without a just-in-time `READ_PHONE_STATE` flow in a later ticket.
>
> **Recommendation:** Leave as an open human decision; a later ticket adding the permission flow (and its explanation dialog) would be required before device delivery. Do not re-litigate.

**The two options, as named in Source A:**

1. **restore-call** — persist an in-flight call across the restart and re-apply its suspension after re-arming. This ticket does NOT do it: call state has no persisted representation (Source A), and adding one would be new behaviour beyond ticket 08.
2. **inert-on-reboot** — treat the pre-boot call as gone; the freshly built observer sees only call-state changes that arrive after the boot restore.

**What ticket 08 does, stated explicitly rather than silently:** the boot receiver re-arms only the
persisted *armed* flag, through the ordinary `ACTION_ARM` service path. That path builds a fresh
`CallStateManager` (whose `callActive` latch starts clear) and re-registers the observer, so no
pre-boot call state is carried into the new session. This is the unavoidable consequence of
Source B's reset-on-detach plus the absence of any persisted call state — it is NOT a product
decision made by this ticket. Both options above remain open for a human to choose; choosing
restore-call needs a separate ticket that defines what is persisted and how a resumed call
re-suspends capture.

**Linked permission gap:** ticket 08 adds no `READ_PHONE_STATE` declaration or prompt. Source C's
human decision stands unchanged; on a real device without that grant the telephony half remains
inert and only call-driven audio focus (ticket 05) is available. The JVM/Robolectric evidence proves
wiring, not real telephony. The only permission added is `RECEIVE_BOOT_COMPLETED`, which the normal
`BOOT_COMPLETED` broadcast requires and which requests nothing at runtime.

No device, emulator, SIM, live call or real reboot is claimed.
