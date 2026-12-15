package com.audio.lifelog.offload;

import com.audio.lifelog.sync.SyncTarget;

/** Finds the local receiver on the agreed service type; faked in JVM tests. */
public interface ServiceResolver {
    SyncTarget resolve();
}
