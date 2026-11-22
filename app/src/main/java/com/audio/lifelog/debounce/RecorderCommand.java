package com.audio.lifelog.debounce;

/** Commands handed to the recorder adapter. The engine never touches Android APIs. */
public enum RecorderCommand {
    START,
    PAUSE,
    RESUME,
    STOP
}
