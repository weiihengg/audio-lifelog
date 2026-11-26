package com.audio.lifelog.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Pure JVM test: SHA-256 digests are checked against published known-answer vectors. */
public class FileSha256Test {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void abc_matchesThePublishedSha256Vector() throws Exception {
        File file = folder.newFile("audio.opus");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write("abc".getBytes(StandardCharsets.UTF_8));
        }

        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                FileSha256.hex(file));
    }

    @Test
    public void emptyFile_matchesTheEmptyStringVector() throws Exception {
        File file = folder.newFile("metadata.json");

        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                FileSha256.hex(file));
    }

    @Test
    public void digestIsLowerCaseHexOfExactly64Characters() throws Exception {
        File file = folder.newFile("payload.opus");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(new byte[]{0, 1, 2, 3, -1, -128});
        }

        String digest = FileSha256.hex(file);
        assertEquals(64, digest.length());
        assertTrue(digest.matches("[0-9a-f]{64}"));
    }
}
