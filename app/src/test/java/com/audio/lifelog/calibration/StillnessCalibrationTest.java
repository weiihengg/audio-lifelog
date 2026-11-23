package com.audio.lifelog.calibration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;
import com.audio.lifelog.sensorfusion.SensorEventSource;
import com.audio.lifelog.sensorfusion.SensorFusionAdapter;
import com.audio.lifelog.sensorfusion.SensorReading;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * [blocking] Calibrates the single variance threshold against two distinct desk surfaces.
 *
 * <p>The two recorded profiles enter through the public {@link SensorEventSource} seam and the
 * outcome is observed only on {@link DebounceStateMachine#state()} and {@link Transition}. The
 * variance figures in the log are computed independently from the fixture magnitudes, so the
 * assertions can disagree with production code. No device, emulator or private access is used.
 */
public class StillnessCalibrationTest {

    private static final String[] PROFILES = {"wood-desk.csv", "mousepad.csv"};
    private static final String LOG_RELATIVE_PATH =
            ".scratch/audio-lifelog/evidence/10-calibration-log.txt";

    @Test
    public void thresholdSeparatesRestFromDisturbanceOnTwoDistinctSurfaces() throws IOException {
        List<DeskSurfaceProfile> profiles = loadProfiles();

        assertEquals("calibration needs two distinct surfaces", 2, profiles.size());
        assertNotEquals(profiles.get(0).surfaceName(), profiles.get(1).surfaceName());

        for (DeskSurfaceProfile profile : profiles) {
            double rest = profile.trailingVariance(DeskSurfaceProfile.Phase.REST);
            double disturbed = profile.trailingVariance(DeskSurfaceProfile.Phase.DISTURBED);
            assertTrue(profile.surfaceName() + ": resting variance in the production window "
                    + "must be below the limit (" + rest + ")",
                    rest < CalibrationThresholds.STILLNESS_VARIANCE_LIMIT);
            assertTrue(profile.surfaceName() + ": disturbed variance in the production window "
                    + "must reach the limit (" + disturbed + ")",
                    disturbed >= CalibrationThresholds.STILLNESS_VARIANCE_LIMIT);
        }

        writeEvidenceLog(CalibrationLog.render(profiles));
    }

    @Test
    public void eachSurface_restingProfileStartsRecordingAtThePublicSeam() throws IOException {
        for (DeskSurfaceProfile profile : loadProfiles()) {
            List<Transition> transitions = pump(profile, DeskSurfaceProfile.Phase.REST);
            assertTrue(profile.surfaceName() + ": resting on this desk must start a session",
                    commands(transitions).contains(RecorderCommand.START));
        }
    }

    @Test
    public void eachSurface_disturbedProfileNeverStartsRecordingAtThePublicSeam()
            throws IOException {
        for (DeskSurfaceProfile profile : loadProfiles()) {
            List<Transition> transitions = pump(profile, DeskSurfaceProfile.Phase.DISTURBED);
            assertTrue(profile.surfaceName() + ": tapping on this desk must never start",
                    !commands(transitions).contains(RecorderCommand.START));
        }
    }

    @Test
    public void recordedProfilesAreDeterministic() throws IOException {
        for (String name : PROFILES) {
            DeskSurfaceProfile first = DeskSurfaceProfile.load(name);
            DeskSurfaceProfile again = DeskSurfaceProfile.load(name);
            assertEquals(first.trailingVariance(DeskSurfaceProfile.Phase.REST),
                    again.trailingVariance(DeskSurfaceProfile.Phase.REST), 0.0);
            assertEquals(first.trailingVariance(DeskSurfaceProfile.Phase.DISTURBED),
                    again.trailingVariance(DeskSurfaceProfile.Phase.DISTURBED), 0.0);
        }
    }

    private static List<DeskSurfaceProfile> loadProfiles() throws IOException {
        List<DeskSurfaceProfile> profiles = new ArrayList<>();
        for (String name : PROFILES) {
            profiles.add(DeskSurfaceProfile.load(name));
        }
        return profiles;
    }

    private static List<Transition> pump(DeskSurfaceProfile profile,
            DeskSurfaceProfile.Phase phase) {
        DebounceStateMachine machine = new DebounceStateMachine();
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(0));
        List<SensorReading> readings = profile.readings(phase);
        SensorEventSource source = () -> new ArrayList<>(readings);
        return new SensorFusionAdapter(source, machine).pump();
    }

    private static List<RecorderCommand> commands(List<Transition> transitions) {
        List<RecorderCommand> commands = new ArrayList<>();
        for (Transition transition : transitions) {
            commands.addAll(transition.recorderCommands());
        }
        return commands;
    }

    private static void writeEvidenceLog(String log) throws IOException {
        File workingDir = new File(System.getProperty("user.dir"));
        File repoRoot = "app".equals(workingDir.getName()) ? workingDir.getParentFile() : workingDir;
        File target = new File(repoRoot, LOG_RELATIVE_PATH);
        Files.createDirectories(target.getParentFile().toPath());
        Files.write(target.toPath(), log.getBytes(StandardCharsets.UTF_8));
    }
}
