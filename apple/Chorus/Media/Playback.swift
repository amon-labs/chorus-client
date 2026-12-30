import AVFoundation
import Foundation
import Observation
import OSLog
#if os(iOS)
import MediaPlayer
#endif

@MainActor
@Observable
final class Playback {
    enum State { case empty, ready, playing, paused, finished }

    private(set) var state: State = .empty
    private(set) var duration: TimeInterval = 0
    private(set) var requestedPosition: TimeInterval = 0
    private(set) var lastRenderedPosition: TimeInterval?
    private(set) var epoch = TimelineEpoch()
    private(set) var title = ""

    var position: TimeInterval {
        lastRenderedPosition ?? file.map { Double(startFrame) / $0.processingFormat.sampleRate } ?? 0
    }

    @ObservationIgnored private var renderSampling: Task<Void, Never>?
    private var accountOwned = false
    private var pendingPlayIntent: UUID?
    var hasActivity: Bool { state != .empty || pendingPlayIntent != nil }
    @ObservationIgnored private var firstRenderInterval: OSSignpostIntervalState?

    private let engine = AVAudioEngine()
    private let music = AVAudioPlayerNode()
    private var file: AVAudioFile?
    private var startFrame: AVAudioFramePosition = 0
    private var scopedURL: URL?
    private var notifications: [any NSObjectProtocol] = []

    #if os(iOS)
    private var remoteTargets: [(MPRemoteCommand, Any)] = []
    #endif

    init() {
        engine.attach(music)
    }

    func beginPlayIntent() -> UUID {
        let intent = UUID()
        pendingPlayIntent = intent
        return intent
    }

    func endPlayIntent(_ intent: UUID) {
        if pendingPlayIntent == intent { pendingPlayIntent = nil }
    }

    func isCurrentPlayIntent(_ intent: UUID) -> Bool {
        pendingPlayIntent == intent
    }

    /// Shared by local imports and complete, verified account resources.
    func load(_ url: URL, title: String? = nil, accountOwned: Bool = false) throws {
        let interval = ClientObservability.signposter.beginInterval("Playback resource preparation", id: ClientObservability.signposter.makeSignpostID())
        defer { ClientObservability.signposter.endInterval("Playback resource preparation", interval) }
        stop()
        let scoped = url.startAccessingSecurityScopedResource()
        do {
            let opened = try AVAudioFile(forReading: url)
            guard opened.length > 0 else { throw CocoaError(.fileReadCorruptFile) }
            file = opened
            self.accountOwned = accountOwned
            if scoped { scopedURL = url }
            duration = Double(opened.length) / opened.processingFormat.sampleRate
            self.title = title ?? url.deletingPathExtension().lastPathComponent
            engine.connect(music, to: engine.mainMixerNode, format: opened.processingFormat)
            state = .ready
            observeOutput()
            ClientObservability.record(.playbackResourcePrepared)
            #if os(iOS)
            installRemoteControls()
            #endif
        } catch {
            ClientObservability.record(.playbackResourcePreparationFailed)
            if scoped { url.stopAccessingSecurityScopedResource() }
            throw error
        }
    }

    func play() throws {
        guard let file, state != .playing else { return }
        pendingPlayIntent = nil
        endFirstRenderInterval(outcome: .superseded)
        firstRenderInterval = ClientObservability.signposter.beginInterval("Playback request to first render proxy", id: ClientObservability.signposter.makeSignpostID())
        if state == .finished {
            requestedPosition = 0
            prepare(frame: 0, file: file)
        }
        do {
            #if os(iOS)
            try AVAudioSession.sharedInstance().setCategory(.playback)
            try AVAudioSession.sharedInstance().setActive(true)
            #endif
            if !engine.isRunning { try engine.start() }
            if state == .ready { prepare(frame: startFrame, file: file) }
            music.play()
            state = .playing
            startRenderSampling()
            publishNowPlaying()
            ClientObservability.record(.playbackStarted)
        } catch {
            endFirstRenderInterval(outcome: .failed)
            ClientObservability.record(.playbackStartFailed)
            throw error
        }
    }

