import AVFoundation
import Foundation

// Original additive synthesis. No samples, instrument banks or external effects.
let rate = 48_000.0
let frames = AVAudioFrameCount(rate * Gather.duration)
let format = AVAudioFormat(standardFormatWithSampleRate: rate, channels: 1)!
let pcm = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: frames)!
pcm.frameLength = frames
let voices = [293.6648, 369.9944, 440.0]
for frame in 0..<Int(frames) {
    let time = Double(frame) / rate
    let release = sin(.pi / 2 * min(1, (Gather.duration - time) / 0.38))
    var mix = 0.0
    for (index, start) in Gather.entries.enumerated() where time >= start {
        let age = time - start
        let phase = 2 * .pi * voices[index] * age
        let attack = sin(.pi / 2 * min(1, age / 0.032))
        let body = sin(phase) + 0.28 * sin(phase * 1.003)
        let felt = 0.19 * sin(2 * phase) + 0.07 * sin(3 * phase)
        mix += (body + felt * exp(-12 * age)) * attack * attack * exp(-2.5 * age)
    }
    pcm.floatChannelData![0][frame] = Float(0.135 * mix * release * release)
}
let destination = URL(filePath: CommandLine.arguments[1])
let file = try AVAudioFile(forWriting: destination, settings: [
    AVFormatIDKey: kAudioFormatLinearPCM, AVSampleRateKey: rate,
    AVNumberOfChannelsKey: 1, AVLinearPCMBitDepthKey: 16,
    AVLinearPCMIsFloatKey: false, AVLinearPCMIsBigEndianKey: false
])
try file.write(from: pcm)
file.close()
