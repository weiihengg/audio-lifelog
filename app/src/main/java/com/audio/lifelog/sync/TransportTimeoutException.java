package com.audio.lifelog.sync;

/** A read or connect timeout, the retryable network outcome. */
public final class TransportTimeoutException extends SyncTransportException {
    public TransportTimeoutException(String message) {
        super(message);
    }

    public TransportTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
