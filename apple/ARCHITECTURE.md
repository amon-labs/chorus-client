# Chorus Apple Architecture

The Apple client is a SwiftUI multiplatform app for iPhone, iPad, and macOS. It currently provides a native window shell, local audio playback, account storage foundations, complete-file resource caching, and runtime observability. Remote account, catalog, Band, and Session flows are future integrations.

---

## 1. High-Level Architecture & Scope Model

The app is organized around three distinct scopes of lifetime and responsibility:

```text
┌────────────────────────────────────────────────────────────────────────┐
│                        ApplicationScope (Process)                      │
│  - BuildInfo                                                           │
│  - Playback Engine (Singleton AVAudioEngine Graph)                    │
│                                                                        │
│  ┌─────────────────────────────────┐  ┌─────────────────────────────┐  │
│  │     AccountScope (Active User)   │  │  ChorusSceneScope (Window 1) │  │
│  │  - AccountDatabase (SwiftData)   │  │  - SplitView / Tab Nav     │  │
│  │  - RenditionResourceStore        │  │  - SceneStorage State      │  │
│  │  - Async Work Cancellation       │  └─────────────────────────────┘  │
│  └─────────────────────────────────┘  ┌─────────────────────────────┐  │
│                                       │  ChorusSceneScope (Window 2) │  │
│                                       │  - Independent Navigation   │  │
│                                       └─────────────────────────────┘  │
└────────────────────────────────────────────────────────────────────────┘
```

### Scope Hierarchy
1. **`ApplicationScope`** (`Application/ApplicationScope.swift`):
   - Outlives any individual window or account session.
   - Owns the single audio `Playback` engine, global build metadata, and the active `AccountScope`.
2. **`AccountScope`** (`Application/AccountScope.swift`):
   - Represents an authenticated user identity.
   - Owns private disk persistence (`AccountDatabase`), cached audio files (`RenditionResourceStore`), and cooperative task cancellation handles.
   - **Handoff Rule**: Calling `ApplicationScope.setAccount` serializes transitions, revokes the prior scope, and joins/cancels all outstanding work before activating the new scope.
3. **`ChorusSceneScope`** (`Presentation/ChorusScene.swift`):
   - One instance per open SwiftUI window or scene (`WindowGroup`).
   - Opening, closing, resizing, or moving windows never tears down or restarts playback or account state.

---

## 2. Audio Playback & Musical Time Architecture

Low-latency, glitch-free audio playback is the core capability of Chorus.

### Audio Pipeline (`Media/Playback.swift`)
- Built on a single `AVAudioEngine` audio graph hosting an `AVAudioPlayerNode`.
- Supports both local user files (via macOS/iOS file pickers) and verified remote renditions.
- Handles audio session interruptions and route changes gracefully, preserving the playback position upon graph recovery.

### The 3-Tier Time Model (`Media/MusicalTime.swift`)
To prevent race conditions between UI animation loops and audio hardware buffers, time is split into three strictly distinct concepts:

| Time Tier | Meaning | Source |
| :--- | :--- | :--- |
| **1. Requested Position** | The target time requested by user interaction (e.g. dragging a seek bar). | UI State / User Intent |
| **2. Engine-Confirmed Position** | The exact render frame confirmed by the hardware render graph. | `AVAudioTime` sample count |
| **3. Estimated Audible Time** | Projected real-world hearing time, adjusting for output buffer latency. | `RenderAnchor` calculation |

### Timeline Epoch Invalidation
- Every seek, track change, or audio output discontinuity increments a `TimelineEpoch`.
- Asynchronous render callbacks tagged with an older epoch are immediately discarded, preventing stale audio frames from corrupting UI time displays or metronome scheduling.
- **Audio Thread Invariant**: The real-time audio render callback must **never** allocate heap memory, perform file I/O, or invoke logging frameworks.

---

## 3. Local State & Storage

### Isolated Account Storage (`Data/AccountDatabase.swift`)
- **Isolation by Hash**: Each account's data is stored in a segregated directory:
  `Application Support/Chorus/Accounts/<sha256(accountId)>/chorus.store`
- **SwiftData Container**: Opens a dedicated `ModelContainer` per account with CloudKit synchronization explicitly disabled.
- **Stable Domain Identifiers**: Core business models rely on stable domain UUIDs rather than internal SwiftData `PersistentIdentifier` instances.
- **macOS 15 Rollback Caveat**: If a transaction rolls back on macOS 15, previously fetched model objects in that context may retain edited in-memory properties. To avoid data corruption, discard the context and reload from the persisted store.

### Credentials & Preferences
- Non-sensitive user preferences (e.g., UI theme, column visibility) are stored in `UserDefaults` or SwiftUI `@SceneStorage`.
- Authentication tokens and cryptographic keys are stored securely in Apple **Keychain Services**.

---

