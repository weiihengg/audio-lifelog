package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertEquals;

import com.audio.lifelog.sync.SyncStatus;

import org.junit.Test;

/** The badge's public mapping: one visible word and one accessible description per state. */
public class SyncBadgeTest {
    @Test
    public void pendingMapsToPendingLabel() {
        assertBadge(SyncStatus.PENDING, "Pending", "Sync status: Pending");
    }

    @Test
    public void syncedMapsToSyncedLabel() {
        assertBadge(SyncStatus.SYNCED, "Synced", "Sync status: Synced");
    }

    @Test
    public void failedMapsToFailedLabel() {
        assertBadge(SyncStatus.FAILED, "Failed", "Sync status: Failed");
    }

    @Test
    public void audioPrunedMapsToAnHonestHistoricalLabel() {
        SyncBadge badge = SyncBadge.audioPruned();

        assertEquals("Audio pruned", badge.text());
        assertEquals("Sync status: Synced; local audio pruned, metadata retained",
                badge.contentDescription());
    }

    @Test(expected = NullPointerException.class)
    public void nullStatusIsRejectedRatherThanShownAsPending() {
        SyncBadge.from(null);
    }

    private static void assertBadge(SyncStatus status, String text, String description) {
        SyncBadge badge = SyncBadge.from(status);
        assertEquals(text, badge.text());
        assertEquals(description, badge.contentDescription());
    }
}
