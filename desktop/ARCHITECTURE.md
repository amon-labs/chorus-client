# Desktop architecture

## Adopted technologies

Chorus Desktop is an independently built Rust application. GPUI Kit 1.1.0 provides the component and theme foundations over GPUI 0.3.0. GStreamer and Tokio supply native media execution and asynchronous application work. SQLx with bundled SQLite is the selected local persistence technology. It is exercised in a maintained storage regression test before the first account-owned application consumer exists.

The initial package has one executable. Modules follow actual capability boundaries; crates are split only when compilation, distribution or ownership warrants one. The lockfile and pinned Rust toolchain control the dependency graph.

## Ownership and lifecycle

| Owner | Responsibility | Lifetime |
| --- | --- | --- |
| Application executable | Application identity, Tokio runtime, cancellation, task tracking, logging, GStreamer initialization | Process |
| Account session (when introduced) | Authorized account identity, account database pool and account-scoped work | Active authenticated account |
| Playback session (when introduced) | Media graph, authoritative playback position, output device and commands | Authorized playback capability |
| GPUI window and entities | Presentation, focus, navigation and window geometry | Window/entity |

The composition entry point creates one Tokio runtime; the GPUI launch callback receives a cloneable application task handle. UI state stays on GPUI's executor. Work requiring background I/O uses Tokio. Results cross back through GPUI entity updates, with weak entity references where a result could outlive a window. Native media initialization runs on a blocking worker and is application-owned.

The window uses Kit's system appearance and styled components. Shared application capabilities will be provided through typed interfaces when they have consumers. A separate compact player or detached content window may use the same playback capability and its own presentation state.

The initial single-window shell uses an explicit quit action and exits when its final window closes. Background playback will need an application-level decision about last-window closure when that capability is implemented.

Application quit cancels cooperative application tasks and waits for the tracked tasks within GPUI's native quit budget (200 ms at GPUI 0.3.0). The executable also bounds Tokio shutdown if the platform event loop returns. GStreamer plugin discovery is a blocking native operation and cannot be interrupted atomically. The application can stop waiting for it during exit. Future operations that require durable cleanup must complete an explicit shutdown flow before triggering native quit.

## Account, persistence and media boundaries

Backend owns account, Band and Session authority and the wire contract. Relay owns music-source delivery and entitlement. An account may have an independent personal Relay relationship; leaving a Band preserves valid personal entitlements. Revocation terminates account-owned tasks, closes the pool and releases unauthorized playback resources. Navigation, changes to window layout and collaboration failures must not affect unrelated personal playback.

Desktop persistence will use a single account-scoped SQLite database per authorized account identity. Account storage names must use stable opaque identifiers, separate from Apple and Android storage. Migrations run before the pool is exposed to consumers. Account switches cancel old work and await pool closure before presenting a new account scope; late results must be checked against the active account. FTS5 is available for future consumers; search schema is introduced with a real feature.

Playback will have one owner for transport, queue, media graph and output. GStreamer pipeline position and clock are authoritative. Multiple windows subscribe to typed snapshots. Seek, loop and rate changes are coordinated with that same graph; independent per-window players are prohibited. Mixing uses one pipeline/output path. The first production playback path will establish the required format and plugin inventory.

The foundation provides a native window and process-level runtime. Account sessions, databases with product schema, playback sessions, authentication, protocol clients, job queues, caching and synchronization are introduced when their first real consumer is implemented. Apalis SQLite is a viable candidate for durable jobs; the admission test does not require it in the application's dependency graph.

## Platform identity and distribution

Desktop uses the application identifier `love.amon.chorus.desktop`, distinct from Apple `love.amon.Chorus`. Packaged Desktop application identity, storage directory, credential namespace, file associations, deep-link routing and update channel will follow that distinct namespace. Backend accounts retain common product semantics. Credentials, databases and process state are client-private. External activations must be validated against the current account and applicable resource authorization.

The target matrix is macOS x64/ARM64, Windows x64 (MSVC) and Linux x64/ARM64. GitHub-hosted CI builds and runs headless checks on each native architecture. Native window rendering, accessibility, audio device changes and distribution installation require real-platform validation.

The initial artifact is a native executable with SDK-provided dynamic GStreamer libraries. Platform packages will select the needed media plugins and runtime libraries, identify license obligations from the actual binary inventory, then implement signing, installation and upgrades as appropriate to each platform.
