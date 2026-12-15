package com.audio.lifelog.sync;

/** Any non-timeout transport failure (DNS, refused connection, malformed response). */
public class SyncTransportException extends Exception {
    public SyncTransportException(String message) {
        super(message);
    }

    public SyncTransportException(String message, Throwable cause) {
        super(message, cause);
    }
}
