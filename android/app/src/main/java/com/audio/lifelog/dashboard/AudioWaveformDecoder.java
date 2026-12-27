package com.audio.lifelog.dashboard;

import java.io.File;

/** Boundary for extracting real amplitude peaks from a finalized audio file off the UI thread. */
public interface AudioWaveformDecoder {
    /** Returns {@link WaveformEnvelope#empty()} when decoding is unavailable or unsupported. */
    WaveformEnvelope decode(File audioFile, int barCount);
}
