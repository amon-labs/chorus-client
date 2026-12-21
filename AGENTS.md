# Working on Chorus Client

## Before you start

Chorus has independently built native clients. Read the relevant Issue or PR and the platform's [development entry point](README.md), check the current branch and existing work, and consult the architecture guide or applicable available skills when useful. Contributors should be able to build and work from this repository with its documented prerequisites.

Optional, ignored `AGENTS.local.md` files can describe machine setup and personal tools. Read the root extension first, then the relevant platform's extension if present and not already supplied. Keep private resources in `.local/`. Local setup must respect shared correctness and security constraints, and must not be required by public builds or tests.

## Working with the code

Reuse the native project's existing components, dependencies and checks. Share facilities where the responsibility is genuinely common. Before an architecture change, settle ownership, identity, authority, lifecycle and interfaces. Keep changes scoped to the affected client.

Backend owns account, Band and Session authority and the wire contract. Relay owns music-source delivery and entitlement. Band membership and a personal Relay relationship are independent; leaving a Band must preserve valid personal entitlements. Account revocation ends account-owned work; navigation and collaboration failures must not interrupt unrelated personal playback. Revalidate external intents against the active account and resource authorization.

## Before delivery

Decide whether the change introduces a capability, important protocol integration or architectural evolution. If so, increment the affected platform's minor and update its milestone. Minor is unbounded; only the maintainer decides major. Fixes and routine maintenance keep the current minor.

Run the relevant platform checks (`./apple/bin/verify`, `./android/bin/verify` or `./desktop/bin/verify`) and record what actually ran, on which revision and environment, with any limitations. Keep the contribution focused, and link the PR to its Issue when applicable.
