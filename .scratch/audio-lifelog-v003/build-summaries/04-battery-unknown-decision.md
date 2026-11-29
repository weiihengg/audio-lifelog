# Decision note — ticket 04: battery UNKNOWN vs ticket 02 recorded assumption

This note exists because the ticket 04 build summary mentions a conflict inherited from ticket 02.
Per the project rule, both sources are quoted verbatim; the conflict is left for a human ruling and
is NOT silently reconciled here. Ticket 04 changes no store format and no battery behaviour.

## Source A — verbatim

`.scratch/audio-lifelog-v003/build-summaries/02.md`, "Assumptions (flagged)", item 3:

```
3. A battery reading outside 0..100 (including `UNKNOWN`) is stored as JSON `null`; a
   `recordBatteryChanged` delta is logged only when the percentage differs from the last one,
   including across a restart.
```

## Source B — verbatim

`app/src/main/java/com/audio/lifelog/events/TriggerEventStore.java`, lines 146-150 at the
ticket 03 tip `4554c65`:

```
    /** Records a battery percentage delta, ignoring a repeated reading. */
    public synchronized void recordBatteryChanged(int percent) {
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("battery percent out of range: " + percent);
        }
```

## Source C — verbatim

`.scratch/audio-lifelog-v003/reviews/02-critique.md`, concern 2 (Standards/ADR — non-blocking):

```
- **Issue:** the build summary's recorded assumption 3 states "A battery reading
  outside 0..100 (including UNKNOWN) is stored as JSON null", and `batteryPercent()`
  already implements null-for-out-of-range. But `recordBatteryChanged` throws
  `IllegalArgumentException` for any percent outside 0..100, so an `UNKNOWN` (-1)
  supplied directly to the store throws instead of storing null — contradicting the
  recorded decision. `AndroidBatteryLevelSource.percent()` already returns 0..100 or
  UNKNOWN, so the production path can hit this throw path through no fault of the
  adapter.
```

## Disposition

Left as an explicit human decision. Options are (a) change `recordBatteryChanged` to accept
`UNKNOWN` and store null, matching Source A, or (b) correct the recorded assumption. Doing either
would change ticket 02's store contract and is outside ticket 04's "auto-chunking only" scope.
No code, test or doc for ticket 02 was modified. The ticket 04 rotation producer calls only
`recordChunkRotated`, which is unaffected by this conflict.
