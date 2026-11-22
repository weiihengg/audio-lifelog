package com.audio.lifelog.audiocapture;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;

/**
 * Answers encoder capability from the platform codec list. There is no public "supports Ogg"
 * query, so a discoverable Opus encoder is the proxy; any query failure fails safe to AAC-LC.
 */
public final class AndroidEncoderCapability implements EncoderCapability {
    @Override
    public boolean supportsOggOpus() {
        try {
            for (MediaCodecInfo info :
                    new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (!info.isEncoder()) {
                    continue;
                }
                for (String type : info.getSupportedTypes()) {
                    if (MediaFormat.MIMETYPE_AUDIO_OPUS.equalsIgnoreCase(type)) {
                        return true;
                    }
                }
            }
        } catch (RuntimeException unavailable) {
            return false;
        }
        return false;
    }
}
