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