    func pause() {
        pendingPlayIntent = nil
        guard state == .playing else { return }
        sampleRenderPosition()
        endFirstRenderInterval(outcome: .paused)
        stopRenderSampling()
        music.pause()
        state = .paused
        publishNowPlaying()
    }

    func seek(to seconds: TimeInterval) {
        guard let file, seconds.isFinite else { return }
        let interval = ClientObservability.signposter.beginInterval("Playback seek", id: ClientObservability.signposter.makeSignpostID())
        defer { ClientObservability.signposter.endInterval("Playback seek", interval) }
        endFirstRenderInterval(outcome: .seekSuperseded)
        let clamped = min(max(0, seconds), duration)
        let shouldPlay = state == .playing
        requestedPosition = clamped
        let frame = clamped == duration ? file.length : AVAudioFramePosition(clamped * file.processingFormat.sampleRate)
        prepare(frame: frame, file: file)
        if startFrame == file.length {
            stopRenderSampling()
            state = .finished
        } else if shouldPlay {
            music.play()
            state = .playing
        } else {
            state = .paused
        }
        publishNowPlaying()
        ClientObservability.record(.seekScheduled)
    }

    func endAccountPlayback() {
        pendingPlayIntent = nil
        if accountOwned { stop() }
    }

    func stop() {
        accountOwned = false
        endFirstRenderInterval(outcome: .cancelled)
        pendingPlayIntent = nil
        stopRenderSampling()
        #if os(iOS)
        let wasLoaded = file != nil
        #endif
        epoch = TimelineEpoch()
        music.stop()
        engine.stop()
        for notification in notifications { NotificationCenter.default.removeObserver(notification) }
        notifications.removeAll()
        file = nil
        if let scopedURL { scopedURL.stopAccessingSecurityScopedResource() }
        scopedURL = nil
        startFrame = 0
        duration = 0
        requestedPosition = 0
        lastRenderedPosition = nil
        title = ""
        state = .empty
        #if os(iOS)
        for (command, target) in remoteTargets { command.removeTarget(target) }
        remoteTargets.removeAll()
        if wasLoaded { MPNowPlayingInfoCenter.default().nowPlayingInfo = nil }
        if wasLoaded { try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) }
        #endif
    }

    func renderAnchor() -> RenderAnchor? {
        guard state == .playing, engine.isRunning, music.isPlaying,
              let file, let nodeTime = music.lastRenderTime, nodeTime.isHostTimeValid,
              let playerTime = music.playerTime(forNodeTime: nodeTime), playerTime.isSampleTimeValid,
              playerTime.sampleTime >= 0 else { return nil }
        let seconds = Double(startFrame) / file.processingFormat.sampleRate
            + Double(playerTime.sampleTime) / playerTime.sampleRate
        return RenderAnchor(epoch: epoch, mediaSeconds: min(seconds, duration), hostTime: nodeTime.hostTime,
                            playerSampleTime: playerTime.sampleTime)
    }

    private func prepare(frame: AVAudioFramePosition, file: AVAudioFile) {
        epoch = TimelineEpoch()
        music.stop()
        startFrame = frame
        lastRenderedPosition = nil
        guard frame < file.length else { return }
        let scheduledEpoch = epoch
        let count = AVAudioFrameCount(clamping: file.length - frame)
        music.scheduleSegment(file, startingFrame: frame, frameCount: count, at: nil,
                              completionCallbackType: .dataPlayedBack) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.epoch == scheduledEpoch else { return }
                self.stopRenderSampling()
                self.lastRenderedPosition = self.duration
                self.state = .finished
                ClientObservability.record(.playbackEnded)
                self.endFirstRenderInterval(outcome: .completed)
                self.publishNowPlaying()
            }
        }
    }

    private func observeOutput() {
        notifications.append(NotificationCenter.default.addObserver(
            forName: .AVAudioEngineConfigurationChange, object: engine, queue: .main
        ) { [weak self] _ in
            Task { @MainActor in self?.outputChanged() }
        })
        #if os(iOS)
        notifications.append(NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification, object: AVAudioSession.sharedInstance(), queue: .main
        ) { [weak self] notification in
            guard notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
                    == AVAudioSession.InterruptionType.began.rawValue else { return }
            Task { @MainActor in
                ClientObservability.record(.audioSessionInterrupted)
                self?.outputChanged()
            }
        })
        notifications.append(NotificationCenter.default.addObserver(
            forName: AVAudioSession.routeChangeNotification, object: AVAudioSession.sharedInstance(), queue: .main
        ) { [weak self] notification in
            guard notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt
                    == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue else { return }
            Task { @MainActor in self?.outputChanged() }
        })
        #endif
    }

    private func startRenderSampling() {
        stopRenderSampling()
        // Keep a recovery checkpoint from AVAudioPlayerNode even without a scene.
        // The task only samples the engine; it never advances media time itself.
        renderSampling = Task { [weak self] in
            while !Task.isCancelled {
                guard self != nil else { return }
                self?.sampleRenderPosition()
                do { try await Task.sleep(for: .milliseconds(100)) } catch { return }
            }
        }
    }

    private func stopRenderSampling() {
        renderSampling?.cancel()
        renderSampling = nil
    }

    private func sampleRenderPosition() {
        if let anchor = renderAnchor() {
            lastRenderedPosition = anchor.mediaSeconds
            endFirstRenderInterval(outcome: .anchorObserved)
        }
    }

    private func endFirstRenderInterval(outcome: ClientLogEvent.FirstRenderOutcome) {
        guard let interval = firstRenderInterval else { return }
        ClientObservability.signposter.endInterval("Playback request to first render proxy", interval)
        firstRenderInterval = nil
        ClientObservability.record(.firstRenderOutcome(outcome))
    }

    static func recoveryFrame(
        renderedPosition: TimeInterval?, scheduledFrame: AVAudioFramePosition,
        sampleRate: Double, length: AVAudioFramePosition
    ) -> AVAudioFramePosition {
        guard let renderedPosition else { return scheduledFrame }
        let frame = (renderedPosition * sampleRate).rounded()
        return AVAudioFramePosition(min(max(0, frame), Double(length)))
    }

    func outputChanged() {
        guard let file else { return }
        let interval = ClientObservability.signposter.beginInterval("Playback output recovery", id: ClientObservability.signposter.makeSignpostID())
        defer { ClientObservability.signposter.endInterval("Playback output recovery", interval) }
        sampleRenderPosition()
        endFirstRenderInterval(outcome: .outputChanged)
        stopRenderSampling()
        let frame = Self.recoveryFrame(
            renderedPosition: lastRenderedPosition, scheduledFrame: startFrame,
            sampleRate: file.processingFormat.sampleRate, length: file.length
        )
        let finished = state == .finished || frame == file.length
        engine.stop()
        prepare(frame: finished ? file.length : frame, file: file)
        state = finished ? .finished : .ready
        publishNowPlaying()
        ClientObservability.record(.outputRecoveryCompleted(finished: finished))
    }

    private func publishNowPlaying() {
        #if os(iOS)
        MPNowPlayingInfoCenter.default().nowPlayingInfo = [
            MPMediaItemPropertyTitle: title,
            MPMediaItemPropertyPlaybackDuration: duration,
            MPNowPlayingInfoPropertyElapsedPlaybackTime:
                position,
            MPNowPlayingInfoPropertyPlaybackRate: state == .playing ? 1.0 : 0.0,
        ]
        #endif
    }

    #if os(iOS)
    private func installRemoteControls() {
        let commands = MPRemoteCommandCenter.shared()
        let play = commands.playCommand.addTarget { @Sendable [weak self] _ in
            Task { @MainActor in try? self?.play() }
            return .success
        }
        let pause = commands.pauseCommand.addTarget { @Sendable [weak self] _ in
            Task { @MainActor in self?.pause() }
            return .success
        }
        let seek = commands.changePlaybackPositionCommand.addTarget { @Sendable [weak self] event in
            guard let position = (event as? MPChangePlaybackPositionCommandEvent)?.positionTime else {
                return .commandFailed
            }
            Task { @MainActor in self?.seek(to: position) }
            return .success
        }
        remoteTargets = [(commands.playCommand, play), (commands.pauseCommand, pause),
                         (commands.changePlaybackPositionCommand, seek)]
    }
    #endif
}
