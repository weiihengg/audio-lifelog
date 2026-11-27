package com.audio.lifelog.updates;

/** Plain-message output seam. The production sink shows a dialog; tests record the strings. */
public interface UpdateMessageSink {
    void show(String title, String message);
}
