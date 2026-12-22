# Chorus Apple Development Guide

This document covers toolchain specifications, package dependencies, daily engineering workflows, and build metadata injection for the Apple client.

---

## 1. Toolchain & Prerequisites

- **Local Development**: Xcode 26.3+ (Swift 6.2+), macOS Sequoia 15.0+.
- **CI Pipeline**: Xcode 27.3 (27C47, Swift 6.4) on arm64 `xcode-27` runners.
- **Deployment Targets**: iOS 18.0+ and macOS 15.0+.
- **Language Mode**: Swift 6 with strict concurrency (`SWIFT_STRICT_CONCURRENCY = complete`).
- **Dependencies**: Pinned in `Chorus.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved` (with `exactVersion` requirements in `Chorus.xcodeproj/project.pbxproj`). Local persistence uses native **SwiftData**.

### Xcode 26.3 Compatibility Holds

To keep local builds working on Xcode 26.3 (Swift 6.2.4), the following SwiftPM dependencies are intentionally held below releases that raised `swift-tools-version` to `6.4` (enforced via `renovate.json`):

| Package | Pinned Version | Current `swift-tools-version` | First Incompatible Release | Required `swift-tools-version` |
| --- | --- | --- | --- | --- |
| `pointfreeco/swift-dependencies` | `1.17.0` | `6.1` | `1.17.1` | `6.4` |
| `pointfreeco/swift-clocks` | `1.1.0` | `6.0` | `1.1.1` | `6.4` |
| `pointfreeco/combine-schedulers` | `1.2.0` | `6.1` | `1.2.1` | `6.4` |
| `pointfreeco/xctest-dynamic-overlay` | `1.11.0` | `6.0` | `1.13.0` | `6.4` |

Note: `apple/swift-async-algorithms` (`1.1.7` uses `swift-tools-version: 6.2`) and `pointfreeco/swift-concurrency-extras` (`1.4.3` uses `swift-tools-version: 6.0`) remain compatible with Xcode 26.3. Lift these holds only when the minimum local Xcode baseline moves to Xcode 27+ (Swift 6.4+).

---

## 2. Daily Developer Inner Loop

### Fast Testing in Xcode
The fastest feedback loop during feature development is inside Xcode:
- Press **`Cmd+U`** to run unit tests in `ChorusTests`.
- Xcode automatically caches test builds and executes Swift Testing suites instantly.

### CLI Verification
To build and run tests from the command line:
```sh
./bin/verify
```
This compiles the macOS target (`build-for-testing`) and executes unit tests with `.xcresult` bundle reporting.

### UI Automation Tests
macOS UI tests live in `ChorusUITests/` and verify multi-window behavior and scene restoration:
```sh
./bin/test-ui
```
> **Requirements for UI Tests**:
> - UI tests require an active, unlocked macOS graphical session with accessibility/automation permissions.
> - In headless or restricted environments, set `CHORUS_UI_TEST_CAPABILITY=unsupported` to explicitly skip UI tests (exits with code 78).

---

## 3. Build Metadata & Release Archives

Direct IDE builds use placeholder metadata (`0.0.0-dev`). CLI builds via `./bin/xcodebuild` derive marketing version and commit SHA from Git history (see [CONTRIBUTING.md](../CONTRIBUTING.md)).

### Creating Release Archives
Creating an archive requires a clean working tree and an explicit build number:
```sh
CHORUS_APPLE_BUILD_NUMBER=42 ./bin/xcodebuild \
  -project Chorus.xcodeproj \
  -scheme Chorus \
  -destination 'generic/platform=iOS' \
  archive
```

---

## 4. Local Audio Playback & Diagnostics

### Testing Audio Playback Manually
1. Launch the app (`Cmd+R` in Xcode).
2. In the **Home** section, click **Open Audio File**.
3. Select any local `.wav`, `.mp3`, or `.m4a` file from your disk.
4. Verify playback, pause, seek, and shared playback across multiple windows (open via toolbar `+` or `Cmd+N` on macOS).

### Observability & Profiling
- The app uses native `OSLog` and `OSSignposter` under subsystem `love.amon.chorus`.
- For detailed profiling of playback start latency, seek behavior, and memory bounds, refer to [docs/observability.md](docs/observability.md).
