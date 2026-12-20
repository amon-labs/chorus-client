# Chorus Android

The native Android client for Chorus.

Chorus Android is built with modern Kotlin, Jetpack Compose, Material 3 Expressive, and AndroidX Media3. It provides an adaptive multi-pane player shell (with support for foldables and tablets), low-latency audio playback, isolated Room persistence, and offline media caching.

---

## Quick Start

### In Android Studio (Recommended for Daily Development)
1. Open the **`android/`** folder directly in Android Studio (Ladybug or newer).
2. Wait for Gradle sync to complete.
3. **Explore Compose Previews**: Open `love.amon.chorus.ui.previews.ChorusShellPreviews` to interact with the UI shell directly in the Studio Preview canvas.
4. **Run the App**: Select the `app` configuration and launch on a physical device or emulator running Android 10+ (API 29+).

> **Tip**: Direct IDE builds use development version placeholder metadata (`<major>.<minor>.0-dev`). You do not need to use special CLI wrappers for daily coding and interactive previewing.

---

## Command-Line Verification & Tooling

### Prerequisites
- **JDK**: 17–26 (CI runs on Temurin JDK 21).
- **Android SDK**: Platform `android-37.2` and Build-Tools `36.0.0`.
- **Python 3**: Used by `./bin/version` for Git revision counting.
- Set `ANDROID_HOME` or `ANDROID_SDK_ROOT` if your SDK is outside standard directories.

### Daily Commands
Run from the `android/` directory:

```sh
# Format Kotlin source code with Spotless / ktlint
./bin/format

# Run full verification (Spotless + Unit Tests + Lint + Debug APK)
./bin/verify

# Run Gradle commands with automatic version metadata injection
./bin/gradle testDebugUnitTest
```

---

## Documentation Navigation

- **[DEVELOPMENT.md](DEVELOPMENT.md)** — Detailed toolchain specifications, locked dependency version matrix, inner-loop commands, version code injection, and platform notes.
- **[ARCHITECTURE.md](ARCHITECTURE.md)** — Runtime and account lifecycle (`ApplicationRuntime`, `AccountSession`), Media3 service design, musical time model, and Room database isolation.
- **`gradle/libs.versions.toml`** — Centralized Gradle Version Catalog for dependencies and plugins.
