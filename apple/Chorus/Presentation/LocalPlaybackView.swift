import Foundation
import SwiftUI
import UniformTypeIdentifiers

struct LocalPlaybackView: View {
    @Environment(ApplicationScope.self) private var application
    let playback: Playback
    @State private var importing = false
    @State private var failed = false

    var body: some View {
        VStack(spacing: 16) {
            Button("Open Audio File", systemImage: "folder") {
                application.hello.dismiss()
                importing = true
            }
            if playback.state != .empty {
                Text(playback.title).font(.headline)
                Text(Duration.seconds(playback.position).formatted(.time(pattern: .minuteSecond)))
                    .monospacedDigit()
                HStack {
                    Button("Back 10 Seconds", systemImage: "gobackward.10") { seek(-10) }
                    Button(playback.state == .playing ? "Pause" : "Play",
                           systemImage: playback.state == .playing ? "pause.fill" : "play.fill") {
                        if playback.state == .playing { playback.pause() } else { attempt { try playback.play() } }
                    }
                    Button("Forward 10 Seconds", systemImage: "goforward.10") { seek(10) }
                }
                .labelStyle(.iconOnly)
            }
        }
        .padding()
        .fileImporter(isPresented: $importing, allowedContentTypes: [.audio]) { result in
            attempt { try playback.load(result.get())
                try playback.play() }
        }
        .alert("Audio couldn’t be opened or played", isPresented: $failed) {
            Button("OK", role: .cancel) {}
        }
    }

    private func seek(_ offset: TimeInterval) {
        playback.seek(to: playback.position + offset)
    }

    private func attempt(_ operation: () throws -> Void) {
        do { try operation() } catch { failed = true }
    }
}
