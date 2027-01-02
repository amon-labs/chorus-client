import AuthenticationServices
import SwiftUI

struct FirstHello: View {
    let application: ApplicationScope
    let scene: UUID
    @Binding var destination: CGPoint?
    @Environment(\.authorizationController) private var authorization
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.colorScheme) private var colorScheme
    @ScaledMetric(relativeTo: .largeTitle) private var size = 54
    @ScaledMetric(relativeTo: .headline) private var appleButtonHeight = 50
    @State private var settled = false
    private var identity: IdentityAccess { application.identity }

    var body: some View {
        GeometryReader { area in
            let wide = area.size.width >= 780 && type <= .xxLarge
            let inset = min(64, area.size.width * 0.075)
            let layout = wide ? AnyLayout(HStackLayout(alignment: .center, spacing: 60))
                              : AnyLayout(VStackLayout(alignment: .leading, spacing: 36))
            ScrollView {
                VStack(alignment: .leading, spacing: wide ? 40 : 28) {
                    SoundBlob(pose: HelloPose(time: HelloPose.duration, reduced: true))
                        .onGeometryChange(for: CGPoint.self) { proxy in
                            let frame = proxy.frame(in: .global)
                            return CGPoint(x: frame.midX, y: frame.midY)
                        } action: { destination = $0 }
                        .scaleEffect(0.8, anchor: .leading)
                        .opacity(application.hello.owner == scene && !reduced ? 0 : 1)
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel("Chorus")
                    layout {
                        introduction
                        controls.frame(maxWidth: wide ? 320 : .infinity)
                    }
                }
                .frame(maxWidth: wide ? 960 : 500, minHeight: max(0, area.size.height - inset * 2),
                       alignment: .leading)
                .padding(inset)
                .frame(maxWidth: .infinity)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .background(.background, ignoresSafeAreaEdges: .all)
        .offset(y: settled || reduced ? 0 : 24)
        .opacity(settled || reduced ? 1 : 0)
        .onAppear { withAnimation(reduced ? nil : .easeOut(duration: 0.35)) { settled = true } }
        .animation(reduced ? nil : .smooth(duration: 0.32), value: identity.creating)
    }

    private var introduction: some View {
        VStack(alignment: .leading, spacing: 20) {
            Group {
                if identity.userID != nil {
                    Text("Your account")
                } else if identity.creating {
                    Text("New to Chorus?")
                } else if identity.needsRestore {
                    Text("Your account")
                } else {
                    Text("Find your rhythm.")
                        .foregroundStyle(colorScheme == .dark
                            ? Color(red: 0.35, green: 0.89, blue: 0.80)
                            : Color(red: 0.00, green: 0.42, blue: 0.40))
                }
            }
            .font(type.isAccessibilitySize
                ? .largeTitle.weight(.bold)
                : .system(size: size, weight: .bold, design: .rounded))
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityAddTraits(.isHeader)

            if let id = identity.userID {
                Text("Chorus ID \(String(id))")
            } else if identity.creating {
                Text("Use this Apple Account to create your Chorus account.")
            } else if identity.needsRestore {
                Text("You can keep listening while we check your account.")
            } else if !identity.configured {
                Text("You can listen on this device. Account sign-in is unavailable here.")
            } else {
                Text("Listen on this device anytime. Sign in to access your Chorus account.")
            }
        }
        .font(.title3)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var controls: some View {
        VStack(spacing: 14) {
            if let notice = identity.notice {
                Text(notice).font(.callout).fixedSize(horizontal: false, vertical: true)
            }
            if identity.busy {
                ProgressView("Connecting…")
                    .frame(minHeight: min(64, appleButtonHeight))
            } else if identity.userID != nil || identity.needsRestore {
                if identity.needsRestore {
                    Button("Try Again") { identity.restore(application) }.buttonStyle(.borderedProminent)
                }
                Button("Sign Out", role: .destructive) { identity.signOut(application) }
            } else if identity.creating {
                Button("Create Chorus Account") { identity.create(app: application) }
                    .buttonStyle(.borderedProminent)
            } else if identity.configured {
                AppleAccountButton(dark: colorScheme == .dark, action: signIn)
                    .id(colorScheme)
                    .frame(maxWidth: 375)
                    .frame(height: min(64, appleButtonHeight))
                    .accessibilityIdentifier("identity.apple")
            }
            Button {
                application.hello.dismiss()
                application.dismissIdentity(scene, complete: true)
            } label: {
                Text(application.firstHello.completed ? "Done" : "Skip for Now")
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.borderless)
            .tint(.primary)
            .accessibilityIdentifier("identity.dismiss")
        }
        .controlSize(.large)
        .frame(maxWidth: .infinity)
    }

    private func signIn() {
        identity.signIn(app: application) { nonce in
            let request = ASAuthorizationAppleIDProvider().createRequest()
            request.nonce = nonce
            guard case .appleID(let credential) = try await authorization.performRequest(request),
                  let data = credential.identityToken,
                  let token = String(data: data, encoding: .utf8), !token.isEmpty
            else { throw IdentityFailure.invalidResponse }
            return token
        }
    }
}

/// The native control lets us fetch the one-time nonce after a tap, before
/// asking AuthenticationServices to present the request in this window.
private struct AppleAccountButton {
    let dark: Bool
    let action: () -> Void

    final class Coordinator: NSObject {
        var action: () -> Void
        init(action: @escaping () -> Void) { self.action = action }
        @objc func start() { action() }
    }

    func makeCoordinator() -> Coordinator { Coordinator(action: action) }

    private func button() -> ASAuthorizationAppleIDButton {
        let button = ASAuthorizationAppleIDButton(type: .continue, style: dark ? .white : .black)
        button.cornerRadius = 10
        button.setContentHuggingPriority(.defaultLow, for: .horizontal)
        return button
    }
}

#if os(iOS)
extension AppleAccountButton: UIViewRepresentable {
    func makeUIView(context: Context) -> ASAuthorizationAppleIDButton {
        let control = button()
        control.addTarget(context.coordinator, action: #selector(Coordinator.start), for: .touchUpInside)
        return control
    }

    func updateUIView(_ control: ASAuthorizationAppleIDButton, context: Context) {
        context.coordinator.action = action
    }
}
#else
extension AppleAccountButton: NSViewRepresentable {
    func makeNSView(context: Context) -> ASAuthorizationAppleIDButton {
        let control = button()
        control.target = context.coordinator
        control.action = #selector(Coordinator.start)
        return control
    }

    func updateNSView(_ control: ASAuthorizationAppleIDButton, context: Context) {
        context.coordinator.action = action
    }
}
#endif
