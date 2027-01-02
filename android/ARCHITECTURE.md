# Chorus Android Architecture

Architecture, domain scopes, lifecycle ownership, audio engine, and system invariants for the native Android client.

---

## 1. High-Level Architecture & Lifecycle Scopes

Chorus Android separates process, user account, playback service, and UI lifecycles to ensure audio playback and background downloads are resilient against Android Activity recreation:

```text
┌────────────────────────────────────────────────────────────────────────┐
│                        ApplicationRuntime (Process)                    │
│  - ChorusApplication (Koin DI Composition Root)                        │
│  - HttpClientFactory (Shared Network Transport Pool)                   │
│                                                                        │
│  ┌───────────────────────────────────┐  ┌────────────────────────────┐  │
│  │   AccountSession (Active User)    │  │  ChorusMediaLibraryService │  │
│  │   - AccountDatabase (Room 3)      │  │  - Media3 / ExoPlayer      │  │
│  │   - DeviceMediaCache              │  │  - PlaybackCoordinator     │  │
│  │   - ChorusDownloadService         │  │  - Audio Focus & Noisy     │  │
│  │   - Structured Coroutine Scope    │  └────────────────────────────┘  │
│  └───────────────────────────────────┘                                 │
│                                                                        │
│  ┌──────────────────────────────────────────────────────────────────┐  │
│  │               MainActivity & ChorusShellScreen (UI)              │  │
│  │  - Navigation 3 Back-Stacks (Home, Search, Library)              │  │
│  │  - WindowManager Adaptive Posture (Foldables / Tablets)          │  │
│  │  - Mini Player & Now Playing Presentations                       │  │
│  └──────────────────────────────────────────────────────────────────┘  │
└────────────────────────────────────────────────────────────────────────┘
```

### Lifecycle Boundaries
1. **Process Scope (`ApplicationRuntime`)**:
   - Manages top-level application capabilities and serializes account sign-in/sign-out transitions.
   - Activity destruction or configuration changes (screen rotation, folding) never destroy the process runtime or playback engine.
2. **Account Scope (`AccountSession`)**:
   - Bound to a confirmed `AccountId`.
   - Owns private database storage, media cache entries, and a supervised coroutine scope.
   - **Tear-Down Rule**: When an account logs out or switches, its coroutines are cancelled and joined, and Room resources are closed before the next account session opens.
3. **Playback Service Scope (`ChorusMediaLibraryService`)**:
   - Runs as a native Android foreground media service via AndroidX Media3.
   - Outlives UI components; navigating away from the app or switching screens preserves playback continuity.

---

## 2. Audio Playback, Caching & Media Resources

### Media3 Service & Playback Coordinator
- **`PlaybackCoordinator`** (`media/PlaybackCoordinator.kt`): Coordinates playlist queues, playback commands, and state queries.
- **Audio Focus**: Automatically manages Android audio focus changes and `AUDIO_BECOMING_NOISY` broadcast events (e.g., pausing when headphones are unplugged).
- **Metadata Resolution**: `PlayableMediaCatalog` resolves track metadata and injects bundled audio fixtures (`LocalAudioFixtures.kt`).

### Media Cache & Offline Storage (`media/DeviceMediaCache.kt`)
- **Two-Tier Storage**:
  1. *Temporary Cache*: LRU evictable cache for streamed audio renditions.
  2. *Offline Retention*: Physically separate, non-evicting storage for pinned offline tracks managed by `ChorusDownloadService`.
- **Exact Rendition Identity**: Media files are identified by a discriminated source namespace (`RenditionSource`: remote `Relay(RelaySourceId)`, `LocalFixture`, or `ExternalMedia3`) plus asset and rendition coordinates:
  `source_kind + source_id + asset_id + asset_version + rendition_profile + rendition_version`
  Remote Relay sources use immutable positive safe integer `RelaySourceId` values (`1..9_007_199_254_740_991`), decoupled from mutable Chorus Codes, and cache keys use the `rendition_v2_` prefix.
- **Directory Addressing & Trust Pinning (`identity/DurableIdentity.kt`)**: `ChorusUserId`, `BandId`, and `RelaySourceId` enforce lossless safe-integer JSON coding; `StableChorusLink` accepts only `/bands/<id>` and `/sources/<id>`; `ConfirmedSourceTarget` pins `(RelaySourceId, sourceRootJwkThumbprint)` across confirmation.
- **Strict Authorization**: Having cached bytes on disk does *not* grant entitlement. Every playback or download request checks `MediaResourceAuthorization` against the currently active account.

---

## 3. Musical Time Model

Musical synchronization requires distinguishing between UI frame rendering and audio engine hardware progression:

### 3-Tier Time Model (`musictime/MusicTimeTracker.kt`)
1. **Requested Position**: Target timestamp selected by user interaction (e.g. scrub bar).
2. **Engine-Confirmed Position**: Authoritative position reported by ExoPlayer/Media3.
3. **Estimated Position**: Smoothed projection for 60/120fps UI rendering using `SystemClock.elapsedRealtimeNanos()`.

### Timeline Epochs (`musictime/MusicalTimeline.kt`)
- Monotonically increasing epochs invalidate stale scheduling and position projections after track changes, seeks, or playback errors.
- **Clock Rule**: Metronome click scheduling and musical sync must strictly follow the native audio clock; Compose animation clocks or coroutine delays must never drive musical time.

---

## 4. Local State & Room Persistence

