package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.Spinner;

import com.audio.lifelog.ui.MainActivity;
import com.audio.lifelog.R;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowActivity;

import java.util.Arrays;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. Views are driven through
 * public widget APIs and persistence is read through a fresh repository instance. Robolectric
 * does not rasterize the screen and does not render OS permission dialogs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class SettingsActivityTest {
    private SettingsRepository repository;

    @Before
    public void setUp() {
        repository = new SharedPreferencesSettingsRepository(RuntimeEnvironment.getApplication());
    }

    @Test
    public void freshLaunch_showsEveryZeroBloatDefault() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        assertEquals("Face-Up or Face-Down (Default)", selectedSpinner(activity, R.id.desk_mode_spinner));
        assertFalse(box(activity, R.id.wifi_filter_toggle).isChecked());
        assertEquals("", text(activity, R.id.allowed_ssids_input));
        assertFalse(box(activity, R.id.transit_inhibit_toggle).isChecked());
        assertEquals(R.id.debounce_30_radio,
                ((RadioGroup) activity.findViewById(R.id.debounce_group)).getCheckedRadioButtonId());
        assertTrue(box(activity, R.id.nightly_sync_toggle).isChecked());
        assertTrue(box(activity, R.id.workstation_auto_toggle).isChecked());
        assertEquals("", text(activity, R.id.workstation_host_input));
        assertEquals("", text(activity, R.id.workstation_port_input));
        assertEquals("48 hours", selectedSpinner(activity, R.id.retention_spinner));
        assertEquals("", text(activity, R.id.pre_shared_token_input));

        assertSettingsEquals(Settings.defaults(), repository.load());
    }

    @Test
    public void changingEveryControl_isShownAgainAfterRestart() {
        // The Wi-Fi filter now stores "on" only after location has been granted. Grant it here
        // so this test still exercises the full on-snapshot rather than the safe denial path.
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION);
        Activity first = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().pause().stop().destroy().get();
        ((Spinner) first.findViewById(R.id.desk_mode_spinner)).setSelection(2);
        box(first, R.id.wifi_filter_toggle).setChecked(true);
        ((EditText) first.findViewById(R.id.allowed_ssids_input)).setText("Campus, Office");
        box(first, R.id.transit_inhibit_toggle).setChecked(false);
        ((RadioGroup) first.findViewById(R.id.debounce_group)).check(R.id.debounce_60_radio);
        box(first, R.id.nightly_sync_toggle).setChecked(false);
        box(first, R.id.workstation_auto_toggle).setChecked(false);
        ((EditText) first.findViewById(R.id.workstation_host_input)).setText("192.168.1.20");
        ((EditText) first.findViewById(R.id.workstation_port_input)).setText("8787");
        ((Spinner) first.findViewById(R.id.retention_spinner)).setSelection(2);
        ((EditText) first.findViewById(R.id.pre_shared_token_input)).setText("local-shared-secret");

        Settings saved = repository.load();
        assertEquals(DeskTriggerMode.FACE_UP_DESK, saved.deskTriggerMode());
        assertTrue(saved.wifiFilterEnabled());
        assertEquals(Arrays.asList("Campus", "Office"), saved.allowedSsids());
        assertFalse(saved.transitInhibitEnabled());
        assertEquals(DebounceWindow.SECONDS_60, saved.debounceWindow());
        assertFalse(saved.nightlySyncEnabled());
        assertFalse(saved.workstation().autoMdns());
        assertEquals("192.168.1.20", saved.workstation().host());
        assertEquals(8787, saved.workstation().port());
        assertEquals(RetentionPolicy.MANUAL_ONLY, saved.retentionPolicy());
        assertEquals("local-shared-secret", saved.preSharedToken());

        Activity afterRestart = Robolectric.buildActivity(SettingsActivity.class).create().get();
        assertEquals("Face-up desk mode", selectedSpinner(afterRestart, R.id.desk_mode_spinner));
        assertTrue(box(afterRestart, R.id.wifi_filter_toggle).isChecked());
        assertEquals("Campus, Office", text(afterRestart, R.id.allowed_ssids_input));
        assertFalse(box(afterRestart, R.id.transit_inhibit_toggle).isChecked());
        assertEquals(R.id.debounce_60_radio, ((RadioGroup) afterRestart
                .findViewById(R.id.debounce_group)).getCheckedRadioButtonId());
        assertFalse(box(afterRestart, R.id.nightly_sync_toggle).isChecked());
        assertFalse(box(afterRestart, R.id.workstation_auto_toggle).isChecked());
        assertEquals("192.168.1.20", text(afterRestart, R.id.workstation_host_input));
        assertEquals("8787", text(afterRestart, R.id.workstation_port_input));
        assertEquals("Manual only", selectedSpinner(afterRestart, R.id.retention_spinner));
        assertEquals("local-shared-secret", text(afterRestart, R.id.pre_shared_token_input));
    }

    @Test
    public void selectingEachDebounceOption_persistsThatExactWindow() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        RadioGroup group = (RadioGroup) activity.findViewById(R.id.debounce_group);

        group.check(R.id.debounce_15_radio);
        assertEquals(DebounceWindow.SECONDS_15, repository.load().debounceWindow());
        group.check(R.id.debounce_30_radio);
        assertEquals(DebounceWindow.SECONDS_30, repository.load().debounceWindow());
        group.check(R.id.debounce_60_radio);
        assertEquals(DebounceWindow.SECONDS_60, repository.load().debounceWindow());
    }

    @Test
    public void settingsScreen_requestsNoPermissionBeforeTheTransitRationaleIsConfirmed() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        assertNull("opening Settings must not request a permission",
                shadowOf(activity).getLastRequestedPermission());

        box(activity, R.id.wifi_filter_toggle).setChecked(true);
        box(activity, R.id.transit_inhibit_toggle).setChecked(false);
        // Enabling the guard opens the explanation dialog; the OS request happens only after the
        // user confirms it, so this step alone must not request a permission.
        box(activity, R.id.transit_inhibit_toggle).setChecked(true);
        box(activity, R.id.wifi_filter_toggle).setChecked(false);

        assertNull("no permission may be requested without confirming the rationale",
                shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    public void uncheckingAutoMdns_persistsManualModeBeforeAnyHostIsEntered() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        box(activity, R.id.workstation_auto_toggle).setChecked(false);

        assertFalse("manual mode is a choice even before a host is typed",
                repository.load().workstation().autoMdns());
        Activity afterRestart = Robolectric.buildActivity(SettingsActivity.class).create().get();
        assertFalse(box(afterRestart, R.id.workstation_auto_toggle).isChecked());
    }

    @Test
    public void invalidManualPort_keepsTheLastValidWorkstationAddress() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        box(activity, R.id.workstation_auto_toggle).setChecked(false);
        ((EditText) activity.findViewById(R.id.workstation_host_input)).setText("10.0.0.4");
        ((EditText) activity.findViewById(R.id.workstation_port_input)).setText("9000");

        ((EditText) activity.findViewById(R.id.workstation_port_input)).setText("not-a-port");

        assertEquals("10.0.0.4", repository.load().workstation().host());
        assertEquals(9000, repository.load().workstation().port());
    }

    @Test
    public void mainScreenSettingsButton_opensTheSettingsScreen() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS);
        Activity main = Robolectric.buildActivity(MainActivity.class).create().get();

        main.findViewById(R.id.settings_button).performClick();

        ShadowActivity shadow = shadowOf(main);
        Intent started = shadow.getNextStartedActivity();
        assertNotNull(started);
        assertEquals(SettingsActivity.class.getName(), started.getComponent().getClassName());
    }

    private static void assertSettingsEquals(Settings expected, Settings actual) {
        assertEquals(expected.deskTriggerMode(), actual.deskTriggerMode());
        assertEquals(expected.wifiFilterEnabled(), actual.wifiFilterEnabled());
        assertEquals(expected.allowedSsids(), actual.allowedSsids());
        assertEquals(expected.transitInhibitEnabled(), actual.transitInhibitEnabled());
        assertEquals(expected.debounceWindow(), actual.debounceWindow());
        assertEquals(expected.nightlySyncEnabled(), actual.nightlySyncEnabled());
        assertEquals(expected.workstation().autoMdns(), actual.workstation().autoMdns());
        assertEquals(expected.workstation().host(), actual.workstation().host());
        assertEquals(expected.workstation().port(), actual.workstation().port());
        assertEquals(expected.retentionPolicy(), actual.retentionPolicy());
        assertEquals(expected.preSharedToken(), actual.preSharedToken());
        assertEquals(expected.chunkDuration(), actual.chunkDuration());
        assertEquals(expected.wifiAutoArmOnRejoin(), actual.wifiAutoArmOnRejoin());
        assertEquals(expected.autoCheckUpdatesOnLaunch(), actual.autoCheckUpdatesOnLaunch());
    }

    @Test
    public void testTriggerButton_opensDryRunDiagnosticDialog() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().get();
        android.view.View button = activity.findViewById(R.id.test_trigger_button);
        assertEquals(android.view.View.VISIBLE, button.getVisibility());

        button.performClick();

        androidx.appcompat.app.AlertDialog dialog =
                com.audio.lifelog.testing.TestDialogs.latest();
        org.junit.Assert.assertNotNull("Test Trigger dialog should open", dialog);
        org.junit.Assert.assertTrue(dialog.isShowing());
        android.widget.TextView conditions = dialog.findViewById(R.id.trigger_test_conditions);
        org.junit.Assert.assertNotNull("Dry-run dialog must display all 6 conditions", conditions);
        String condText = conditions.getText().toString();
        for (String label : new String[] {"Wi-Fi", "Motion", "Desk", "Still", "Private", "Mic"}) {
            org.junit.Assert.assertTrue("Missing condition " + label + " in: " + condText,
                    condText.contains(label + ":"));
        }
        dialog.dismiss();
    }

    @Test
    public void spinnerDropdown_rowsShowSelectedCheckAndHideItElsewhere() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().get();
        Spinner spinner = activity.findViewById(R.id.desk_mode_spinner);
        assertTrue(spinner.getAdapter() instanceof com.audio.lifelog.ui.LifelogDropdownAdapter);
        spinner.setSelection(1);

        android.widget.SpinnerAdapter adapter = spinner.getAdapter();
        android.view.View selected = adapter.getDropDownView(1, null, spinner);
        android.view.View unselected = adapter.getDropDownView(0, null, spinner);
        android.view.View last = adapter.getDropDownView(adapter.getCount() - 1, null, spinner);

        assertEquals(android.view.View.VISIBLE,
                selected.findViewById(R.id.dropdown_selected_check).getVisibility());
        assertEquals(android.view.View.INVISIBLE,
                unselected.findViewById(R.id.dropdown_selected_check).getVisibility());
        assertTrue(selected.isActivated());
        assertFalse(unselected.isActivated());
        assertEquals(android.view.View.INVISIBLE,
                last.findViewById(R.id.dropdown_divider).getVisibility());
        assertEquals(
                activity.getString(R.string.dropdown_selected_item,
                        spinner.getItemAtPosition(1)),
                selected.getContentDescription());
    }

    @Test
    public void quietScheduleDialog_usesStyledInputsAndSelectsEveryDayByDefault() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().get();
        android.widget.Button addButton = findButtonByText(
                activity.getWindow().getDecorView(),
                activity.getString(R.string.settings_add_quiet_schedule));
        org.junit.Assert.assertNotNull("Settings must expose Add Quiet Schedule", addButton);
        addButton.performClick();

        androidx.appcompat.app.AlertDialog dialog =
                com.audio.lifelog.testing.TestDialogs.latest();
        org.junit.Assert.assertNotNull("Quiet Schedule dialog should open", dialog);
        EditText label = dialog.findViewById(R.id.quiet_label_input);
        org.junit.Assert.assertNotNull("Quiet Schedule must use the styled label input", label);
        assertEquals(android.view.View.VISIBLE, label.getVisibility());
        for (int id : new int[] {
                R.id.quiet_day_mon, R.id.quiet_day_tue, R.id.quiet_day_wed,
                R.id.quiet_day_thu, R.id.quiet_day_fri, R.id.quiet_day_sat,
                R.id.quiet_day_sun}) {
            CompoundButton day = dialog.findViewById(id);
            org.junit.Assert.assertNotNull("Missing quiet day checkbox", day);
            assertTrue("Quiet schedules default to every day", day.isChecked());
        }
        dialog.dismiss();
    }

    @Test
    public void pairingPasteFallback_usesStyledDialogInput() {
        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().get();
        Intent data = new Intent();
        data.putExtra(QrScannerActivity.EXTRA_FALLBACK_PASTE, true);
        data.putExtra(QrScannerActivity.EXTRA_FALLBACK_REASON, "Camera permission denied");
        activity.onActivityResult(9, Activity.RESULT_OK, data);

        androidx.appcompat.app.AlertDialog dialog =
                com.audio.lifelog.testing.TestDialogs.latest();
        org.junit.Assert.assertNotNull("Pairing paste fallback should open", dialog);
        EditText paste = dialog.findViewById(R.id.pairing_paste_input);
        org.junit.Assert.assertNotNull("Pairing paste must use the styled dialog input", paste);
        assertEquals(activity.getString(R.string.settings_pairing_qr_paste_hint),
                paste.getHint().toString());
        dialog.dismiss();
    }

    private static android.widget.Button findButtonByText(android.view.View root, String text) {
        if (root instanceof android.widget.Button
                && ((android.widget.Button) root).getText().toString().equals(text)) {
            return (android.widget.Button) root;
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.widget.Button found = findButtonByText(group.getChildAt(i), text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    public void materialSwitchTrackTint_distinguishesCheckedFromUnchecked() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().get();
        com.google.android.material.materialswitch.MaterialSwitch toggle =
                activity.findViewById(R.id.wifi_filter_toggle);
        android.content.res.ColorStateList trackTint = toggle.getTrackTintList();
        org.junit.Assert.assertNotNull(trackTint);
        int unchecked = trackTint.getColorForState(new int[] {}, 0);
        int checked = trackTint.getColorForState(new int[] {android.R.attr.state_checked}, 0);
        org.junit.Assert.assertNotEquals(
                "Unchecked and checked switch track colors must differ", unchecked, checked);
    }

    private static CompoundButton box(Activity activity, int id) {
        return (CompoundButton) activity.findViewById(id);
    }

    private static String text(Activity activity, int id) {
        return ((EditText) activity.findViewById(id)).getText().toString();
    }

    private static CharSequence selectedSpinner(Activity activity, int id) {
        return (CharSequence) ((Spinner) activity.findViewById(id)).getSelectedItem();
    }
}
