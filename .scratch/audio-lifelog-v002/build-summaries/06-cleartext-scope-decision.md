# Decision note — cleartext scope for the local sync transport

Ticket 06 fix loop, criterion 3. Both the QA instruction and the platform limitation are quoted
verbatim below; the choice is explicit and the broader-than-ideal part is flagged for a human.

**QA report `06-qa.md`, Engineer Note 1 ("What correct behaviour looks like"), verbatim:**

> either serve the receiver over HTTPS, or opt in to cleartext for the local workstation only — a scoped `app/src/main/res/xml/network_security_config.xml` (`<base-config cleartextTrafficPermitted=\"false\"/>` plus a `<domain-config cleartextTrafficPermitted=\"true\">` for the configured host/range, or localhost) referenced from `<application android:networkSecurityConfig=...>` — never a blanket `usesCleartextTraffic=\"true\"`. Add a JVM assertion that the merged manifest permits the scheme the transport actually uses, so this class of omission is caught without a device.

**QA report `06-qa.md`, headline finding, verbatim:**

> the production transport posts to plain `http://`, the built APK declares neither `android:usesCleartextTraffic` nor a `networkSecurityConfig`, and the app targets SDK 34. Android denies cleartext HTTP by default for apps targeting API 28+, so the real upload path can never transmit on a device or emulator.

**Fix brief for this run, verbatim:**

> Add the narrowest workable Android configuration (prefer a scoped network-security config that permits cleartext only for local/private destinations; if the platform cannot scope it to an IP range, use the least-broad option and document exactly why). Do not switch to a cloud endpoint or add an SDK.

**Android "Network security configuration" documentation, verbatim:**

> Starting with Android 9 (API level 28), cleartext support is disabled by default.

## Choice and scope

- `app/src/main/res/xml/network_security_config.xml` with a single
  `<base-config cleartextTrafficPermitted="true" />`, referenced from the application in
  `AndroidManifest.xml` as `@xml/network_security_config`. No `usesCleartextTraffic` attribute is
  added. This is the explicit, inspectable network-security-config switch (the modern form of the
  opt-in) rather than the deprecated manifest boolean.
- The platform permit is app-wide **because that is the narrowest scope Android can express for a
  user-configured destination**. `<domain>` is a literal string with right-anchored
  `includeSubdomains` matching; there is no CIDR, prefix or range syntax, and `includeSubdomains`
  cannot cover an IP range. The manual host/port override may be any LAN address, so a
  `<domain-config>` cannot cover it.
- The effective scope is enforced in code: `LocalHostPolicy.isLocalDestination` accepts RFC1918,
  link-local, loopback and IPv6 unique-local **literals** plus `localhost` and `*.local` mDNS
  names, performs no DNS lookup, and rejects everything else. `HttpSyncTransport.upload` calls it
  before reading files or opening a connection, so a public host is refused before a request is
  attempted; IPv6 literals are bracketed in the URL authority so every admitted host is addressable.
  The token/checksum headers and the verified-response gate are untouched.

## Rejected alternatives

1. **`<base-config cleartextTrafficPermitted="false"/>` plus a `<domain-config ...>"true">` for the
   configured host/range.** Cannot be made to work: the host is user-configured and may be any
   LAN IP; Android has no range syntax and `includeSubdomains` matches DNS suffixes only.
   Enumerating one literal would fail on the next DHCP/mDNS address and break the "real device can
   send" requirement.
2. **`localhost`-only `domain-config`.** Reaches only the device itself, never the workstation on
   the LAN; fails outcome 1.
3. **`android:usesCleartextTraffic="true"` on `<application>`.** QA explicitly ruled it out, it is
   the deprecated form, and it leaves no resource to inspect. The chosen config is the same
   cleartext permit but explicit and testable.
4. **HTTPS receiver / cloud endpoint / new SDK.** Out of ticket scope: requires workstation TLS
   provisioning or a dependency, and the v0.0.2 hard gates forbid a cloud account, telemetry and
   proprietary SDKs. No URL scheme or dependency was changed.

## Flagged for a human

A broader platform exemption than ideal was **unavoidable**. With `base-config` cleartext
permitted, any code path in this app or a bundled dependency could speak cleartext to any host;
`LocalHostPolicy` protects only `HttpSyncTransport`, and an APK auditor cannot see that limit from
the manifest alone. Acceptable for this ticket because the only HTTP client is the local upload
and no third-party network dependency exists. A human ruling is needed on whether a later ticket
should terminate TLS at the receiver (which would remove the exemption entirely) or move the
upload out of process. The JVM test `ManifestCleartextTest` pins the exact configured breadth so a
future widening is caught without a device.

## What remains device-only

Nothing in this fix observed a phone, router, socket or live receiver. The manifest/config test
proves the built configuration, and the transport tests prove the guard and the header contract
through a fake connection; they do **not** prove that a real `HttpURLConnection` on a real device
now sends bytes. That end-to-end check remains device-only.
