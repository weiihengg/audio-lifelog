# Decision note — SYNCED transition changed for retention (09)

Status: **behaviour deliberately changed by this ticket; ADR 0003 left as a historical record for a human ruling.** Every source is quoted verbatim.

## Source A — ADR 0003, decision 3 (lines 27–30)

> "3. **Bounded retry only for timeout and 5xx.** Three attempts total with linear backoff; a 4xx,
>    malformed response, generic I/O failure or exhausted budget does not retry. The coordinator
>    records `FAILED` on every non-success exit, including an already-`SYNCED` part whose retry
>    failed. A `Sleeper` seam keeps backoff out of test runtime."

## Source B — task-06 critique C2 (lines 34–38), carried into this ticket

> "**C2 — `SyncStateStore` is a point-lookup interface; the next three tickets need enumeration and lifecycle (non-blocking).**"
> "... Separately, last-write-wins status can demote `SYNCED` → `FAILED` (ADR 0003 decision 3, asserted by `failuresNeverOverwriteAnEarlierSyncedRecordWithSuccess`), so a transient failure after a verified transfer makes the audio permanently unprunable under 09's rule even though the receiver holds verified bytes — fail-safe for data, but silent storage growth."

## Source C — task-07 critique C2 (lines 34–38), carried into this ticket

> "**C2 — The `all()` enumeration widens `SyncStateStore` just enough for one reader, and the pruner still lacks delete/transition (non-blocking, inherited).**"
> "... the state store now enumerates but cannot delete or transition, and ticket 09 prunes audio on exactly this status, inheriting task-6 critique C2/C3 unaddressed (C2); ..."

## Source D — ticket 09 brief

> "Address the carried concern: add only the store read/lifecycle API this ticket genuinely needs, and ensure a later transient failure cannot demote an already-SYNCED part to FAILED in a way that blocks pruning forever. If that requires a small status-transition rule, implement and test it here; if it needs a spec change, flag it for a human rather than silently widening scope."

## What is in code

`SyncCoordinator.sync` returns `SYNCED` at once for an already-verified part (no re-upload), and its
`fail` path re-checks the store before writing so a concurrent verification cannot be demoted.
`SharedPreferencesSyncStateStore.get` treats a `SYNCED` row with no digest or no timestamp as
`PENDING`, so a corrupt row cannot authorise deletion. No `delete`/`remove` is added to
`SyncStateStore`: `all()` already supplies the enumeration, and retaining the `SYNCED` record is what
lets the dashboard distinguish a pruned session from a never-synced one. The earlier test
`failuresNeverOverwriteAnEarlierSyncedRecordWithSuccess` was replaced by
`retryFailureOnAnAlreadySyncedPart_keepsTheVerifiedStateAndDoesNotReupload`, not deleted silently;
the new expectation is the direct opposite and is stated in its Javadoc.

## Human action requested

Confirm the terminal-`SYNCED` rule and amend ADR 0003 decision 3 ("including an already-`SYNCED`
part whose retry failed") accordingly. If product wants last-write-wins restored, retention must
gain a separate "ever verified" fact; that is a spec/ADR change, not a builder decision.
