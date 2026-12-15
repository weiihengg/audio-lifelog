package com.audio.lifelog.events;

/** Why a placement guard rejected a sample. Labels match the v0.0.3 specification. */
public enum GuardReason {
    LUX_TOO_LOW,
    VARIANCE_TOO_HIGH,
    TRANSIT_DETECTED,
    WIFI_NOT_ALLOWED
}
