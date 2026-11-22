package com.audio.lifelog.debounce;

/**
 * User / Quick-Settings-tile disarming action: the any-state -> DISARMED transition.
 *
 * <p>Like {@link ArmEvent}, this belongs to the domain rather than to any Android caller: the
 * state machine is the single owner of the armed/disarmed rule. Disarming an active capture
 * finalizes it through the same path as the 30-second timeout, so no caller needs a second
 * "stop and save" implementation.
 */
public enum DisarmEvent implements DomainEvent {
    DISARM
}
