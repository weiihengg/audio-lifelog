# Audio Lifelog v0.0.1

Android scaffold for ticket AUD-001-01: permissions, microphone foreground service,
persistent low-priority notification, and a one-time battery-optimization prompt.
Sensor fusion, the debounce state machine, audio capture, haptics and the audit
dashboard belong to later tickets.

## Build

Requires JDK 17, Android SDK platform 34 and build-tools 34.0.0. Point
`local.properties` at the SDK (`sdk.dir=/path/to/Android/Sdk`).

On this aarch64 host AGP's AAPT2 is an x86_64 binary running under qemu-user, so
an amd64 sysroot must be supplied:

```
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
export QEMU_LD_PREFIX="$HOME/.local/share/aapt2-amd64-sysroot"
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

Without `QEMU_LD_PREFIX` resource processing fails with
`qemu-x86_64: Could not open '/lib64/ld-linux-x86-64.so.2'`.
