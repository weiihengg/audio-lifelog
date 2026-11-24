package com.audio.lifelog.debounce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.settings.DebounceWindow;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * PURE JVM DOMAIN EVIDENCE — no Android, no clock, no file I/O. The window is injected through the
 * domain constructor, and the pause/finalize boundary is observed only on returned Transitions.
 * Stills waits remain the v0.0.1 3.0 s rule; this suite does not touch them.
 */
public class ConfigurableDebounceTest {

    @Test
    public void defaultConstructorKeepsTheThirtySecondBoundary() {
        DebounceStateMachine machine = armedMachine(new DebounceStateMachine());
        liftAt(machine, 10);

        Transition inside = machine.onEvent(TimerTick.at(39));
        assertEquals(State.SUSPENDED, machine.state());
        assertTrue("29 s into the suspension is still inside the window",
                commands(inside).isEmpty());

        Transition atBoundary = machine.onEvent(TimerTick.at(40));
        assertEquals(State.IDLE, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP), commands(atBoundary));
    }

    @Test
    public void fifteenSecondWindow_finalizesAtFifteenSeconds_notAtThirty() {
        DebounceStateMachine machine = configured(DebounceWindow.SECONDS_15);
        liftAt(machine, 10);

        assertEquals(State.SUSPENDED, machine.state());
        assertTrue("14 s into suspension must not finalize",
                commands(machine.onEvent(TimerTick.at(24))).isEmpty());
        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP),
                commands(machine.onEvent(TimerTick.at(25))));
        assertEquals(State.IDLE, machine.state());
    }

    @Test
    public void thirtySecondWindow_finalizesAtThirtySeconds() {
        DebounceStateMachine machine = configured(DebounceWindow.SECONDS_30);
        liftAt(machine, 10);

        assertTrue(commands(machine.onEvent(TimerTick.at(39))).isEmpty());
        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP),
                commands(machine.onEvent(TimerTick.at(40))));
        assertEquals(State.IDLE, machine.state());
    }

    @Test
    public void sixtySecondWindow_finalizesAtSixtySeconds_notAtThirty() {
        DebounceStateMachine machine = configured(DebounceWindow.SECONDS_60);
        liftAt(machine, 10);

        assertEquals("39 s into suspension is inside a 60 s window", State.SUSPENDED,
                machine.state());
        assertTrue("30 s into suspension must not finalize",
                commands(machine.onEvent(TimerTick.at(40))).isEmpty());
        assertTrue("59 s into suspension must not finalize",
                commands(machine.onEvent(TimerTick.at(69))).isEmpty());
        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP),
                commands(machine.onEvent(TimerTick.at(70))));
        assertEquals(State.IDLE, machine.state());
    }

    @Test
    public void sixtySecondWindow_resumesAfterFortySeconds_whereThirtyWouldHaveFinalized() {
        DebounceStateMachine machine = configured(DebounceWindow.SECONDS_60);
        String session = startAt(machine, 10);
        machine.onEvent(OrientationEvent.LIFTED);

        machine.onEvent(TimerTick.at(50));
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition resumed = machine.onEvent(MotionVariance.sample(0.01, 3));

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.RESUME), commands(resumed));
        assertEquals("resume keeps the original session", session, machine.currentSessionId());
    }

    @Test(expected = IllegalArgumentException.class)
    public void nonPositiveWindowIsRejected() {
        new DebounceStateMachine(0);
    }

    // --- helpers -----------------------------------------------------------------------------

    private static DebounceStateMachine configured(DebounceWindow window) {
        return new DebounceStateMachine(window.seconds());
    }

    private static DebounceStateMachine armedMachine(DebounceStateMachine machine) {
        machine.onEvent(ArmEvent.ARM);
        return machine;
    }

    /** Arms, stamps the start time and reaches RECORDING through the public event boundary. */
    private static String startAt(DebounceStateMachine machine, long second) {
        armedMachine(machine);
        machine.onEvent(TimerTick.at(second));
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition started = machine.onEvent(MotionVariance.sample(0.01, 3));
        assertEquals(Arrays.asList(RecorderCommand.START), commands(started));
        return machine.currentSessionId();
    }

    private static void liftAt(DebounceStateMachine machine, long second) {
        startAt(machine, second);
        assertEquals(Arrays.asList(RecorderCommand.PAUSE),
                commands(machine.onEvent(OrientationEvent.LIFTED)));
    }

    private static List<RecorderCommand> commands(Transition transition) {
        List<RecorderCommand> result = new ArrayList<>();
        for (Effect effect : transition.effects()) {
            if (effect instanceof Effect.RecorderCommandEmitted) {
                result.add(((Effect.RecorderCommandEmitted) effect).command());
            }
        }
        return result;
    }
}
