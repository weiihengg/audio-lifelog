package com.audio.lifelog.sync;

/** Abstract sync client: the one seam a simulated transport implements in tests. */
public interface SyncTransport {
    UploadResponse upload(UploadRequest request) throws SyncTransportException;
}
