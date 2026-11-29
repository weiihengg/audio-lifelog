# Ticket 01 — pre-agreed test seams

The ticket itself fixes the testing boundary: "No device/emulator: JVM/Robolectric through
public interfaces, labelled honestly." The four seams below are the only ones under test.
They are the existing public seams of the settings module; no private method, no preference
key and no internal collaborator is asserted directly.

1. Settings value object (pure JVM, `SettingsTest`): `Settings.defaults()`, `Settings.Builder`,
   and the new enum's public value/fallback API. Catches wrong defaults and cross-field
   builder mutation; misses persistence and rendering.
2. Persistence seam (Robolectric, `SharedPreferencesSettingsRepositoryTest` and new tests):
   `SettingsRepository.load()` / `save()` observed through two repository instances over the
   same app-private preferences. Catches lost or stale fields across a process restart;
   misses widget state.
3. Screen seam (Robolectric, `SettingsActivityTest` and new tests): real widgets in the real
   `SettingsActivity` driven via public widget APIs, with the resulting record read back
   through seam 2. Permission requests are observed through `ShadowActivity` only. Catches
   wrong visible defaults, failed commits and permission requests from disabled features;
   Robolectric does not rasterize pixels or show OS dialogs — these are framework
   observations, NOT device evidence.
4. Domain read seam (Robolectric, `SettingsDomainWiringTest`): `LifelogForegroundService`
   read from the one repository into `domainSettings()` after save. Catches a second copy of
   a setting that the app's single owner cannot see; misses consumption behaviour, which is
   owned by tickets 04, 11 and 15 and is explicitly out of scope here.

Not tested here (correctly out of scope): chunk rotation, Wi-Fi rejoin arming and update
check/install behaviour. No consuming behaviour is implemented in this ticket.

No device, emulator or physical permission dialog is claimed. Robolectric's
`@ConscryptMode(OFF)` and the global MediaRecorder shadow remain host-only shims documented
in the project README.
