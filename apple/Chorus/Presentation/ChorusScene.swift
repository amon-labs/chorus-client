import Observation
import SwiftUI

/// SwiftUI retains one instance for each WindowGroup scene.
@MainActor
@Observable
final class ChorusSceneScope {
    let application: ApplicationScope
    let id = UUID()
    var columnVisibility: NavigationSplitViewVisibility = .automatic

    init(application: ApplicationScope) {
        self.application = application
    }
}

struct ChorusScene: View {
    static let windowID = "main"

    private enum Section: String {
        case home, about
    }

    @Environment(\.scenePhase) private var phase
    @State private var scope: ChorusSceneScope
    @SceneStorage("chorus.main.section") private var section: Section?
    @Environment(\.supportsMultipleWindows) private var supportsMultipleWindows
    @Environment(\.openWindow) private var openWindow

    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    #endif

    init(application: ApplicationScope) {
        _scope = State(initialValue: ChorusSceneScope(application: application))
    }

    var body: some View {
        Group {
            #if os(iOS)
            if horizontalSizeClass == .compact {
                tabs
            } else {
                splitView
            }
            #else
            splitView
            #endif
        }
        .environment(scope.application)
        .onChange(of: phase, initial: true) { _, phase in
            let app = scope.application
            if phase == .active {
                let continuing = app.playback.hasActivity || section == .about || GreetingSound.otherAudioPlaying
                app.hello.enter(scope.id, continuing: continuing)
            } else {
                app.hello.leave(scope.id)
            }
        }
        .onDisappear { scope.application.hello.leave(scope.id) }
        .onOpenURL { _ in scope.application.hello.targetedEntry() }
        .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { _ in scope.application.hello.targetedEntry() }
        .onChange(of: scope.application.playback.hasActivity) { _, busy in
            if busy { scope.application.hello.dismiss() }
        }
    }

    private var splitView: some View {
        @Bindable var scope = scope
        return NavigationSplitView(columnVisibility: $scope.columnVisibility) {
            List(selection: $section) {
                NavigationLink(value: Section.home) {
                    Label("Home", systemImage: "house")
                }

                NavigationLink(value: Section.about) {
                    Label("About Chorus", systemImage: "info.circle")
                }
                .accessibilityIdentifier("navigation.about")
            }
            .navigationTitle("Chorus")
        } detail: {
            switch section {
            case .home, nil: home
            case .about: AboutChorus()
            }
        }
        .toolbar {
            if supportsMultipleWindows {
                ToolbarItem {
                    Button("New Window", systemImage: "plus") {
                        openWindow(id: Self.windowID)
                    }
                }
            }
        }
    }

    #if os(iOS)
    private var tabs: some View {
        TabView(selection: Binding(get: { section ?? .home }, set: { section = $0 })) {
            NavigationStack {
                home
            }
            .tabItem { Label("Home", systemImage: "house") }
            .tag(Section.home)

            NavigationStack {
                AboutChorus()
            }
            .tabItem { Label("About Chorus", systemImage: "info.circle") }
            .tag(Section.about)
        }
    }
    #endif

    private var home: some View {
        LocalPlaybackView(playback: scope.application.playback)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .overlay {
                if scope.application.hello.owner == scope.id {
                    GeometryReader { area in
                        #if os(iOS)
                        let stacked = UIDevice.current.userInterfaceIdiom == .phone && area.size.height > area.size.width
                        #else
                        let stacked = false
                        #endif
                        if let y = HelloPresentation.centerY(in: area.size, stacked: stacked) {
                            HelloPresentation(application: scope.application, scene: scope.id, stacked: stacked)
                                .position(x: area.size.width / 2, y: y)
                        } else {
                            // Consume the encounter even if a later resize makes room.
                            Color.clear.task {
                                // The split view can initially propose a transient small frame.
                                await Task.yield()
                                if !Task.isCancelled, scope.application.hello.owner == scope.id {
                                    scope.application.hello.dismiss()
                                }
                            }
                        }
                    }
                    .allowsHitTesting(false)
                }
            }
    }
}

private struct AboutChorus: View {
    @AppStorage(EverydayHello.soundKey) private var sound = true
    @Environment(ApplicationScope.self) private var application

    var body: some View {
        ContentUnavailableView {
            Label("About Chorus", systemImage: "info.circle")
        } description: {
            Text("Version \(application.buildInfo.version) (\(application.buildInfo.build))")
                .accessibilityIdentifier("about.version")
        } actions: {
            Toggle("Greeting Sound", isOn: $sound)
                .fixedSize()
                .accessibilityIdentifier("hello.sound")
        }
    }
}
