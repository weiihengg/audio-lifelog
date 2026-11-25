package com.audio.lifelog.sync;

/** Production sleeper; the only implementation that really blocks a thread. */
public final class ThreadSleeper implements Sleeper {
    @Override
    public void sleep(long millis) throws InterruptedException {
        Thread.sleep(millis);
    }
}
