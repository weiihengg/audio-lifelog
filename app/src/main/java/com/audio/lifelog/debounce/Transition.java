package com.audio.lifelog.debounce;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Result of handling one injected event: states entered and effects emitted, in order. */
public final class Transition {
    private final State fromState;
    private final State toState;
    private final List<State> statesVisited;
    private final List<Effect> effects;

    Transition(State fromState, State toState, List<State> statesVisited, List<Effect> effects) {
        this.fromState = fromState;
        this.toState = toState;
        this.statesVisited = Collections.unmodifiableList(new ArrayList<>(statesVisited));
        this.effects = Collections.unmodifiableList(new ArrayList<>(effects));
    }

    public State fromState() {
        return fromState;
    }

    public State toState() {
        return toState;
    }

    /** States entered while handling this event, in order, excluding the origin state. */
    public List<State> statesVisited() {
        return statesVisited;
    }

    /** All effects in emission order. */
    public List<Effect> effects() {
        return effects;
    }

    public List<RecorderCommand> recorderCommands() {
        List<RecorderCommand> commands = new ArrayList<>();
        for (Effect effect : effects) {
            if (effect instanceof Effect.RecorderCommandEmitted) {
                commands.add(((Effect.RecorderCommandEmitted) effect).command());
            }
        }
        return Collections.unmodifiableList(commands);
    }

    public List<HapticCue> hapticCues() {
        List<HapticCue> cues = new ArrayList<>();
        for (Effect effect : effects) {
            if (effect instanceof Effect.HapticCueEmitted) {
                cues.add(((Effect.HapticCueEmitted) effect).cue());
            }
        }
        return Collections.unmodifiableList(cues);
    }

    public List<SessionMetadata> metadataWrites() {
        List<SessionMetadata> writes = new ArrayList<>();
        for (Effect effect : effects) {
            if (effect instanceof Effect.MetadataWritten) {
                writes.add(((Effect.MetadataWritten) effect).metadata());
            }
        }
        return Collections.unmodifiableList(writes);
    }

    @Override
    public String toString() {
        return "Transition{" + fromState + "->" + toState + ", visited=" + statesVisited
                + ", effects=" + effects + "}";
    }
}
