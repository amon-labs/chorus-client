import SwiftUI

/// A scene-level layer. Layout is independent of the navigation and controls underneath.
struct HelloLayer: View {
    let application: ApplicationScope
    let scene: UUID

    static func fits(_ size: CGSize, stacked: Bool) -> Bool {
        stacked ? size.width >= 160 && size.height >= 168 : size.width >= 232 && size.height >= 112
    }

    var body: some View {
        GeometryReader { area in
            #if os(iOS)
            let stacked = UIDevice.current.userInterfaceIdiom == .phone && area.size.height > area.size.width
            #else
            let stacked = false
            #endif
            if Self.fits(area.size, stacked: stacked) {
                HelloPresentation(application: application, scene: scene, stacked: stacked)
            } else {
                Color.clear.task {
                    // Ignore a transient proposal during initial window layout.
                    await Task.yield()
                    if !Task.isCancelled, application.hello.owner == scene { application.hello.dismiss() }
                }
            }
        }
        .ignoresSafeArea()
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

private struct HelloPresentation: View {
    let application: ApplicationScope
    let scene: UUID
    let stacked: Bool
    @Environment(\.accessibilityReduceMotion) private var reduced
    @AppStorage(EverydayHello.soundKey) private var enabled = true
    @State private var start: ContinuousClock.Instant?

    var body: some View {
        TimelineView(.animation) { _ in
            // Show the resting mark immediately while the audio route opens.
            let elapsed = (start?.duration(to: .now) ?? .zero).components
            let seconds = Double(elapsed.seconds) + Double(elapsed.attoseconds) / 1e18
            let pose = HelloPose(time: seconds, reduced: reduced)
            ZStack {
                #if os(iOS)
                Color(uiColor: .systemBackground)
                #else
                Color(nsColor: .windowBackgroundColor)
                #endif
                SoundBlob(pose: pose, stacked: stacked)
            }
            .opacity(pose.opacity)
        }
        .task {
            // Let the initial content and any queued URL delivery run first.
            await Task.yield()
            let hello = application.hello
            guard !Task.isCancelled, hello.owner == scene, !application.playback.hasActivity else { return }
            if hello.soundEnabled { await hello.sound.prepare() }
            guard !Task.isCancelled, start == nil, hello.owner == scene,
                  !application.playback.hasActivity else { return }
            start = .now
            if hello.soundEnabled { hello.sound.play() }
        }
        .task {
            // Bound the motion start even when the audio route is slow to open.
            try? await Task.sleep(for: .milliseconds(350))
            if !Task.isCancelled, start == nil, application.hello.owner == scene,
               !application.playback.hasActivity { start = .now }
        }
        .task(id: start) {
            guard let start else { return }
            try? await Task.sleep(until: start + .seconds(HelloPose.duration), clock: .continuous)
            if !Task.isCancelled { finish() }
        }
        .onDisappear { finish() }
        .onChange(of: enabled) { _, enabled in
            if !enabled { application.hello.sound.stop() }
        }
    }

    private func finish() {
        if application.hello.owner == scene { application.hello.dismiss() }
    }
}
