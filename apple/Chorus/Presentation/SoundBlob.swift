import SwiftUI

private struct BlobContour: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: 48, y: 8))
        path.addCurve(to: CGPoint(x: 96, y: 55), control1: CGPoint(x: 74, y: 4), control2: CGPoint(x: 94, y: 27))
        path.addCurve(to: CGPoint(x: 54, y: 92), control1: CGPoint(x: 99, y: 81), control2: CGPoint(x: 79, y: 95))
        path.addCurve(to: CGPoint(x: 4, y: 56), control1: CGPoint(x: 29, y: 89), control2: CGPoint(x: 1, y: 85))
        path.addCurve(to: CGPoint(x: 48, y: 8), control1: CGPoint(x: 6, y: 34), control2: CGPoint(x: 26, y: 12))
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
    var lift: Double { -9 * pulse(1) - 5 * pulse(2) }
    var eyes: Double { reduced ? 1 : 1 - 0.93 * exp(-pow((time - 0.49) / 0.044, 2)) }
    var opacity: Double { max(0, min(1, time / 0.075, (Self.duration - time) / 0.32)) }
    var word: Double { reduced ? 1 : min(1, max(0, (time - Gather.entries[1]) / 0.18)) }
}

struct SoundBlob: View {
    let pose: HelloPose

    var body: some View {
        HStack(spacing: 10) {
            BlobContour()
                .fill(BlobPalette.body)
                .overlay {
                    HStack(spacing: 9) {
                        ForEach(0..<2) { _ in
                            Capsule().fill(BlobPalette.ink).frame(width: 5, height: 13)
                        }
                    }
                    .scaleEffect(x: 1, y: pose.eyes)
                    .offset(x: 3, y: -1)
                }
                .frame(width: 68, height: 68)
                .scaleEffect(x: 1 - pose.stretch, y: 1 + pose.stretch, anchor: .bottom)
                .rotationEffect(.degrees(pose.tilt))
                .offset(y: pose.lift)
            Text(verbatim: "Chorus")
                .font(.system(size: 34, weight: .bold, design: .rounded))
                .tracking(-1.2)
                .fixedSize()
                .opacity(pose.word)
                .offset(x: (1 - pose.word) * -5)
        }
        .opacity(pose.opacity)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}
