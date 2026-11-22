package com.audio.lifelog.testing;

import java.io.File;

/**
 * Reads the session id from the committed part filename
 * {@code LIFELOG_<YYYYMMDD>_<HHMMSS>_<session>_part<NN>.opus}. Tests use this so the "same file"
 * claim comes from the artifact itself rather than from runtime state.
 */
public final class PartFileName {
    private PartFileName() {
    }

    public static String sessionIdOf(File part) {
        String name = part.getName();
        int dateMark = name.indexOf('_');
        int timeMark = dateMark < 0 ? -1 : name.indexOf('_', dateMark + 1);
        int sessionMark = timeMark < 0 ? -1 : name.indexOf('_', timeMark + 1);
        int partMark = sessionMark < 0 ? -1 : name.indexOf("_part", sessionMark + 1);
        if (sessionMark < 0 || partMark < sessionMark) {
            throw new IllegalArgumentException("unexpected part name: " + name);
        }
        return name.substring(sessionMark + 1, partMark);
    }
}