### Account-Isolated Database (`data/AccountDatabase.kt`)
- **Directory Isolation**: Each account stores its SQLite database in an isolated directory:
  `accounts/<sha256(accountId)>/chorus.db`
- **Room 3 with Bundled SQLite**: Uses AndroidX Room 3 with `BundledSQLiteDriver` for consistent SQLite behavior across diverse Android OS versions.
- **Reactive Reads**: Room `Flow` streams observable state to UI ViewModels.

### Device Preferences & Keystore
- Non-sensitive settings (e.g. selected theme mode) use Jetpack **DataStore Preferences** (`DevicePreferences.kt`).
- Sensitive cryptographic keys and authentication tokens belong in the Android **Keystore System**.

---

## 5. UI Architecture & Adaptive Posture

### Navigation 3 & Modern Compose Shell (`ui/ChorusShellScreen.kt`)
- Uses **Navigation 3** back-stacks (`love.amon.chorus.ui.navigation.ChorusRoutes`) for independent Home, Search, and Library navigation trees.
- **Shared Player Presentations**: Mini Player and Now Playing observe the same `PlaybackCoordinator` without duplicating playback state.
- **Foldable & Tablet Adaptation**: Uses `androidx.window` WindowManager APIs (`ChorusWindowPosture.kt`) to automatically adapt between compact single-pane, expanded dual-pane, and tabletop hinge postures.

---

## 6. Diagnostics, Logging & Privacy

- **Timber Logging**: Timber is used exclusively for logging. `Timber.DebugTree` is planted only in debug builds.
- **Sanitization**: `DiagnosticSanitizer` automatically strips auth tokens, query parameters, full URLs, and sensitive user data from network and playback logs.
- **Real-Time Audio Invariant**: Logging operations must never block the audio rendering pipeline or realtime threads.

---

## 7. Code Map

| Domain | Key Packages / Files | Responsibility |
| :--- | :--- | :--- |
| **Application & DI** | `ChorusApplication.kt`<br>`di/ChorusModules.kt` | Application class, Koin dependency injection graph. |
| **Runtime & Account** | `runtime/ApplicationRuntime.kt`<br>`runtime/AccountSession.kt`<br>`runtime/AccountId.kt` | Process capabilities, account lifecycle handoff. |
| **Playback & Media** | `media/PlaybackCoordinator.kt`<br>`media/ChorusMediaLibraryService.kt`<br>`media/DeviceMediaCache.kt` | Media3 ExoPlayer service, exact rendition cache. |
| **Musical Time** | `musictime/MusicTimeTracker.kt`<br>`musictime/MusicalTimeline.kt` | Audio clock tracking, epoch invalidation, tempo mapping. |
| **Database & Prefs** | `data/AccountDatabase.kt`<br>`data/DevicePreferences.kt` | Isolated Room 3 DB, DataStore preferences. |
| **UI Presentation** | `ui/ChorusShellScreen.kt`<br>`ui/navigation/`<br>`ui/destinations/`<br>`ui/player/` | Navigation 3 shell, Now Playing screen, Mini Player. |
| **Adaptive Layout** | `ui/adaptive/ChorusWindowPosture.kt` | Foldable hinge, tabletop posture, multi-window layout. |
| **Diagnostics** | `runtime/RuntimeLogger.kt`<br>`runtime/DiagnosticSanitizer.kt` | Timber integration, diagnostic data sanitization. |

## Communication and coordination

Apply the [shared contracts](../ARCHITECTURE.md) using the existing
`runtime/ApplicationRuntime.kt` and `AccountSession.kt` supervisors. Observe
the current session and its lifetime, including when an account ID recurs.
[StateFlow](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines.flow/-state-flow/)
conflates equal values. Playback, time and diagnostic snapshots tolerate
skipped emissions. The last 20 isolated failures form a bounded view.
`runtime/RuntimeLogger.kt` queues runtime, media and network log records
for one process-owned IO coroutine delivering to Timber. Producers capture
occurrence time, sanitize at most 4,096 characters of input per field, and
retain up to 64 characters of tag and 256 of message. The channel holds 256
pending records plus the in-flight write. Non-blocking admission permits
reserve 32 of those pending slots for WARN/ERROR, preserving a single FIFO
while DEBUG/INFO share up to 224 slots. All levels drop incoming records when
their capacity is exhausted. Severity guides overload admission, while ordinary
INFO decisions about recovery or scheduling can still provide valuable context.
`trySend` never waits for the sink. `TimberRuntimeLogger.snapshot()` samples
pending reservations (excluding the in-flight write), capacity, drops by
level, successful sink returns and failed writes independently of Timber.
The counters describe local admission and calls to Timber. Native filtering
(including logging disabled when no tree is planted), downstream delivery,
and downstream losses are outside these counters. A returned call does not
establish Logcat retention. Account and runtime teardown never await delivery.
Android termination can lose queued records, and Logcat owns its retention.
`ApplicationRuntimeTest.kt` checks snapshot recovery, independent task progress
and teardown with a stalled sink. `DiagnosticsFoundationTest.kt` checks
bounded severity-aware admission under stalled and concurrent producers,
counter accuracy, sanitization, occurrence time and recovery after a write fails.

`ui/navigation/ChorusRoutes.kt` uses a zero-replay SharedFlow with one extra
slot for reselection. The shell can miss hints while absent or busy. A full
buffer can reject tryEmit for everyone. Keep this local to optional UI effects.
Use a state owner or explicit command result for required outcomes.
