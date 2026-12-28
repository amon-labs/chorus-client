import AVFoundation
#if os(macOS)
import CoreAudio
#endif

/// Never touch the music engine or deactivate the shared audio session.
@MainActor
final class GreetingSound {
    private var player: AVAudioPlayer?

    static var otherAudioPlaying: Bool {
        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        return session.isOtherAudioPlaying || session.secondaryAudioShouldBeSilencedHint
        #else
        return false
        #endif
    }

    func prepare() async {
        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        guard !Self.otherAudioPlaying,
              (try? session.setCategory(.ambient)) != nil else { return }
        #endif
        let prepared = await Self.makePlayer()
        guard !Task.isCancelled else { return }
        player = prepared
    }

    @concurrent private static func makePlayer() async -> sending AVAudioPlayer? {
        #if os(macOS)
        guard outputIsIdle else { return nil }
        #endif
        guard let url = Bundle.main.url(forResource: "Gather", withExtension: "wav"),
              let player = try? AVAudioPlayer(contentsOf: url),
              player.prepareToPlay() else { return nil }
        return player
    }

    #if os(macOS)
    // An unknown or busy default device gets a visual-only greeting.
    private nonisolated static var outputIsIdle: Bool {
        func read(_ object: AudioObjectID, _ selector: AudioObjectPropertySelector) -> UInt32? {
            var address = AudioObjectPropertyAddress(
                mSelector: selector, mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            var value: UInt32 = 0
            var size = UInt32(MemoryLayout.size(ofValue: value))
            let result = AudioObjectGetPropertyData(object, &address, 0, nil, &size, &value)
            return result == noErr ? value : nil
        }
        guard let device = read(AudioObjectID(kAudioObjectSystemObject), kAudioHardwarePropertyDefaultOutputDevice),
              device != kAudioObjectUnknown else { return false }
        return read(device, kAudioDevicePropertyDeviceIsRunningSomewhere) == 0
    }
    #endif

    func play() {
        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        guard session.category == .ambient, !Self.otherAudioPlaying else { return }
        #endif
        if player?.play() == true { ClientObservability.record(.helloSoundStarted) }
    }

    func stop() {
        player?.stop()
        player = nil
    }
}
