package com.audio.lifelog.debounce;

/**
 * One output produced while handling an event. Effects are returned in emission order so a
 * caller (or a test) can observe the exact command sequence without reaching into the engine.
 */
public interface Effect {

    /** A recorder command plus the session it applies to. */
    final class RecorderCommandEmitted implements Effect {
        private final RecorderCommand command;
        private final String sessionId;

        public RecorderCommandEmitted(RecorderCommand command, String sessionId) {
            this.command = command;
            this.sessionId = sessionId;
        }

        public RecorderCommand command() {
            return command;
        }

        public String sessionId() {
            return sessionId;
        }

        @Override
        public String toString() {
            return command + "(" + sessionId + ")";
        }
    }

    /** A haptic cue requested from the device's vibrator. */
    final class HapticCueEmitted implements Effect {
        private final HapticCue cue;

        public HapticCueEmitted(HapticCue cue) {
            this.cue = cue;
        }

        public HapticCue cue() {
            return cue;
        }

        @Override
        public String toString() {
            return cue.toString();
        }
    }

    /** A request to persist session metadata exactly once. */
    final class MetadataWritten implements Effect {
        private final SessionMetadata metadata;

        public MetadataWritten(SessionMetadata metadata) {
            this.metadata = metadata;
        }

        public SessionMetadata metadata() {
            return metadata;
        }

        @Override
        public String toString() {
            return metadata.toString();
        }
    }
}
