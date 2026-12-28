import SwiftUI

// The rendered Sound Blob is a brand asset. See the repository NOTICE.
private nonisolated struct BlobContour: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        // Each curve rounds one corner, meeting its neighbors midway along a side.
        path.move(to: CGPoint(x: 24, y: 16))
        path.addCurve(to: CGPoint(x: 76, y: 15), control1: CGPoint(x: 45, y: 1), control2: CGPoint(x: 55, y: 1))
        path.addCurve(to: CGPoint(x: 92, y: 65), control1: CGPoint(x: 97, y: 29), control2: CGPoint(x: 100, y: 40))
        path.addCurve(to: CGPoint(x: 50, y: 95), control1: CGPoint(x: 84, y: 90), control2: CGPoint(x: 76, y: 95))
        path.addCurve(to: CGPoint(x: 8, y: 66), control1: CGPoint(x: 24, y: 95), control2: CGPoint(x: 16, y: 91))
        path.addCurve(to: CGPoint(x: 24, y: 16), control1: CGPoint(x: 0, y: 41), control2: CGPoint(x: 3, y: 31))
        path.closeSubpath()
        return path.applying(.init(scaleX: rect.width / 100, y: rect.height / 100))
    }
}

private enum BlobPalette {
    static let body = LinearGradient(colors: [
        Color(red: 0.58, green: 0.97, blue: 0.82),
        Color(red: 0.19, green: 0.85, blue: 0.73),
        Color(red: 0.08, green: 0.71, blue: 0.68)
    ], startPoint: .topLeading, endPoint: .bottomTrailing)
    static let ink = Color(red: 0.035, green: 0.14, blue: 0.19)
}

struct HelloPose {
    static let duration = 1.12
    let time: Double
    let reduced: Bool

    private func pulse(_ index: Int) -> Double {
        let age = max(0, time - Gather.entries[index])
        return reduced ? 0 : sin(age * 24) * exp(-age * 10)
    }

    var stretch: Double { -0.16 * pulse(0) + 0.14 * pulse(1) + 0.09 * pulse(2) }
    var tilt: Double { 8 * pulse(0) - 7 * pulse(1) }
    var eyeDrift: Double {
        guard !reduced, time < 0.4 else { return 0 }
        // Follow the turn by 1.5 frames at 60 Hz, settling before the blink.
        let previous = HelloPose(time: time - 0.025, reduced: false)
        return (previous.tilt - tilt) * 0.22 * min(1, (0.4 - time) / 0.1)
    }
    var lift: Double { -9 * pulse(1) - 5 * pulse(2) }
    var eyes: Double { reduced ? 1 : 1 - 0.93 * exp(-pow((time - 0.49) / 0.044, 2)) }
    var opacity: Double {
        let progress = max(0, min(1, time / 0.12, (Self.duration - time) / 0.32))
        return progress * progress * (3 - 2 * progress)
    }
    var word: Double { reduced ? 1 : min(1, max(0, (time - Gather.entries[1]) / 0.18)) }
}

struct SoundBlob: View {
    let pose: HelloPose
    var stacked = false

    var body: some View {
        let layout = stacked ? AnyLayout(VStackLayout(spacing: 5)) : AnyLayout(HStackLayout(spacing: 10))
        return layout {
            BlobContour()
                .fill(BlobPalette.body)
                .overlay {
                    HStack(spacing: 9) {
                        ForEach(0..<2) { _ in
                            Capsule().fill(BlobPalette.ink).frame(width: 5, height: 13)
                        }
                    }
                    .scaleEffect(x: 1, y: pose.eyes)
                    .offset(x: 3 + pose.eyeDrift, y: -1)
                }
                .frame(width: 68, height: 68)
                .scaleEffect(stacked ? 1.18 : 1)
                .frame(height: stacked ? 80 : 68)
                .scaleEffect(x: 1 - pose.stretch, y: 1 + pose.stretch, anchor: .bottom)
                .rotationEffect(.degrees(-12 + pose.tilt))
                .offset(y: pose.lift)
            Text(verbatim: "Chorus")
                .font(.system(size: stacked ? 30 : 34, weight: .bold, design: .rounded))
                .tracking(stacked ? -1 : -1.2)
                .fixedSize()
                .opacity(pose.word)
                .offset(x: stacked ? 0 : (pose.word - 1) * 5,
                        y: stacked ? (1 - pose.word) * 4 : 0)
        }
        .opacity(pose.opacity)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}
