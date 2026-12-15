package com.audio.lifelog.state;

/**
 * The durable owner of the one armed/disarmed flag. No other class keeps a copy: the service reads
 * this seam on a sticky restart and writes it only from its single state-change sink.
 */
public interface ArmedStateStore {
    boolean isArmed();

    void setArmed(boolean armed);
}
