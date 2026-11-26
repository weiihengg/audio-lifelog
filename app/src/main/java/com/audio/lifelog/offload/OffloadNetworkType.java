package com.audio.lifelog.offload;

/**
 * Framework-independent network guard for an offload request. One enum, one mapping site in
 * {@link WorkManagerOffloadScheduler}, shared by the nightly and manual entry points.
 */
public enum OffloadNetworkType {
    CONNECTED,
    UNMETERED
}
