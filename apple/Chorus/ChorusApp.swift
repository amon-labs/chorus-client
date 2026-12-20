import SwiftUI
import OSLog

@main
struct ChorusApp: App {
    @State private var application = ApplicationScope()

    init() {
        ClientObservability.application.info("Application started")
        #if canImport(MetricKit)
        if #available(iOS 13.0, macOS 12.0, *) { MetricKitLifecycle.shared.start() }
        #endif
    }

    var body: some Scene {
        WindowGroup("Chorus", id: ChorusScene.windowID) {
            ChorusScene(application: application)
        }
    }
}
