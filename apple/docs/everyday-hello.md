# Everyday Hello

Open Home on a clean install with an idle audio route. The file button should
work throughout. The system launch screen stays unchanged. The greeting lives
in a noninteractive window overlay independent of navigation and playback.
On portrait iPhone the character sits above the wordmark. Other layouts use
a horizontal lockup. The resting mark appears while the route prepares, then
the whole layer fades into the live client. A tap passes through to the app.

## Reproduce the prototype

[Watch the silent iPhone 16 Pro simulator capture](everyday-hello.gif) from
`aaf0bd8` on iOS 18.3. The clip starts just before the first app frame and
ends on Home. The brand terms below apply to the mark in the recording.

Run the Chorus scheme on a disposable simulator with a fresh app container.
For repeat takes, remove only that test installation and run again. Use the
built-in screen recorder for motion. Simulator video may omit audio. To audition
the exact local asset separately, run `afplay Chorus/Media/Gather.wav` from
`apple/`. For a combined preview, run the app with silent mode off.

- Quit and immediately relaunch. Home should appear directly, even after process
  recreation. Wait at least 30 minutes away for a new encounter.
- Toggle **About Chorus → Greeting Sound** off, return to Home and leave the app.
  At the next encounter the visual remains. Reduce Motion keeps only a fade.
- Repeat offline, during playback, and with headphones and silent mode on device.
  Inspect Application logs for the decision. “Gather started” means the player
  accepted play, which does not establish acoustic output.
- Test a second window while the first is active. Only one window can present.
  Changing navigation or beginning playback cancels the greeting.

## Ownership and policy

ApplicationScope owns one EverydayHello. Each scene registers its active state
by UUID. The last departure and first activation checkpoint local wall time.
Missing state permits a first greeting. Corrupt or future state suppresses once
and repairs on a valid checkpoint. If the process is killed while active without
a departure callback, only the activation checkpoint is available.

The current client has no practice or shared-session controller. Future owners
must include those states in the continuing activity predicate and dismiss on
activity start. URL and web activity callbacks cancel a pending presentation.
New intent routes should signal targeted entry before routing. A late callback
can cancel an ongoing presentation but cannot retract frames already displayed.

Gather uses a separate short-lived AVAudioPlayer. iOS uses ambient mixing and
checks for competing audio. macOS skips sound on a busy or unknown output.
If preparation misses the 350 ms budget, visuals run alone. The animation uses
monotonic elapsed time and never extends the launch screen.

## Original assets

The Swift implementation and offline synthesis code are covered by Apache-2.0.
The provisional Sound Blob contour and Gather recording are separate brand
assets under the [repository notice](../../NOTICE). They may be used locally
for development and testing and distributed only in official Chorus releases.
Other distribution requires prior permission from Amon Labs. Regenerating the
same asset does not change these terms.

The app draws the contour locally and bundles the original synthesized cue.
It uses the system rounded font at runtime. No external fonts, samples, artwork,
private build inputs or network requests are required.

The provisional D4, F♯4 and A4 voices overlap for a 780 ms cue. Gather.swift
defines the onsets used by both the motion score and the offline generator.
Regenerate from `apple/` after changing the score or synthesis.

```sh
swiftc Chorus/Media/Gather.swift tools/Gather/main.swift -o /tmp/chorus-gather
/tmp/chorus-gather Chorus/Media/Gather.wav
```
