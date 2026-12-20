import Dependencies
import Foundation

nonisolated struct BuildInfo: Equatable, Sendable {
    let version: String
    let build: String

    init(version: String, build: String) {
        self.version = version
        self.build = build
    }

    init(bundle: Bundle) {
        self.init(
            version: bundle.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0.0.0",
            build: bundle.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "1"
        )
    }
}

nonisolated private enum BuildInfoKey: DependencyKey {
    static let liveValue = BuildInfo(bundle: .main)
    static let testValue = BuildInfo(version: "0.0.0", build: "1")
}

extension DependencyValues {
    nonisolated var buildInfo: BuildInfo {
        get { self[BuildInfoKey.self] }
        set { self[BuildInfoKey.self] = newValue }
    }
}
