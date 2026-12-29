package com.audio.lifelog.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.WorkstationAddress;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicReference;

public class WorkstationLinkBusTest {

    @Test
    public void deriveInitialState_marksUnpairedWhenHostOrTokenMissing() {
        Settings empty = Settings.defaults();
        WorkstationLinkSnapshot unpaired = WorkstationLinkSnapshot.fromSettings(empty, null);
        assertEquals(WorkstationLinkState.UNPAIRED, unpaired.state());
        assertTrue(unpaired.label().toLowerCase().contains("not paired"));

        Settings hostOnly = empty.toBuilder()
                .workstation(WorkstationAddress.manual("100.64.0.10", 8765))
                .preSharedToken("")
                .build();
        assertEquals(WorkstationLinkState.UNPAIRED,
                WorkstationLinkSnapshot.fromSettings(hostOnly, null).state());
    }

    @Test
    public void deriveInitialState_marksPairedCheckingUntilProbeOrSyncReports() {
        Settings paired = Settings.defaults().toBuilder()
                .workstation(WorkstationAddress.manual("100.64.0.10", 8765))
                .preSharedToken("tok-secret")
                .build();

        WorkstationLinkSnapshot unknown = WorkstationLinkSnapshot.fromSettings(paired, null);
        assertEquals(WorkstationLinkState.CHECKING, unknown.state());
        assertTrue(unknown.label().toLowerCase().contains("laptop"));

        WorkstationLinkSnapshot reachable = WorkstationLinkSnapshot.fromProbe(
                ProbeResult.connected("0.0.10", 12L), 1000L);
        assertEquals(WorkstationLinkState.CONNECTED, reachable.state());
        assertEquals(reachable, WorkstationLinkSnapshot.fromSettings(paired, reachable));

        WorkstationLinkSnapshot offline = WorkstationLinkSnapshot.fromProbe(
                ProbeResult.unreachable("timeout"), 2000L);
        assertEquals(WorkstationLinkState.OFFLINE, offline.state());
        assertTrue(offline.detail().toLowerCase().contains("timeout"));
    }

    @Test
    public void bus_notifiesListenersAndTracksTransferringTransitions() {
        WorkstationLinkBus.resetForTest();
        AtomicReference<WorkstationLinkSnapshot> seen = new AtomicReference<>();
        WorkstationLinkBus.addListener(seen::set);
        try {
            WorkstationLinkSnapshot transferring = WorkstationLinkSnapshot.transferring(500L);
            WorkstationLinkBus.publish(transferring);
            assertEquals(WorkstationLinkState.TRANSFERRING, seen.get().state());
            assertEquals(WorkstationLinkState.TRANSFERRING, WorkstationLinkBus.current().state());

            WorkstationLinkSnapshot authFail = WorkstationLinkSnapshot.fromProbe(
                    ProbeResult.unauthorized(), 600L);
            WorkstationLinkBus.publish(authFail);
            assertEquals(WorkstationLinkState.OFFLINE, seen.get().state());
            assertTrue(seen.get().detail().toLowerCase().contains("unauthorized"));
        } finally {
            WorkstationLinkBus.removeListener(seen::set);
            WorkstationLinkBus.resetForTest();
        }
    }
}
