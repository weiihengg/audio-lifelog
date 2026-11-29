# Ticket 11 — pre-agreed test seams

Scope from the ticket (`.scratch/audio-lifelog-v003/issues/11-wifi-rejoin-auto-arm.md`), the
v0.0.3 spec (Implementation Decision 1 line 80, User Story 9 line 70, permissions note line 139,
Testing Decision 4 line 121) and the existing task-1/2/4/7 code: an OPT-IN, default-off rejoin
toggle that moves DISARMED -> IDLE once when a whitelisted Wi-Fi network reconnects. With the
toggle off or the filter off, or on a non-whitelisted network, reconnecting changes nothing.
The existing `WifiNetworkObserver`, the existing `armIfNeeded()` arm path and ticket 02's one
`TriggerEventStore` are reused; no second network monitor, no new permission, no new event store.

Out of scope: changing the default (off), any permission prompt, a second network callback,
boot-time listening (explicit non-goal per `BuildPlan/INTENT.md`, PR #29 closed), QA/Critique scores (separate roles). No device or emulator is
claimed: network events are injected at public seams and observed as JVM/Robolectric framework
state.

The earlier v0.0.2 reconnect decision note is a human-visible document conflict, recorded
verbatim in `build-summaries/11-reconnect-arming-decision.md` BEFORE any behaviour choice. This
ticket implements the ticket's explicit opt-in form; the note leaves the historical ruling to a
human and does not silently reconcile the two documents.

1. **Rejoin decision seam (`WifiRejoinAutoArmer.onNetworkEvent`, pure JVM).** A new production
   class in `app/src/main` takes the one settings snapshot, the live state, the shared event store
   and the service's ordinary tri-state re-arm callback. It returns one observable outcome
   (`ARMED`, `STAYED_DISARMED`, `NO_ATTEMPT`) and appends ONE attempt row plus ONE outcome row to
   the real store only when a real attempt occurs. Tests inject a controlled store, settings and
   callback; no framework, no private method, no mocked store. Catches a wrong gate (toggle,
   filter, whitelist, state), a second store writer and a silent re-arm; misses framework
   registration (seam 2).

2. **Public service dispatch seam (`LifelogForegroundService.dispatch(DomainEvent)`, Robolectric).**
   A real `NetworkFilterEvent` is injected through the same public boundary the existing Wi-Fi
   observer uses; observations are public framework state: `ShadowSensorManager` listener count,
   `ShadowNotificationManager` notice identity/size, the service's public accessors
   (`state()`, `isWifiObserverActive()`, `isSensorListenerRegistered()`, `domainSettings()`), a
   `ShadowActivity`'s last requested permission and the shared event store. Also drives the real
   `ConnectivityManager.NetworkCallback` (one callback only) so the production observer, not a
   test double, delivers the rejoin. Catches a second monitor, a missing foreground re-post,
   arming without the arm path and a permission request; misses a real router/OS callback.

3. **Settings live-apply seam (`LifelogRuntime.applyWifiFilter` + `SettingsActivity` save signal,
   JVM + existing Robolectric suite).** The one canonical settings record must reach a running
   service when the rejoin toggle changes alone; the domain snapshot is observed through the
   public `domainSettings()` accessor. Catches a stale opt-in after the user enables it without
   re-arming; misses an OS-driven settings reset.

No private method, private field or mocked event store is used by any suite. One new Robolectric
class is introduced; its `@ConscryptMode(OFF)` annotation and the README inventory count are
updated in the same change.
