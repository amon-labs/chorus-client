import AVFoundation
import Foundation
import Testing
@testable import Chorus

@MainActor
struct EverydayHelloTests {
    private let scene = UUID()
    private let now = Date(timeIntervalSince1970: 2_000_000)
    private let suite = "HelloTests." + UUID().uuidString

    private func check(_ test: (UserDefaults) throws -> Void) rethrows {
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        try test(defaults)
    }

    @Test func encountersAcrossWindowsAndProcesses() {
        check { defaults in
            let hello = EverydayHello(defaults: defaults)
            let second = UUID()
            #expect(hello.enter(scene, continuing: false, now: now) == .first)
            #expect(hello.enter(scene, continuing: false, now: now) == .duplicate)
            #expect(hello.enter(second, continuing: false, now: now) == .duplicate)
            #expect(hello.owner == scene)
            hello.leave(scene, now: now)
            #expect(hello.owner == nil)
            let lastExit = now.addingTimeInterval(4000)
            hello.leave(second, now: lastExit)
            hello.leave(second, now: lastExit.addingTimeInterval(50))
            let next = EverydayHello(defaults: defaults)
            let recent = lastExit.addingTimeInterval(1799.99)
            #expect(next.enter(scene, continuing: false, now: recent) == .recent)
            #expect(next.owner == nil)
            next.leave(scene, now: recent)
            let boundary = recent.addingTimeInterval(1800)
            #expect(next.enter(scene, continuing: false, now: boundary) == .returning)
            next.leave(scene, now: boundary)
            let recreated = EverydayHello(defaults: defaults)
            #expect(recreated.enter(scene, continuing: false, now: boundary.addingTimeInterval(3600)) == .returning)
        }
    }

    @Test func invalidTimesRecoverWithoutGreeting() {
        check { defaults in
            for value: Any in ["invalid", now.addingTimeInterval(1), Date(timeIntervalSince1970: -1)] {
                defaults.set(value, forKey: EverydayHello.timestampKey)
                let hello = EverydayHello(defaults: defaults)
                #expect(hello.enter(scene, continuing: false, now: now) == .invalidTime)
                #expect(hello.owner == nil)
                #expect(defaults.object(forKey: EverydayHello.timestampKey) as? Date == now)
            }
            let hello = EverydayHello(defaults: defaults)
            #expect(hello.enter(scene, continuing: false, now: Date(timeIntervalSince1970: .nan)) == .invalidTime)
        }
    }

    @Test func targetedArrivalBeforeAndAfterActivation() {
        check { defaults in
            let hello = EverydayHello(defaults: defaults, threshold: 5)
            hello.targetedEntry()
            #expect(hello.enter(scene, continuing: false, now: now) == .targeted)
            #expect(hello.owner == nil)
            hello.leave(scene, now: now)
            #expect(hello.enter(scene, continuing: false, now: now.addingTimeInterval(6)) == .returning)
            hello.targetedEntry()
            #expect(hello.owner == nil)
        }
    }

    @Test func pendingAndLoadedAudioKeepTheirTimeline() throws {
        try check { defaults in
            let playback = Playback()
            let hello = EverydayHello(defaults: defaults)
            let intent = playback.beginPlayIntent()
            #expect(hello.enter(scene, continuing: playback.hasActivity, now: now) == .continuing)
            playback.endPlayIntent(intent)
            #expect(!playback.hasActivity)
            hello.leave(scene, now: now)
            let url = try #require(Bundle.main.url(forResource: "Gather", withExtension: "wav"))
            try playback.load(url)
            defer { playback.stop() }
            #expect(abs(playback.duration - Gather.duration) < 0.001)
            let epoch = playback.epoch
            #expect(hello.enter(scene, continuing: playback.hasActivity, now: now.addingTimeInterval(2000)) == .continuing)
            #expect(hello.owner == nil)
            #expect(playback.state == .ready)
            #expect(playback.epoch == epoch)
        }
    }

    @Test func soundOptOutSurvivesRecreation() {
        check { defaults in
            #expect(EverydayHello(defaults: defaults).soundEnabled)
            defaults.set(false, forKey: EverydayHello.soundKey)
            let hello = EverydayHello(defaults: defaults)
            #expect(!hello.soundEnabled)
            #expect(hello.enter(scene, continuing: false, now: now) == .first)
            #expect(hello.owner == scene)
        }
    }

    @Test func compactHomeKeepsTheMarkClearOfControls() {
        #expect(HelloPresentation.centerY(in: CGSize(width: 402, height: 700), stacked: true) == 226)
        #expect(HelloPresentation.centerY(in: CGSize(width: 320, height: 360), stacked: true) == nil)
        #expect(HelloPresentation.centerY(in: CGSize(width: 800, height: 260)) == 52)
        #expect(HelloPresentation.centerY(in: CGSize(width: 400, height: 700)) == 260)
        #expect(HelloPresentation.centerY(in: CGSize(width: 640, height: 240)) == nil)
        #expect(HelloPresentation.centerY(in: CGSize(width: 210, height: 700)) == nil)
    }

    @Test func gazeSettlesBeforeTheSingleBlink() {
        let turn = HelloPose(time: 0.025, reduced: false)
        #expect(turn.eyeDrift < 0)
        for time in stride(from: 0.0, through: HelloPose.duration, by: 0.005) {
            let pose = HelloPose(time: time, reduced: false)
            #expect(abs(pose.eyeDrift) < 1)
            if time >= 0.4 { #expect(pose.eyeDrift == 0) }
            if abs(time - 0.49) > 0.1 { #expect(pose.eyes > 0.99) }
        }
        #expect(HelloPose(time: 0.49, reduced: false).eyes < 0.1)
        #expect(HelloPose(time: HelloPose.duration, reduced: false).opacity == 0)
    }

    @Test func reducedMotionKeepsOnlyFades() {
        for time in stride(from: 0.0, through: HelloPose.duration, by: 0.01) {
            let pose = HelloPose(time: time, reduced: true)
            #expect(pose.lift == 0 && pose.stretch == 0 && pose.tilt == 0)
            #expect(pose.eyes == 1 && pose.word == 1 && pose.eyeDrift == 0)
            #expect((0...1).contains(pose.opacity))
        }
    }
}
