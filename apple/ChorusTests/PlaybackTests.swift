import AVFoundation
import Foundation
import Testing
@testable import Chorus

@MainActor
struct PlaybackTests {
    @Test func `A WAV file uses its native duration and seek invalidates the render epoch`() async throws {
        let url = URL.temporaryDirectory.appending(path: UUID().uuidString + ".wav")
        defer { try? FileManager.default.removeItem(at: url) }
        let format = try #require(AVAudioFormat(standardFormatWithSampleRate: 48_000, channels: 1))
        let buffer = try #require(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 48_000))
        buffer.frameLength = 48_000
        do {
            let file = try AVAudioFile(forWriting: url, settings: format.settings)
            try file.write(from: buffer)
        }

        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let store = RenditionResourceStore(accountDirectory: directory.url) { _ in
            RenditionResourceStore.Download(temporaryFile: url, statusCode: 200, isHTTP: true)
        }
        let identity = RenditionIdentity(
            relaySourceID: try RelaySourceID(7001), assetID: "audio", assetVersion: "1",
            renditionProfile: "original", renditionVersion: "1"
        )
        let rendition = try await store.fileURL(
            for: identity, expectedDigest: SHA256Digest(data: Data(contentsOf: url))
        ) {
            URLRequest(url: URL(string: "https://relay.invalid/audio")!)
        }
        #expect(rendition.pathExtension == "media")

        let playback = Playback()
        defer { playback.stop() }
        try playback.load(rendition)
        #expect(playback.state == .ready)
        #expect(playback.duration == 1)
        #expect(playback.renderAnchor() == nil)
        let initialEpoch = playback.epoch
        playback.seek(to: 0.5)
        #expect(playback.epoch != initialEpoch)
        #expect(playback.requestedPosition == 0.5)
        #expect(playback.renderAnchor() == nil)
        let pending = playback.beginPlayIntent()
        let beforeReset = playback.epoch
        playback.outputChanged()
        #expect(playback.epoch != beforeReset)
        #expect(playback.position == 0.5)
        #expect(playback.isCurrentPlayIntent(pending))
        playback.pause()
        #expect(!playback.isCurrentPlayIntent(pending))
        let replaced = playback.beginPlayIntent()
        let replacement = playback.beginPlayIntent()
        #expect(!playback.isCurrentPlayIntent(replaced))
        #expect(playback.isCurrentPlayIntent(replacement))
        playback.seek(to: 2)
        #expect(playback.state == .finished)
        #expect(playback.requestedPosition == 1)
        playback.outputChanged()
        #expect(playback.state == .finished)
        #expect(playback.position == 1)
        playback.stop()
        #expect(!playback.isCurrentPlayIntent(replacement))
        await store.close()
    }

    @Test func `Recovery prefers the last rendered frame and stays within the file`() {
        #expect(Playback.recoveryFrame(renderedPosition: 0.625, scheduledFrame: 12_000,
                                      sampleRate: 48_000, length: 48_000) == 30_000)
        #expect(Playback.recoveryFrame(renderedPosition: nil, scheduledFrame: 12_000,
                                      sampleRate: 48_000, length: 48_000) == 12_000)
        #expect(Playback.recoveryFrame(renderedPosition: 1.1, scheduledFrame: 12_000,
                                      sampleRate: 48_000, length: 48_000) == 48_000)
    }
}
