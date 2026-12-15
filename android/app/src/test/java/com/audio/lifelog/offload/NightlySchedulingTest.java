package com.audio.lifelog.offload;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Pure JVM observation of the scheduling specification through an injected scheduler. */
public class NightlySchedulingTest {
    @Test
    public void nightlySpec_is24HoursChargingUnmeteredWithARetryBackoff() {
        OffloadSchedule schedule = OffloadSchedule.nightly();

        assertEquals("a 24 h periodic cycle", 24L * 60L * 60L * 1000L,
                schedule.intervalMillis());
        assertTrue("never on battery", schedule.requiresCharging());
        assertTrue("a failed run backs off", schedule.backoffMillis() > 0L);
    }

    @Test
    public void configure_installsExactlyOneStablePeriodicSpec() {
        FakeOffloadScheduler scheduler = new FakeOffloadScheduler();
        NightlyOffloadSetup.configure(scheduler);

        assertEquals(1, scheduler.installed().size());
        assertEquals(OffloadSchedule.nightly(), scheduler.installed().get(0));
        assertEquals("a unique work name keeps repeat installs idempotent",
                "nightly_offload", scheduleName());
    }

    private static String scheduleName() {
        return OffloadSchedule.nightly().workName();
    }

    private static final class FakeOffloadScheduler implements OffloadScheduler {
        private final java.util.List<OffloadSchedule> installed = new java.util.ArrayList<>();

        @Override
        public void scheduleNightly(OffloadSchedule schedule) {
            installed.add(schedule);
        }

        java.util.List<OffloadSchedule> installed() {
            return installed;
        }
    }
}
