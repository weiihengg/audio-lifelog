package com.audio.lifelog.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.ui.ConditionReadinessModel.Item;
import com.audio.lifelog.ui.ConditionReadinessModel.ReadinessTone;

import org.junit.Test;

import java.util.List;

/**
 * Pure unit seam tests for the shared #112 trigger-condition readiness model used by both
 * MainActivity and the Settings "Test Trigger & Sensors" dry-run dialog.
 */
public class ConditionReadinessModelTest {

    @Test
    public void disarmedState_reportsAllSixItemsNeutralWithAccessibleDescriptions() {
        List<Item> items = ConditionReadinessModel.evaluate(
                LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_UP_OR_DOWN),
                false,
                true);

        assertEquals(6, items.size());
        assertEquals("Wi-Fi", items.get(0).label());
        assertEquals("Motion", items.get(1).label());
        assertEquals("Desk", items.get(2).label());
        assertEquals("Still", items.get(3).label());
        assertEquals("Private", items.get(4).label());
        assertEquals("Mic", items.get(5).label());
        for (Item item : items) {
            assertEquals("Disarmed item " + item.label() + " must be NEUTRAL",
                    ReadinessTone.NEUTRAL, item.tone());
            assertTrue(item.contentDescription().contains(item.label()));
        }
    }

    @Test
    public void allMandatoryConditionsSatisfied_marksWifiMotionDeskStillPrivateMicReadyGreen() {
        LifelogStatusSnapshot snap = new LifelogStatusSnapshot(
                State.RECORDING,
                DeskTriggerMode.FACE_UP_OR_DOWN,
                true, true,
                true, false,
                "Face-down", true,
                true, 3.0, 3.0);

        List<Item> items = ConditionReadinessModel.evaluate(snap, false, true);

        for (Item item : items) {
            assertEquals("Satisfied item " + item.label() + " must be READY (green)",
                    ReadinessTone.READY, item.tone());
            assertTrue("Readout must include checkmark symbol for " + item.label(),
                    item.readout().contains("✓"));
        }
    }

    @Test
    public void waitingStillness_marksStillAmberAndReportsProgressSeconds() {
        LifelogStatusSnapshot snap = new LifelogStatusSnapshot(
                State.IDLE,
                DeskTriggerMode.FACE_UP_OR_DOWN,
                false, true,
                false, false,
                "Face-up desk", true,
                false, 1.2, 3.0);

        List<Item> items = ConditionReadinessModel.evaluate(snap, false, true);

        assertEquals(ReadinessTone.NEUTRAL, items.get(0).tone()); // optional Wi-Fi filter off
        assertEquals(ReadinessTone.NEUTRAL, items.get(1).tone()); // optional transit guard off
        assertEquals(ReadinessTone.READY, items.get(2).tone());   // Desk ready = green
        assertEquals(ReadinessTone.WAITING, items.get(3).tone()); // Still settling = amber
        assertTrue(items.get(3).readout().contains("1.2/3.0s"));
        assertEquals(ReadinessTone.READY, items.get(4).tone());   // Private clear = green
        assertEquals(ReadinessTone.READY, items.get(5).tone());   // Mic ready = green
    }

    @Test
    public void blockingConditions_markRedWithCrossAndSurfaceInDryRunMessage() {
        LifelogStatusSnapshot snap = new LifelogStatusSnapshot(
                State.IDLE,
                DeskTriggerMode.FACE_DOWN_ONLY,
                true, false,
                true, true,
                "Handheld", false,
                false, 0.0, 3.0);

        List<Item> items = ConditionReadinessModel.evaluate(snap, true, false);

        assertEquals(ReadinessTone.BLOCKED, items.get(0).tone());
        assertTrue(items.get(0).readout().contains("✗"));
        assertEquals(ReadinessTone.BLOCKED, items.get(1).tone());
        assertTrue(items.get(1).readout().contains("✗"));
        assertEquals(ReadinessTone.BLOCKED, items.get(2).tone());
        assertEquals(ReadinessTone.WAITING, items.get(3).tone());
        assertEquals(ReadinessTone.BLOCKED, items.get(4).tone());
        assertTrue(items.get(4).readout().contains("✗"));
        assertEquals(ReadinessTone.BLOCKED, items.get(5).tone());
        assertTrue(items.get(5).readout().contains("✗"));

        String dryRun = ConditionReadinessModel.formatDryRunMessage(snap, true, false);
        assertTrue("Dry-run dialog must name blocking condition",
                dryRun.toLowerCase().contains("blocked by"));
        assertTrue(dryRun.contains("Wi-Fi"));
        assertTrue(dryRun.contains("Desk"));
        assertTrue(dryRun.contains("Private"));
        assertTrue(dryRun.contains("Mic"));
    }
}
