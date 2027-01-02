# First Hello and Apple account access

The first active scene presents a dismissible invitation. Skip records a local
decision independent of version and account. Closing the window does not.
Existing installations with an Everyday Hello checkpoint keep their normal launch.
Use **Home → Account** to return, retry a saved sign-in or sign out.

FirstHelloProgress owns the presenting window and the invitation preference.
A verified identity dismisses the invitation without writing completion.
Only an explicit dismissal records the local choice. Band and Source setup
never inherit this preference.

## Run against a backend

Set the app build setting `CHORUS_BACKEND_URL` to the trusted HTTPS API base
for your deployment. The app reads it from its built Info.plist. Debug builds
also accept loopback HTTP for a local runtime. With no endpoint the player
remains available and the invitation explains that sign-in is unavailable.
A WebAuthn RP name alone does not identify the API endpoint.

Build with an Apple development team and profile supporting Sign in with Apple
for the app identifier. The Backend Apple verifier must accept the same
audience. An unsigned build can exercise navigation and wire tests. It cannot
demonstrate Apple credential issuance or device Keychain access.

## Authority and recovery

- One application-wide operation restores a saved session before offering a
  proof. The initiating scene uses AuthenticationServices with the Backend
  nonce. Only the identity token goes to the proof exchange. An unbound proof
  requires explicit creation. Its ticket stays in memory and is discarded
  when the invitation closes.
- A device-only Keychain item holds the session for this API base. Context
  validation or refresh must confirm the saved user before opening its store.
  Rotation replaces the item. A rejected session clears it. An outage keeps it
  for retry without exposing an unverified account.
  Once verified, a local account stays open through a renewal outage. The
  client retries after 30 seconds or on activation. Protected playback checks
  credential expiry before preparation and again before consuming the file.
  Explicit rejection ends the account scope even when the refresh had time left.
- The API base and Backend user ID scope local data. Sign-out removes the local
  credential, ends account work and attempts server revocation. Unconfirmed
  revocation is reported. Account changes leave local playback intact.
- Band membership, invitations and creation belong to #10. Source links, codes
  and availability belong to #3. A missing consumer gives no evidence of an
  empty library or denied access. Band grants require Relay authorization and
  current membership, with independent personal access preserved on withdrawal.
  No public directory or guessed Relay download URL is presented.

## Reproduce

Use a disposable app container. Launch, close before choosing, relaunch,
skip, then relaunch again. Expect the invitation only on the first two opens.
Check Account from Home while a local file is playing. Cancel Apple sign-in,
then retry. With a provisioned device check both a bound method and an unbound
method, explicit creation, restart, rotation, offline retry and sign-out.
Open a second window during sign-in and verify a single interactive owner.
Repeat with Reduce Motion, large text, dark appearance and Greeting Sound off.

Run `./apple/bin/verify` for the macOS suite. Set the test process environment
variable `CHORUS_IDENTITY_TEST_URL` for the optional live challenge test. It
requests a single-use challenge without sending a proof or creating a user.

## Native captures

[Watch the iPhone recording](first-hello.mp4), [watch the iPad greeting](first-hello-ipad.mp4) or [inspect the iPad dark layout](first-hello-ipad.png).
These captures use revision `a896f75` on iOS 18.3 simulators. The iPad log recorded one Gather start. Both videos are silent. The iPhone recording
cuts idle time and shows the invitation, system Apple Account requirement,
dismissal, skip, Home and later account entry. The simulator had no signed-in
Apple Account. No proof exchange or account creation is implied.

### Review recordings

On iPhone 16 Pro Simulator (iOS 18.3), application revision `1a373ec` shows
the [standard Tilted transition](hello-standard.mp4) and
[Accessibility Large with Reduce Motion](hello-accessible.mp4).
Both silent clips trim launch idle time and hold the last frame for one second.
The system Continue with Apple control requests a challenge on activation.
These clips show layout and movement only. Gather playback and successful
authentication cannot be inferred from them.

Revision `1b6b9b5` limits tap recognition to the greeting. After a persisted
skip and relaunch, Home → Account → Continue with Apple reached the
[system Apple Account requirement](apple-account-required.png) against the
local Backend. Closing it restored the account controls. The macOS suite
passed 45 tests including the live challenge. Credential issuance, proof
exchange, creation and device Keychain persistence still need a provisioned
device and a compatible Backend audience.
