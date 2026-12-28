import SwiftUI

struct HelloPresentation: View {
    let application: ApplicationScope
    let scene: UUID
    @Environment(\.accessibilityReduceMotion) private var reduced
    @AppStorage(EverydayHello.soundKey) private var enabled = true
    @State private var start: ContinuousClock.Instant?

    var body: some View {
        ZStack {
            if let start {
                TimelineView(.animation) { _ in
                    let elapsed = start.duration(to: .now).components
                    let seconds = Double(elapsed.seconds) + Double(elapsed.attoseconds) / 1e18
                    SoundBlob(pose: HelloPose(time: seconds, reduced: reduced))
                }
            }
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
            // Bound the visual start even when the audio route is slow to open.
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
