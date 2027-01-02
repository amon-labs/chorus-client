# Chorus Apple

The native SwiftUI client for iPhone, iPad, and macOS.

Chorus Apple is built with modern Swift 6, strict concurrency, and pure SwiftUI multiplatform windowing. It provides native audio engine playback (`AVAudioEngine`), isolated per-account storage (`SwiftData`), verified complete-file media caching, and comprehensive runtime diagnostics.

---

## Quick Start

### In Xcode (Recommended for Daily Development)
1. Open `apple/Chorus.xcodeproj` in Xcode (Xcode 26.3+ with Swift 6 support).
2. Select the shared **`Chorus`** scheme.
3. Choose your run destination (e.g. **My Mac** or any iOS 18+ Simulator / Device).
4. Press **`Cmd+R`** to run the app, or **`Cmd+U`** to run unit tests.

> **Tip**: Direct Xcode builds use a neutral development version placeholder (`0.0.0-dev`). You do not need to run special CLI scripts for daily development and UI iteration.

---

## Command-Line Verification & CI

### Prerequisites
- **Xcode**: Supporting Swift 6 language mode and iOS 18 / macOS 15 deployment targets.
- **Python 3**: For version resolution and build metadata injection.

### Run Verification
From the `apple/` directory:

```sh
# Run standard verification (build + macOS unit tests)
./bin/verify
```

For UI automation tests on macOS, run `./bin/test-ui` within an active, unlocked GUI user session.

---

## Documentation Navigation

- **[DEVELOPMENT.md](DEVELOPMENT.md)** — Detailed toolchain specs, locked Swift package matrix, inner-loop workflows, version metadata injection, and troubleshooting.
- **[ARCHITECTURE.md](ARCHITECTURE.md)** — Core components (`ApplicationScope`, `AccountScope`, `Playback`), the 3-tier audio time model, and system invariants.
- **[docs/observability.md](docs/observability.md)** — Profiling playback latency, signposts, and resource operations with Instruments.

See [Everyday Hello](docs/everyday-hello.md) for the native greeting preview and sound source.

See [First Hello](docs/first-hello.md) for Apple sign-in setup and verification.
