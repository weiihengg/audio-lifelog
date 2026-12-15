package com.audio.lifelog.eventlog;

import static org.junit.Assert.assertEquals;

import com.audio.lifelog.R;
import com.audio.lifelog.events.EventType;

import org.junit.Test;

/**
 * Verifies deterministic semantic accent mapping for Event Log timeline pips across all EventTypes.
 */
public class EventLogPipColorTest {

    @Test
    public void mapsAllEventTypesToQuietInstrumentSemanticAccents() {
        assertEquals(R.color.lifelog_accent_recording,
                EventLogActivity.pipColorFor(EventType.GUARD_REJECTION, "Transit detected"));
        assertEquals(R.color.lifelog_accent_recording,
                EventLogActivity.pipColorFor(EventType.INTERRUPTION, "Audio focus lost"));

        assertEquals(R.color.lifelog_accent_synced,
                EventLogActivity.pipColorFor(EventType.STATE_TRANSITION, "Triggered: Face-down on desk"));
        assertEquals(R.color.lifelog_accent_armed,
                EventLogActivity.pipColorFor(EventType.STATE_TRANSITION, "Paused: Phone lifted"));
        assertEquals(R.color.lifelog_accent_armed,
                EventLogActivity.pipColorFor(EventType.STATE_TRANSITION, "Lift Grace (30s)"));

        assertEquals(R.color.lifelog_accent_synced,
                EventLogActivity.pipColorFor(EventType.CHUNK_ROTATED, "part_001.opus"));
        assertEquals(R.color.lifelog_accent_disarmed,
                EventLogActivity.pipColorFor(EventType.BATTERY_CHANGED, "84%"));
    }
}
