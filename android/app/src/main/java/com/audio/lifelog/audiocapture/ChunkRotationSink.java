package com.audio.lifelog.audiocapture;

/**
 * Rotation notification for the one producer of chunk-rotated events. Called once per rotation,
 * after the previous part's metadata is committed and the next part is open, so an observer never
 * sees an event for a part that does not exist yet. Production wires this to the event store's
 * public append seam; tests substitute a recorder of their own.
 */
@FunctionalInterface
public interface ChunkRotationSink {
    /**
     * @param sessionId the unchanged logical session id
     * @param openedPartNumber the part that was just opened (2 for the first rotation)
     */
    void onChunkRotated(String sessionId, int openedPartNumber);
}
