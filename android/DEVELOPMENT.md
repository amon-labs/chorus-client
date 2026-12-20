# Chorus Android Development Guide

This document covers toolchain specifications, dependency versions, inner-loop engineering workflows, and build metadata injection for the Android client.

---

## 1. Toolchain & Prerequisites

- **Gradle**: `9.9.4` (managed via Gradle Wrapper, supports JDK 17–26).
- **JDK**: 17–26 (CI runs on Temurin JDK 21).
- **SDK Baseline**: `compileSdk = 37.2`, `targetSdk = 36`, `minSdk = 29` (Android 10+).
- **Dependencies**: Managed centrally in `gradle/libs.versions.toml`.

---

## 2. Daily Developer Inner Loop

### Compose Previews
The fastest way to test UI components and screen layouts without deploying to a device is Android Studio's Compose Preview canvas:
- Open `app/src/main/kotlin/love/amon/chorus/ui/previews/ChorusShellPreviews.kt`.
- Preview Home, Library, Search, Mini Player, and Now Playing layouts across compact, expanded, and folded window postures.

### Code Formatting with Spotless
Before committing code, format your Kotlin files:
```sh
./bin/format
# Or equivalently:
./bin/gradle spotlessApply
```

### Running Unit Tests
Execute local host JVM tests (including Robolectric UI and database tests):
```sh
./bin/gradle :app:testDebugUnitTest
```

### Full Gatekeeper Verification
Before submitting a Pull Request, run the complete verification suite:
```sh
./bin/verify
```
This script runs:
1. `./bin/version` metadata verification.
2. Spotless code formatting check (`spotlessCheck`).
3. Local unit tests (`:app:testDebugUnitTest`).
4. Debug APK compilation (`:app:assembleDebug`).
5. Android Lint checks (`:app:lintDebug`).

### Optional Connected Device Smoke Tests
To run instrumentation tests on an attached physical device:
```sh
./bin/gradle :app:connectedDebugAndroidTest --no-daemon
```

---

## 3. Build Metadata & Release Versions

Direct IDE builds use placeholder metadata (`<major>.<minor>.0-dev`). CLI builds via `./bin/gradle` derive marketing version and commit SHA from Git history (see [CONTRIBUTING.md](../CONTRIBUTING.md)).

### Release Version Code
Development builds default to `versionCode = 1`. Release builds enforce clean Git history and require an explicit build number:
```sh
CHORUS_ANDROID_VERSION_CODE=102 ./bin/gradle :app:assembleRelease
```

---

## 4. Host Environment & Platform Notes

### Intel macOS SQLite Driver Note
When running host unit tests on Intel `x86_64` macOS machines, Robolectric tests use the Android framework SQLite driver instead of the bundled desktop native driver. This is configured via `app/src/test/resources/robolectric.properties` because the bundled SQLite JVM artifact does not package an Intel macOS native binary. ARM64 (Apple Silicon) and Linux machines run the standard bundled driver.
