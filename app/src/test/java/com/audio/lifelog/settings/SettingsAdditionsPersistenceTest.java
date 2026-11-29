package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. Two repository instances
 * over the same app-private SharedPreferences file stand in for two process lifetimes. The only
 * asserted seam is {@link SettingsRepository#load()} / {@link SettingsRepository#save()}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class SettingsAdditionsPersistenceTest {
    private Context app;
    private SettingsRepository repository;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        repository = new SharedPreferencesSettingsRepository(app);
    }

    @Test
    public void freshInstall_chunkLengthIs30Minutes() {
        assertEquals(30, repository.load().chunkDurationMinutes());
    }

    @Test
    public void chosenChunkLength_survivesANewRepositoryInstance() {
        repository.save(Settings.defaults().toBuilder()
                .chunkDuration(ChunkDuration.MINUTES_60).build());
        assertEquals(60, new SharedPreferencesSettingsRepository(app).load()
                .chunkDurationMinutes());

        repository.save(Settings.defaults().toBuilder()
                .chunkDuration(ChunkDuration.OFF).build());
        assertEquals(0, new SharedPreferencesSettingsRepository(app).load()
                .chunkDurationMinutes());
    }

    @Test
    public void savingDefaults_erasesAPreviouslyChosenChunkLength() {
        repository.save(Settings.defaults().toBuilder()
                .chunkDuration(ChunkDuration.OFF).build());
        repository.save(Settings.defaults());

        assertEquals(ChunkDuration.DEFAULT,
                new SharedPreferencesSettingsRepository(app).load().chunkDuration());
    }

    @Test
    public void wifiAutoArm_defaultsOff_andSurvivesANewRepositoryInstance() {
        assertFalse(repository.load().wifiAutoArmOnRejoin());

        repository.save(Settings.defaults().toBuilder()
                .wifiFilterEnabled(true)
                .wifiAutoArmOnRejoin(true)
                .build());

        Settings reloaded = new SharedPreferencesSettingsRepository(app).load();
        assertTrue(reloaded.wifiFilterEnabled());
        assertTrue(reloaded.wifiAutoArmOnRejoin());
        assertTrue(reloaded.wifiAutoArmEffective());

        repository.save(Settings.defaults());
        assertFalse(new SharedPreferencesSettingsRepository(app).load().wifiAutoArmOnRejoin());
    }

    @Test
    public void autoUpdate_defaultsOn_andSurvivesANewRepositoryInstance() {
        assertTrue(repository.load().autoCheckUpdatesOnLaunch());

        repository.save(Settings.defaults().toBuilder()
                .autoCheckUpdatesOnLaunch(false).build());

        assertFalse(new SharedPreferencesSettingsRepository(app).load()
                .autoCheckUpdatesOnLaunch());

        repository.save(Settings.defaults());
        assertTrue(new SharedPreferencesSettingsRepository(app).load()
                .autoCheckUpdatesOnLaunch());
    }
}
