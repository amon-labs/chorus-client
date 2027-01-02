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
    @Environment(\.accessibilityReduceMotion) private var reduced
    @State private var scope: ChorusSceneScope
    @State private var greetingDestination: CGPoint?
    @SceneStorage("chorus.main.section") private var section: Section?
    @Environment(\.supportsMultipleWindows) private var supportsMultipleWindows
    @Environment(\.openWindow) private var openWindow

    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var awaitingFirstActivation = true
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
        .disabled(scope.application.firstHello.owner == scope.id)
        .accessibilityHidden(scope.application.firstHello.owner == scope.id)
        .overlay {
            if scope.application.firstHello.owner == scope.id {
                FirstHello(application: scope.application, scene: scope.id, destination: $greetingDestination)
                    .transition(reduced ? .opacity : .move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(reduced ? nil : .smooth(duration: 0.38), value: scope.application.firstHello.owner)
        .overlay {
            #if os(iOS)
            // Match the launch surface until the first active scene decides whether to greet.
            if awaitingFirstActivation {
                Color(uiColor: .systemBackground).ignoresSafeArea().allowsHitTesting(false)
            }
            #endif
            if scope.application.hello.owner == scope.id {
                HelloLayer(application: scope.application, scene: scope.id,
                           destination: scope.application.firstHello.owner == scope.id ? greetingDestination : nil)
            }
        }
        .simultaneousGesture(TapGesture().onEnded {
            if scope.application.hello.owner == scope.id { scope.application.hello.dismiss() }
        }, isEnabled: scope.application.hello.owner == scope.id)
        .onChange(of: section) {
            if scope.application.hello.owner == scope.id { scope.application.hello.dismiss() }
        }
        .environment(scope.application)
        .onChange(of: phase, initial: true) { _, phase in
            let app = scope.application
            if phase == .active {
                app.firstHello.activate(scope.id, signedIn: app.identity.userID != nil)
                app.identity.activate(app)
                let continuing = app.playback.hasActivity || section == .about || GreetingSound.otherAudioPlaying
                app.hello.enter(scope.id, continuing: continuing)
                #if os(iOS)
                awaitingFirstActivation = false
                #endif
            } else {
                app.hello.leave(scope.id)
            }
        }
        .onChange(of: scope.application.identity.userID) { previous, current in
            if previous == nil, current != nil {
                scope.application.firstHello.dismiss(scope.id, complete: false)
            }
        }
        .onDisappear {
            scope.application.hello.leave(scope.id)
            scope.application.dismissIdentity(scope.id, complete: false)
        }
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
            .toolbar {
                Button("Account", systemImage: "person.crop.circle") {
                    scope.application.firstHello.present(scope.id)
                }
                .disabled(scope.application.firstHello.owner != nil)
                .accessibilityIdentifier("identity.open")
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
