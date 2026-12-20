# Chorus Client

Chorus is a player-first rehearsal platform for bands.

Independent native clients for Apple and Android, with a separate desktop client planned. The current projects provide local playback and application foundations; remote music and rehearsal collaboration are under development.

---

## Platform Projects

| Platform | Technologies | Target Systems | Guide |
| :--- | :--- | :--- | :--- |
| **Apple** (`apple/`) | Swift 6, SwiftUI Multiplatform, AVAudioEngine, SwiftData | iOS 18+, iPadOS 18+, macOS 15+ | [Apple Guide](apple/README.md) |
| **Android** (`android/`) | Kotlin, Jetpack Compose, Media3 / ExoPlayer, Room 3, Koin | Android 10+ (API 29–36/37) | [Android Guide](android/README.md) |
| **Desktop** (`desktop/`) | Planned Windows, Linux and macOS client (macOS currently supported by `apple/`) | Windows, Linux, macOS | [Desktop Scope](desktop/README.md) |

---

See the [product backlog](https://github.com/amon-labs/chorus-client/issues) for upcoming features and desktop technology evaluation.

## Quick Start

### Apple Client
```sh
# 1. Open in Xcode
open apple/Chorus.xcodeproj
# Select the "Chorus" scheme and press Cmd+R (or Cmd+U for tests)

# 2. Command-Line Verification (Requires Xcode and Python 3)
cd apple
./bin/verify
```
*See [apple/README.md](apple/README.md) and [apple/DEVELOPMENT.md](apple/DEVELOPMENT.md) for full setup instructions.*

### Android Client
```sh
# 1. Open in Android Studio
# Open the android/ directory directly

# 2. Command-Line Verification (Requires JDK 17–26 and Android SDK 37.2)
cd android
./bin/verify
```
*See [android/README.md](android/README.md) and [android/DEVELOPMENT.md](android/DEVELOPMENT.md) for full setup instructions.*

---

## Repository Structure

```text
chorus-client/
├── apple/                   # Native Apple client (SwiftUI, Xcode project)
│   ├── Chorus/              # Application, presentation, media, and data
│   ├── ChorusTests/         # Swift Testing unit suite
│   ├── ChorusUITests/       # XCTest multi-window and UI automation
│   └── bin/                 # Native verification and build helpers
├── android/                 # Native Android client (Gradle, Compose)
│   ├── app/src/main/        # UI shell, navigation, Media3 service, Room DB
│   ├── app/src/test/        # Robolectric and JUnit unit test suite
│   └── bin/                 # Native Gradle verification and format wrappers
├── desktop/                 # Independent macOS, Windows and Linux client (planned)
├── CONTRIBUTING.md          # Human contributor guide, workflow, and version rules
└── AGENTS.md                # Machine-facing agent architecture invariants
```

For contribution guidelines and release versioning rules, please consult [CONTRIBUTING.md](CONTRIBUTING.md).

---

## License

Source code is licensed under the [Apache License, Version 2.0](LICENSE). Brand assets, trademarks, and official hosted service permissions are separate; see [NOTICE](NOTICE).
