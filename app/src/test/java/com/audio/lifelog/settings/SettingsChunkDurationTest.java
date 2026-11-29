package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

/** Pure JVM test of the v0.0.3 chunk-length preference: no Android framework, no device. */
public class SettingsChunkDurationTest {

    @Test
    public void freshDefaults_chunkLengthIs30Minutes() {
        Settings settings = Settings.defaults();

        assertEquals(ChunkDuration.MINUTES_30, settings.chunkDuration());
        assertEquals(30, settings.chunkDurationMinutes());
    }

    @Test
    public void everyChunkChoice_isAvailable_withOffRepresentedByZero() {
        assertEquals(30, ChunkDuration.MINUTES_30.minutes());
        assertEquals(60, ChunkDuration.MINUTES_60.minutes());
        assertEquals(0, ChunkDuration.OFF.minutes());
        assertEquals(30 * 60_000L, ChunkDuration.MINUTES_30.limitMillis());
        assertEquals(60 * 60_000L, ChunkDuration.MINUTES_60.limitMillis());
        assertFalse("Off must not be mistaken for a 0-minute recording",
                ChunkDuration.OFF.isChunkingEnabled());
    }

    @Test
    public void unknownStoredChunkLength_fallsBackToTheDocumentedDefault() {
        assertEquals(ChunkDuration.MINUTES_60, ChunkDuration.fromMinutes(60));
        assertEquals(ChunkDuration.OFF, ChunkDuration.fromMinutes(0));
        assertEquals(ChunkDuration.DEFAULT, ChunkDuration.fromMinutes(999));
        assertEquals(30, ChunkDuration.DEFAULT.minutes());
    }

    @Test
    public void builderChangesOnlyTheChunkLength() {
        Settings changed = Settings.defaults().toBuilder()
                .chunkDuration(ChunkDuration.MINUTES_60)
                .build();

        assertEquals(60, changed.chunkDurationMinutes());
        assertEquals(DebounceWindow.SECONDS_30, changed.debounceWindow());
        assertFalse(changed.wifiFilterEnabled());
    }
}
