package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/** Pure JVM test of the settings value object: no Android framework, no device. */
public class SettingsTest {

    @Test
    public void defaults_matchTheZeroBloatConfigurationInTheSpecification() {
        Settings settings = Settings.defaults();

        assertEquals(DeskTriggerMode.FACE_UP_OR_DOWN, settings.deskTriggerMode());
        assertEquals(false, settings.wifiFilterEnabled());
        assertTrue("the optional filter starts with no allowed networks",
                settings.allowedSsids().isEmpty());
        assertFalse("ticket criterion 4 wins: the transit guard starts off",
                settings.transitInhibitEnabled());
        assertEquals(DebounceWindow.SECONDS_30, settings.debounceWindow());
        assertEquals(30L, settings.debounceWindow().seconds());
        assertEquals(30L, settings.debounceSeconds());
        assertEquals(true, settings.nightlySyncEnabled());
        assertTrue(settings.workstation().autoMdns());
        assertEquals("", settings.workstation().host());
        assertEquals(0, settings.workstation().port());
        assertEquals(RetentionPolicy.PURGE_AFTER_48_HOURS, settings.retentionPolicy());
        assertEquals(48, settings.retentionPolicy().hours());
        assertEquals("no secret is shipped in the default snapshot", "",
                settings.preSharedToken());
        assertEquals(ChunkDuration.DEFAULT, settings.chunkDuration());
        assertEquals(30, settings.chunkDurationMinutes());
        assertFalse(settings.wifiAutoArmOnRejoin());
        assertTrue("the launch update check is on by default per spec Decision 1",
                settings.autoCheckUpdatesOnLaunch());
    }

    @Test
    public void autoCheckUpdatesOnLaunch_canBeTurnedOffWithoutTouchingOtherFields() {
        Settings changed = Settings.defaults().toBuilder()
                .autoCheckUpdatesOnLaunch(false)
                .build();

        assertFalse(changed.autoCheckUpdatesOnLaunch());
        assertTrue(Settings.defaults().autoCheckUpdatesOnLaunch());
        assertEquals(RetentionPolicy.PURGE_AFTER_48_HOURS, changed.retentionPolicy());
        assertEquals(DebounceWindow.SECONDS_30, changed.debounceWindow());
    }

    /** Ticket criterion 4 ("transit guard disabled by default") wins over the spec table. */
    @Test
    public void transitGuard_isDisabledByDefault_perTicketCriterion4() {
        assertFalse("the ticket's default must win the source conflict",
                Settings.defaults().transitInhibitEnabled());
    }

    @Test
    public void builderChangesOnlyTheNamedField() {
        Settings changed = Settings.defaults().toBuilder()
                .debounceWindow(DebounceWindow.SECONDS_15)
                .build();

        assertEquals(DebounceWindow.SECONDS_15, changed.debounceWindow());
        assertEquals(DeskTriggerMode.FACE_UP_OR_DOWN, changed.deskTriggerMode());
        assertFalse(changed.transitInhibitEnabled());
        assertEquals(RetentionPolicy.PURGE_AFTER_48_HOURS, changed.retentionPolicy());
        assertEquals("local-shared-secret", changed.toBuilder()
                .preSharedToken("local-shared-secret").build().preSharedToken());
        assertEquals("", changed.preSharedToken());
    }

    @Test(expected = UnsupportedOperationException.class)
    public void allowedSsidsCannotBeMutatedThroughTheValueObject() {
        List<String> exposed = Settings.defaults().toBuilder()
                .allowedSsids(new ArrayList<>(Arrays.asList("Campus", "Office")))
                .build().allowedSsids();
        exposed.add("Another");
    }

    @Test
    public void enumsParseUnknownValuesToTheSafeDefault() {
        assertEquals(DebounceWindow.SECONDS_30, DebounceWindow.fromSeconds(999));
        assertEquals(RetentionPolicy.PURGE_AFTER_48_HOURS, RetentionPolicy.fromHours(-1));
        assertEquals(DebounceWindow.SECONDS_60, DebounceWindow.fromSeconds(60));
        assertEquals(RetentionPolicy.MANUAL_ONLY, RetentionPolicy.fromHours(0));
        assertEquals(Collections.emptyList(), Settings.defaults().allowedSsids());
    }
}
