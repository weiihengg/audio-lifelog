# Ticket 05 / Critique C4 rotation-hook decision — verbatim sources

The build summary and README mention Critique 04's rotation-policy concern; both sources are quoted
verbatim here so the decision is explicit rather than a paraphrase.

## Source A — Critique 04 (`04-critique.md`, Concern 4)

> ### Concern 4 — Rotation policy is not injection-aware
> - Location: `AudioCaptureCoordinator.rotationDue()` and `onClockTick()`
> - Issue: Rotation is a pure elapsed-time test (`partActiveMillis >= limitMillis`) with no seam to inject additional policy. Ticket 05/06's focus/call interruptions will almost certainly need to affect rotation semantics (e.g., rotate only while recording, or defer rotation across a pull-up). The coordinator has no hook to consult interruption state or a rotation policy.
> - Risk: Moderate — ticket 05/06 will likely need to extend the coordinator's interface/state, and this is the module most likely to change as interruption semantics land.
> - Recommendation: Introduce a `RotationPolicy` (or `shouldRotate(ChunkDuration)`) seam and inject it, keeping the elapsed-time test as the default policy. This converts the future edits into one seam plus a policy implementation and keeps `onClockTick` as a stable driver. Ticket 05/06 then adds its policy without touching the coordinator's coordination loop.

## Source B — production code in this worktree (`AudioCaptureCoordinator.java`)

> ```java
> public void onClockTick() {
>     if (!active || paused) {
>         return;
>     }
> ```
> ```java
> private void advanceTo(long now) {
>     if (!active) {
>         return;
>     }
>     if (!paused && now > lastObservedMillis) {
>         partActiveMillis += now - lastObservedMillis;
>     }
>     lastObservedMillis = now;
> }
> ```

## Decision for ticket 05

No `RotationPolicy` seam was added. Focus loss reaches the coordinator as the same PAUSE command
as a lift; `paused` already suppresses rotation and `partActiveMillis` already excludes suspended
time. Adding a policy hook now would be speculative generality with no production caller. If ticket
06 introduces call-specific rotation semantics, that is the point to add the seam; this ticket
records the existing behaviour instead of duplicating the chunk controller. Human review may still
choose the Critique recommendation earlier — this note leaves that choice open.
