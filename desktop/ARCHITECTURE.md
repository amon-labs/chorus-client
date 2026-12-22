# Desktop architecture

## Adopted technologies

Chorus Desktop is an independently built Rust application. GPUI Kit 1.1.0 provides the component and theme foundations over GPUI 0.3.0. GStreamer and Tokio supply native media execution and asynchronous application work. SQLx with bundled SQLite is the selected local persistence technology. It is exercised in a maintained storage regression test before the first account-owned application consumer exists.

The initial package provides both a library and an executable target. Modules follow actual capability boundaries. Crates split when compilation, distribution or ownership demonstrates the need. The lockfile and pinned Rust toolchain control the dependency graph.

## Ownership and lifecycle

| Owner | Responsibility | Lifetime |
| --- | --- | --- |
| Application executable | Application identity, Tokio runtime, cancellation, task tracking, logging, GStreamer initialization | Process |
| Account session (when introduced) | Authorized account identity, account database pool and account-scoped work | Active authenticated account |
| Playback session (when introduced) | Media graph, authoritative playback position, output device and commands | Authorized playback capability |
| GPUI window and entities | Presentation, focus, navigation and window geometry | Window/entity |

The composition entry point creates one Tokio runtime. The GPUI launch callback receives a cloneable application task handle. Presentation state stays on GPUI's executor while background I/O runs on Tokio. Results cross back through GPUI entity updates with weak entity references when a result could outlive a window. Native media initialization runs on a blocking worker and is application-owned.

The window uses Kit's system appearance and styled components. Shared application capabilities will be provided through typed interfaces when they have consumers. A separate compact player or detached content window may use the same playback capability and its own presentation state.

The initial single-window shell uses an explicit quit action and exits when its final window closes. Background playback will use an application-level decision about last-window closure once that capability arrives.

Shutdown proceeds in two coordinated stages. On application quit, GPUI gives registered observers up to 200 ms to perform cleanup. The runtime closes admission and the tracker, then signals cancellation, initiating cooperative task drainage. Once the platform event loop terminates, the process runtime waits up to one second for tracked tasks to complete, logs the outcome, and shuts down the Tokio threadpool. GStreamer plugin discovery runs on a blocking thread pool and cooperative tasks observe cancellation. Operations requiring durable cleanup must complete an explicit shutdown flow before triggering application quit.

## Communication and coordination baseline

Apply the [shared contracts](../ARCHITECTURE.md) through `src/runtime.rs`.
ApplicationTasks manages task admission and cancellation without exposing the
underlying Tokio Runtime or Handle. Give each independent interest a
[child token](https://docs.rs/tokio-util/latest/tokio_util/sync/struct.CancellationToken.html#method.child_token).
Cloning a child shares its cancellation domain. One short mutex serializes
ordinary and once-only media registration with closure by GPUI quit or runtime
shutdown. Work registered first is tracked. Closure rejects every later
registration, even before cancellation reaches children. Both exit paths
release the mutex before closing the tracker, cancelling or waiting. Blocking plugin
discovery may outlive its waiter. ApplicationRuntime owns process-level
blocking and graceful shutdown.
`tests/runtime.rs` checks sibling isolation, shutdown propagation, task
admission boundaries, and shutdown timeout.

No domain channels are installed. When a consumer arrives, consider Tokio
watch for snapshots (release the borrow before awaiting), bounded mpsc for
work and oneshot for replies. A broadcast receiver reporting Lagged must
refresh required state or discard expired hints. Keep GPUI updates on the
owning executor and revalidate window identity on return.


## Observability and diagnostics

`src/diagnostics.rs` keeps `EnvFilter` and formats the timestamp, span context
and fields on the emitting thread. Use small public fields such as build version
and native error codes. Avoid arbitrary error text and expensive Debug values.
The 4 KiB limit applies after formatting, so it bounds retained records but
cannot bound a third-party formatter's execution time or temporary allocation.

[tracing-appender](https://docs.rs/tracing-appender/latest/tracing_appender/non_blocking/)
batches stdout writes on its worker. EnvFilter suppresses disabled events
before formatting. Its rules alone cannot protect a shared queue during a
burst. MakeWriter reads tracing metadata and reserves a slot atomically
before submission. TRACE through INFO stop at 224 pending, WARN and ERROR
at 256. One FIFO preserves order and avoids competing stdout workers.

The executable owns `Diagnostics`. Its `snapshot()` includes pending
reservations up to dequeue, excluding the in-flight write. Oversized lines
are a subset of drops by level. The appender exposes only aggregate internal
loss, tracked separately. A disconnected worker can leave outstanding
reservations until exit. Write returns, write errors and flush errors are
observable. Filtering and downstream retention are uncounted. After runtime shutdown
the executable allows 250 ms for the worker guard, including its own timeout
diagnostic, then exits even if stdout remains blocked.

## Account, persistence and media boundaries

Backend owns account, Band and Session authority and the wire contract. Relay owns music-source delivery and entitlement. An account may have an independent personal Relay relationship. Leaving a Band preserves valid personal entitlements. Revocation terminates account-owned tasks, closes the pool, and releases unauthorized playback resources. Navigation, window adjustments, and collaboration failures leave unrelated personal playback intact.

Desktop persistence uses an account-scoped SQLite database per authorized account identity. Account storage names use stable opaque identifiers separate from Apple and Android storage. Migrations execute before exposing the pool to consumers. Account switches cancel old work and await pool closure before presenting a new account scope. FTS5 remains available for full-text queries when search schemas arrive.

Playback maintains a single authoritative owner for transport, queue, media graph, and audio output. GStreamer pipeline position and clock govern timing. Multiple windows subscribe to typed snapshots. Seek, loop, and rate adjustments coordinate through that shared graph. Mixing uses one pipeline and output path.

Apalis SQLite remains an evaluation candidate for durable background queues.

## Platform identity and distribution

Desktop uses the application identifier `love.amon.chorus.desktop`, distinct from Apple `love.amon.Chorus`. Packaged Desktop application identity, storage directory, credential namespace, file associations, deep-link routing and update channel will follow that distinct namespace. Backend accounts retain common product semantics. Credentials, databases and process state are client-private. External activations must be validated against the current account and applicable resource authorization.

The target matrix spans macOS x64 and ARM64, Windows MSVC x64, and Linux x64 and ARM64. GitHub-hosted CI builds and executes headless verification on each native target.

The initial artifact is a native executable with SDK-provided dynamic GStreamer libraries. Platform packages will select the needed media plugins and runtime libraries, identify license obligations from the actual binary inventory, then implement signing, installation and upgrades as appropriate to each platform.

## Foundation merge boundaries

The pull request covers the engineering foundation and technology admission. Merge requirements include the following deliverables.

- Runnable native window with system appearance observation and clean exit.
- Process-level Tokio runtime with task tracking, cooperative cancellation, and bounded shutdown.
- GStreamer media initialization and native audio mixing and clock verification.
- Bundled SQLite migrations, FTS5 availability, and account database isolation.
- Passing build, Clippy, and headless tests across all five target platforms in continuous integration.

Real-world platform concerns remain feature-specific and release-phase validation. These include physical audio device hotplugging, VoiceOver accessibility automation, signed installer packages, and live remote federation services.
