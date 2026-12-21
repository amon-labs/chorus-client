# Contributing to Chorus Client

Thank you for contributing to Chorus! Chorus is a player-first rehearsal platform for bands, built with independent, high-performance native clients.

This guide outlines our development workflow, engineering expectations, and versioning conventions.

---

## 1. Getting Started & Inner Development Loop

Each platform maintains its own development guide:
- **Apple Developers**: See [apple/DEVELOPMENT.md](apple/DEVELOPMENT.md).
- **Android Developers**: See [android/DEVELOPMENT.md](android/DEVELOPMENT.md).
- **Desktop Developers**: See [desktop/DEVELOPMENT.md](desktop/DEVELOPMENT.md).

### The Fast Loop vs. Full Verification

We value rapid developer feedback. You don't need to run full end-to-end verification for every minor code edit:

| Stage | Apple Command / Action | Android Command / Action | Desktop Command / Action | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| **Day-to-day editing** | Press `Cmd+U` in Xcode | Run tests in Android Studio | `cd desktop && cargo test --locked` | Instant feedback on current unit test target |
| **Formatting** | Native Xcode formatting | `./android/bin/format` | `cd desktop && cargo fmt` | Native source formatting |
| **Pre-PR gate** | `./apple/bin/verify` | `./android/bin/verify` | `./desktop/bin/verify` | Full native build, unit tests, and lint verification |

---

## 2. Versioning & Commit Count

Chorus Client uses a deterministic, commit-derived versioning scheme:

```text
<major>.<minor>.<patch>
```

- **Major (`major`)**: Decided exclusively by the project maintainers.
- **Minor (`minor`)**: Maintained in `apple/version.json`, `android/version.json` and the package version and milestone in `desktop/Cargo.toml`.
  - Bump `minor` when introducing a new user capability, major protocol integration, or architectural evolution.
  - Keep `minor` unchanged for bug fixes, test improvements, refactoring, and documentation updates.
  - Note: Minor version numbers are unbounded positive integers (`0.9 → 0.10 → 0.11 ...`).
- **Patch (`patch`)**: Automatically computed as the total count of reachable commits in the Git history (`git rev-list --count HEAD`).
  - You never edit the patch number manually.
  - A dirty working tree automatically appends `-dev` to local builds.

### Versioned CLI Builds vs. Direct IDE Builds

- Running `./apple/bin/xcodebuild`, `./android/bin/gradle` or `./desktop/bin/cargo` automatically resolves and injects the Git commit count and commit SHA into the build artifacts.
- Direct IDE or native toolchain builds use neutral fallback metadata (`0.0.0-dev` on Apple, `<major>.<minor>.0-dev` on Android and Desktop, commit `unknown`) so you can develop rapidly without being blocked by Git metadata resolution.

---

## 3. Pull Request Checklist

Before opening or requesting a review on a Pull Request:

1. **Focused Scope**: Keep changes focused on a single platform or specific cross-cutting concern.
2. **Format Cleanliness**: Run `./android/bin/format` when editing Android code.
3. **Tests Pass**: Run `./apple/bin/verify` if touching Apple, `./android/bin/verify` if touching Android, or `./desktop/bin/verify` if touching Desktop.
4. **No Private Secrets**: Ensure credentials, private test paths, or machine-specific tokens are kept in `.local/` (which is git-ignored) and never committed.
5. **Locked Dependencies**: Pinned dependencies live in `apple/Chorus.xcodeproj/.../Package.resolved`, `android/gradle/libs.versions.toml` and `desktop/Cargo.lock`. Check with maintainers before adding new dependencies.
