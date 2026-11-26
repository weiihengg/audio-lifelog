# Decision note — ticket 08: boot-time microphone FGS vs platform restrictions (flagged for human)

Ticket 08's spec says to re-arm on boot through the ordinary ARM path. The app targets API 34 and
the service is a `microphone`-type foreground service. Android documents a conflict with a
boot-time start of that service type. Both sources are quoted verbatim; this build does NOT invent
a workaround, add an extra permission, or claim real-device delivery. It is a HUMAN DECISION.

**Source A — `BuildPlan/Build_v0.0.3`, Implementation Decision 2, line 90 (verbatim):**

> `BootAndRestartReceiver` (`BOOT_COMPLETED`) and `LifelogForegroundService` (`START_STICKY`) read persisted `armed` state from `SharedPreferences` and re-arm + re-register sensor listeners if `armed == true` and permissions are still granted.

**Source B — Android Developers, "Restrictions on starting a foreground service from the background"
(verbatim, https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start):**

> In addition, if an app wants to launch a foreground service that needs *while-in-use* permissions (for example, body sensor, camera, microphone, or location permissions), it cannot *create* the service while the app is in the background, even if the app falls into one of the exemptions from background start restrictions.

> For this reason, if your foreground service needs a while-in-use permission, you must call `Context.startForegroundService()` or `Context.bindService()` while your app has a visible activity, unless the service falls into one of the defined exemptions.

The same page lists `ACTION_BOOT_COMPLETED` as an exemption from the general background-start
restriction, but that exemption does not lift the separate while-in-use restriction quoted above.

**Source C — Android Developers, "Behavior changes: Apps targeting Android 15 or higher"
(verbatim from the fetched page, developer.android.com/about/versions/15/behavior-changes-15):**

> There are new restrictions on `BOOT_COMPLETED` broadcast receivers launching foreground services. `BOOT_COMPLETED` receivers are _not_ allowed to launch the following types of foreground services:

> - `microphone` (this restriction has been in place for `microphone` since Android 14)

> If a `BOOT_COMPLETED` receiver tries to launch any of those types of foreground services, the system throws `ForegroundServiceStartNotAllowedException`.

**What ticket 08 does, stated explicitly rather than silently:** it implements the specified
receiver and the ordinary `ACTION_ARM` start, catches `SecurityException` /
`ForegroundServiceStartNotAllowedException` as a real REFUSED outcome, and records that refusal in
the one event store. JVM/Robolectric tests prove the wiring and the event outcomes; they do not and
cannot prove a real boot-time start on API 34+. Resolving the platform conflict on a real phone
would need a later human decision (for example a different boot-time path, an explicit user action,
or a permission/exemption the ticket forbids adding). None of those is chosen here.

No device, emulator or real reboot is claimed.

---

## Fix-loop addendum — route investigation (API 34)

The fix loop asked whether a compliant automatic route exists. It does not. Both suggested routes
were checked against AOSP android14-release enforcement code, not just the prose docs.

**Source D — AOSP `frameworks/base/services/core/java/com/android/server/am/ActiveServices.java`
(android14-release):**

> `shouldAllowFgsWhileInUsePermissionLocked()` (lines 7522–7649) grants while-in-use only for TOP
> process state, a visible activity (`mAm.mAtmInternal.isUidForeground(callingUid)`, lines 7536–7544),
> a background-activity-start privilege, system UID, activity-starter grace, a 10-second temp
> allowlist, `START_ACTIVITIES_FROM_BACKGROUND`, a two-package allowlist, or device owner.

There is no "already running an FGS" grant reason. A `dataSync` FGS boot-started on API 34 leaves
`mAllowWhileInUsePermissionInFgs == false`. A second `startForeground()` re-runs the same check with
`BackgroundStartPrivileges.NONE` (lines 2259–2269), so a type transition cannot acquire it;
`validateForegroundServiceType()` (lines 2552–2617) turns the denial into `SecurityException`.

**Source E — AOSP `core/java/android/app/ForegroundServiceTypePolicy.java` (android14-release):**

> `checkPermission()` (lines 1146–1186): `case MODE_FOREGROUND: return
> !isFgsTypeFgPermissionEnforcementEnabled() || allowWhileInUse ? PERMISSION_GRANTED :
> PERMISSION_DENIED;`

With `allowWhileInUse == false` and Android 14 enforcement on, lines 1394–1398 return
`FGS_TYPE_POLICY_CHECK_PERMISSION_DENIED_ENFORCED`.

**Route dispositions:**

1. Deferred/expedited WorkManager work: deferral lifts only the boot-broadcast-specific FGS-type
   restriction. The while-in-use restriction is independent and lasts the whole background period;
   a Worker has no visible activity. Android's "Scheduled Jobs" page states a WorkManager-created
   FGS "has to obey all the same restrictions as any other foreground service." Denied.
2. Boot-start a permitted FGS type, then transition to microphone via the ARM path: the type
   change re-checks app state with no background-start privileges and throws `SecurityException`
   (or runs the FGS with no mic access). This is a runtime break, so it was NOT implemented.
3. Other exemptions: the genuine while-in-use exemptions are a system component, app-widget or
   notification interaction, a `PendingIntent` from a different visible app, device-owner DPC,
   `VoiceInteractionService`, and `START_ACTIVITIES_FROM_BACKGROUND`. All need a user action or a
   privileged role, contradicting "on its own" or adding a permission the ticket forbids.
   Companion-device-manager and `SYSTEM_ALERT_WINDOW` are background-start exemptions only and do
   not lift the while-in-use restriction, so they cannot help either.

Conclusion: no automatic compliant route on API 34. Code unchanged; the ticket premise requires a
human decision (explicit user action, a visible activity, or a platform exemption). No device result
is claimed.