## 4. Media Resources & Content Integrity

### Resource Management (`Resources/RenditionResourceStore.swift`)
- **Exact Rendition Identity**: Caching is keyed strictly by exact rendition tuples (`relay_source_id`, `asset_id`, `asset_version`, `rendition_profile`, `rendition_version`), where `relay_source_id` is an immutable positive safe integer (`RelaySourceID`) independent of mutable Chorus Codes.
- **Directory Addressing & Trust Pinning (`Application/DurableIdentity.swift`)**: `ChorusUserID`, `BandID`, and `RelaySourceID` enforce lossless IEEE-754 safe-integer JSON coding (`1...9_007_199_254_740_991`). Stable links resolve `/bands/<id>` and `/sources/<id>` only; `ConfirmedSourceTarget` pins `(relaySourceID, sourceRootJWKThumbprint)` after a mutable `ChorusCode` lookup.
- **Atomic Publication**: Transferred bytes are streamed into temporary storage, verified against an expected **SHA-256** checksum, and published atomically to the account cache.
- **Shared In-Flight Transfers**: If multiple callers request the same resource concurrently, they share a single network download.
- **Independent Authorization**: A local cache hit does not imply perpetual entitlement. Callers must re-validate authorization with the active account before reading cached audio.

---

## 5. Observability & Diagnostics

- **Unified Logging**: `ClientObservability` delivers ordinary logs to `love.amon.Chorus` in the Application, Playback, and Resources categories. Producers submit a typed event and its occurrence timestamp synchronously to one process-owned `AsyncStream`. A single utility-priority consumer outside MainActor formats and writes entries. The FIFO retains up to 256 pending events plus the record in the sink. Atomic admission reserves the final 32 slots for notice and error, and discards new arrivals when their capacity is exhausted. Severity guides overload retention, while routine information about scheduling and recovery remains useful for diagnosis. `ClientObservability.logStatistics` exposes independently sampled capacity, pending reservations (including producers about to yield), drops by severity, returned sink calls and thrown sink failures across the process lifetime. Unified Logging's nonthrowing write API reports no downstream filtering, loss, persistence or sink errors, so a returned call only records local completion. Delivery is best effort, with no shutdown flush and no business result depending on telemetry delivery.
- **Signposts**: `OSSignposter` emits precision intervals directly at measurement sites for critical user interactions:
  - Account activation and store initialization
  - Request-to-first-render audio latency
  - Seek latency and graph rebuild times
  - Cache hits, misses, and SHA-256 verification duration
  - Background job execution
- **Privacy Rules**: Logs must never emit authentication tokens, full media URLs, private filenames, or personal user identifiers.
- For profiling instructions using Apple Instruments, see [docs/observability.md](docs/observability.md).

---

## 6. Code Map

| Subsystem | Key Files | Responsibility |
| :--- | :--- | :--- |
| **App Root** | `ChorusApp.swift` | Composition root, MetricKit lifecycle, window declaration. |
| **Lifecycle** | `Application/ApplicationScope.swift`<br>`Application/AccountScope.swift`<br>`Application/BuildInfo.swift` | Process state, account switching, version metadata. |
| **Audio** | `Media/Playback.swift`<br>`Media/MusicalTime.swift` | `AVAudioEngine` graph, 3-tier time model, epoch invalidation. |
| **Storage** | `Data/AccountDatabase.swift` | SwiftData `ModelContainer` management and account isolation. |
| **Resources** | `Resources/RenditionResourceStore.swift` | Transfer coalescing, SHA-256 verification, atomic caching. |
| **Presentation** | `Presentation/ChorusScene.swift`<br>`Presentation/LocalPlaybackView.swift` | Multiplatform windowing, navigation split view, playback controls. |
| **Diagnostics** | `Observability/ClientObservability.swift` | Bounded ordinary log delivery, OSLog categories and OSSignposter instrumentation. |

## Communication and coordination

Apply the [shared contracts](../ARCHITECTURE.md) at the MainActor boundary.
`Application/AccountScope.swift` returns each command result directly and
exposes current activity through Observation. The former synchronous Combine
callback allowed a listener to re-enter account teardown during publication.
Each call to `activityCompletions()` now registers one
[AsyncStream](https://developer.apple.com/documentation/swift/asyncstream)
with one newest revision, no initial replay and independent termination.
Use one iterator per registration. Cancellation while awaiting ends that
interest. A revision jump means read current state, never replay operations.
Finishing can drain a buffered number. Check the active account instance and
ended state before acting, even for the same account ID. No result payload
crosses this channel. This isolates demand, but CPU work on MainActor still
delays other UI work.

`ChorusTests/ApplicationScopeTests.swift` exercises a stalled reader,
cancellation, late subscription and replacement during non-cooperative work.
`RenditionResourceStoreTests.swift` covers joining and integrity failures.
