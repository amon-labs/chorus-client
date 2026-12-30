import AuthenticationServices
import SwiftUI

struct FirstHello: View {
    let application: ApplicationScope
    let scene: UUID
    @Binding var destination: CGPoint?
    @Environment(\.authorizationController) private var authorization
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.dynamicTypeSize) private var type
    @ScaledMetric(relativeTo: .largeTitle) private var size = 54
    @State private var settled = false
    private var identity: IdentityAccess { application.identity }

    var body: some View {
        GeometryReader { area in
            let wide = area.size.width >= 780 && !type.isAccessibilitySize
            let inset = min(64, area.size.width * 0.075)
            let layout = wide ? AnyLayout(HStackLayout(alignment: .center, spacing: 60))
                              : AnyLayout(VStackLayout(alignment: .leading, spacing: 36))
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    SoundBlob(pose: HelloPose(time: HelloPose.duration, reduced: true))
                        .scaleEffect(0.8, anchor: .leading)
                        .onGeometryChange(for: CGPoint.self) { proxy in
                            let frame = proxy.frame(in: .global)
                            return CGPoint(x: frame.minX + frame.width * 0.4, y: frame.midY)
                        } action: { destination = $0 }
                        .opacity(application.hello.owner == scene && !reduced ? 0 : 1)
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel("Chorus")
                    Spacer(minLength: 44)
                    layout {
                        introduction
                        controls.frame(maxWidth: wide ? 320 : .infinity)
                    }
                    Spacer(minLength: 28)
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
        .opacity(settled ? 1 : 0)
        .onAppear { withAnimation(.easeOut(duration: 0.35)) { settled = true } }
        .animation(reduced ? nil : .smooth(duration: 0.32), value: identity.creating)
    }

    private var introduction: some View {
        VStack(alignment: .leading, spacing: 20) {
            Group {
                if identity.userID != nil {
                    Text("Your account")
                } else if identity.creating {
                    Text("New to\nChorus?")
                } else if identity.needsRestore {
                    Text("Welcome\nback.")
                } else {
                    Text("Find your\n") + Text("rhythm.").foregroundStyle(.teal)
                }
            }
            .font(.system(size: size, weight: .bold, design: .rounded))
            .tracking(-1.5)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityAddTraits(.isHeader)

            if let id = identity.userID {
                Text("Chorus ID \(String(id))")
            } else if identity.creating {
                Text("This Apple Account isn’t linked to Chorus yet. Create a new Chorus account with it?")
            } else if identity.needsRestore {
                Text("You can keep listening while we check your account.")
            } else if !identity.configured {
                Text("Sign-in is unavailable in this build. You can still listen on this device.")
            } else {
                Text("Sign in or create an account with Apple. You can also listen on this device without an account.")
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
            } else if identity.userID != nil || identity.needsRestore {
                if identity.needsRestore {
                    Button("Try Again") { identity.restore(application) }.buttonStyle(.borderedProminent)
                }
                Button("Sign Out", role: .destructive) { identity.signOut(application) }
            } else if identity.creating {
                Button("Create Chorus Account") { identity.create(scene, app: application) }
                    .buttonStyle(.borderedProminent)
            } else if identity.configured {
                Button {
                    identity.signIn(scene, app: application) { nonce in
                        let request = ASAuthorizationAppleIDProvider().createRequest()
                        request.nonce = nonce
                        guard case .appleID(let credential) = try await authorization.performRequest(request),
                              let data = credential.identityToken,
                              let token = String(data: data, encoding: .utf8), !token.isEmpty
                        else { throw IdentityFailure.invalidResponse }
                        return token
                    }
                } label: {
                    Label("Continue with Apple", systemImage: "apple.logo")
                        .font(.headline)
                        .frame(maxWidth: .infinity, minHeight: 36)
                        .foregroundStyle(.background)
                }
                .buttonStyle(.borderedProminent)
                .tint(.primary)
                .buttonBorderShape(.capsule)
                .accessibilityIdentifier("identity.apple")
            }
            Button(identity.completed ? "Done" : "Skip for Now") {
                application.hello.dismiss()
                identity.dismiss(scene, complete: true)
            }
            .frame(minHeight: 44)
            .buttonStyle(.borderless)
            .accessibilityIdentifier("identity.dismiss")
        }
        .controlSize(.large)
        .frame(maxWidth: .infinity)
    }
}
