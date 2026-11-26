package com.audio.lifelog.sync;

/** Injectable delay so retry backoff is observable without sleeping in tests. */
public interface Sleeper {
    void sleep(long millis) throws InterruptedException;
}
