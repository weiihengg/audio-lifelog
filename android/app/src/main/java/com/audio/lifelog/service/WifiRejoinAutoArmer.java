package com.audio.lifelog.service;

import com.audio.lifelog.state.ArmedStateRestorer;

import com.audio.lifelog.debounce.NetworkFilterEvent;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.settings.Settings;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * The one decision for opt-in auto-arm on a Wi-Fi rejoin. It reads the canonical settings snapshot
 * and the live state through suppliers, uses the service's ordinary re-arm callback and appends
 * through ticket 02's one {@link TriggerEventStore}. There is no second network monitor, no
 * permission operation and no second arm path: the caller owns those.
 *
 * <p>A "rejoin" is an emitted {@link NetworkFilterEvent.connectedTo} from the existing change-only
 * observer. With the toggle off, the filter off, an unreadable/non-whitelisted SSID or an app that
 * is already armed, no attempt is made and no timeline row is written.
 */
public final class WifiRejoinAutoArmer {
    /** The observable outcome of one network event at this seam. */
    public enum Outcome {
        ARMED,
        STAYED_DISARMED,
        NO_ATTEMPT
    }

    /** Stable marker the event log and tests use to identify a rejoin auto-arm row. */
    public static final String EVENT_MARKER = "wifi rejoin";

    private final Supplier<Settings> settings;
    private final Supplier<State> state;
    private final TriggerEventStore events;
    private final ArmedStateRestorer.Rearm rearm;

    public WifiRejoinAutoArmer(Supplier<Settings> settings, Supplier<State> state,
            TriggerEventStore events, ArmedStateRestorer.Rearm rearm) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.state = Objects.requireNonNull(state, "state");
        this.events = Objects.requireNonNull(events, "events");
        this.rearm = Objects.requireNonNull(rearm, "rearm");
    }

    /**
     * Applies one observed network event and returns what happened. Suppliers are resolved at call
     * time so a service that rebuilt its runtime on re-arm is never read through a stale capture.
     */
    public Outcome onNetworkEvent(NetworkFilterEvent event) {
        Objects.requireNonNull(event, "event");
        Settings current = settings.get();
        if (!current.wifiAutoArmEffective()
                || !event.isConnected()
                || !current.allowedSsids().contains(event.ssid())
                || state.get() != State.DISARMED) {
            return Outcome.NO_ATTEMPT;
        }
        String ssid = event.ssid();
        events.recordTransition(State.DISARMED, State.DISARMED,
                EVENT_MARKER + ": attempt after rejoin to " + ssid);
        ArmedStateRestorer.RearmResult result = rearm.run();
        if (result == ArmedStateRestorer.RearmResult.ARMED) {
            events.recordTransition(State.DISARMED, State.IDLE,
                    EVENT_MARKER + ": armed after rejoin to " + ssid);
            return Outcome.ARMED;
        }
        if (result == ArmedStateRestorer.RearmResult.REFUSED) {
            events.recordTransition(State.DISARMED, State.DISARMED,
                    EVENT_MARKER + ": re-arm REFUSED; stayed disarmed after rejoin to " + ssid);
            return Outcome.STAYED_DISARMED;
        }
        // ALREADY_ARMED: no transition happened, so no outcome row is invented.
        return Outcome.NO_ATTEMPT;
    }
}
