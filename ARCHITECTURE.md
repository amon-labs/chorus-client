# Client communication and coordination

Start with the owner of a decision. Use the [Apple](apple/ARCHITECTURE.md),
[Android](android/ARCHITECTURE.md) and [Desktop](desktop/ARCHITECTURE.md)
guides for execution boundaries and current implementations. These rules apply
across clients. The admission checks below describe future consumer work.

## Delivery decisions

| Meaning | Contract | Current example |
| --- | --- | --- |
| Command | Address one owner. Return the outcome to the caller. Reject conflicting work explicitly or define replacement. | Apple account activity rejects overlap. A newer play intent supersedes preparation. |
| Query | Read an authorized snapshot. Include revision or validity when combining asynchronous reads. | Android playback and clock snapshots |
| State | Late observers obtain current state. Coalesce intermediate values. Read again after suspension. | Observation, StateFlow |
| Transient hint | Scope to interested listeners. Bound pending values per listener or document acceptable loss. No replay to new listeners. | Apple completion revision, Android tab reselection |
| Required domain change | Order within an authoritative stream only. Deduplicate by contract identity. On loss, invalidate dependent state and recover before applying more deltas. | Relay catalog integration will need a checkpoint per Source. |
| Musical phase | Sample a valid timeline at presentation cadence. Skip expired beats. | Apple playback epoch, Android MusicTimeTracker |

A command can succeed without a listener. A hint cannot acknowledge a command.
Choose queue capacity from what a consumer can recover. A full work queue
requires backpressure or explicit rejection outside the audio callback. A
bounded shared buffer alone cannot guarantee independent delivery.

## Ownership and cancellation

The process owns shared execution. A window owns presentation and its interest
in work. A playback owner may outlive a window. An account instance owns its
store, credentials and authorized work. An activity may overlap other interests
and release them independently. Bridge only typed, authorized values between
owners. Navigation failures and Band changes leave unrelated personal playback
and valid Relay entitlements intact.

1. On replacement, revoke the old instance before awaiting cleanup. Cancel its
   work and drain access to owned storage before reopening it.
2. Check instance identity and the relevant intent, connection or timeline
   generation after suspension at the point of publication. Returning to the
   same account ID does not revive its old instance.
3. Cancel down the ownership tree. A consumer leaving shared work withdraws
   only its demand. Guard late results even when cancellation was requested.

Desktop's child tokens make cancellation direction explicit. Apple's play
intent illustrates why cancellation alone cannot fence results. Android's
current snapshots let slow readers recover without consuming a history.
These properties transfer between clients without a common bus or runtime.

## Admission checks for future consumers

**Resources and durable intent.** Start with Apple's account-local
RenditionResourceStore flights keyed by identity and digest and Android's
DeviceMediaCache retention distinction. Share an attempt only for compatible
authorization, exact content and validation. Test two consumers, withdrawal of
one, promotion to playback without a second transfer and revocation during
validation. Measure buffer pressure and deadline slack before assigning
network, disk, decode or memory budgets. Bound speculation, yield at safe
boundaries and test offline progress under contention. Hedge only eligible
sources with measured benefit, cap races and cancel losers. Reconcile explicit
offline intent after restart against entitlement and validated bytes. Cache
presence alone proves neither permission nor durable intent.

**Time.** Wall time records dates. Monotonic time measures elapsed intervals.
Audio render time schedules sound. Confirmed media position anchors projection.
Tempo, meter and recording alignment map media to musical phase. A requested
seek is provisional. Re-anchor across seeks, loops, stalls, rate or route
changes and wake. Test UI stalls independently of native click scheduling.
Keep rendered, estimated audible and presentation positions distinct. Measure
latency and uncertainty before claiming accuracy. Independent metronomes need
their own anchors. Expire remote anchors when clock mapping becomes uncertain.

**Awareness.** Share native observations by compatible demand and release
unused interests. Preserve provenance, age and unknown status. A network path
does not establish endpoint health, authentication or freshness. Reassess on
wake and reconnect. Test flapping paths with separate playback and sync
decisions. Debounce reversible choices only, never revocation. Presentation
receives minimal permitted context and cannot control playback by feedback.

**Remote recovery.** Backend owns account, Band and Session decisions. Relay
owns source access and delivery. Review Backend's
`contracts/band/v1/README.md` (vocabulary) and
`contracts/relay/v2/interop/README.md` with Relay's
`contracts/relay/v2/CONSUMED.md` before integration. A catalog cursor is opaque
and Source-local. Commit it with the applied page. Starting at the retained feed
beginning cannot establish a complete snapshot. Require an authoritative
rebuild path before claiming gap recovery.

Aggregate interests only for matching endpoint, principal, scope, filter and
delivery semantics. On reconnect, authenticate, reconcile live interests and
fence old subscriptions. Track readiness separately from data freshness.
Test duplicates, gaps, revocation, lost responses and independent endpoint
outages. Distinguish transport receipt, acceptance and final outcome. Reconcile
unknown mutations or retry with contract-supported idempotency. Bound retries
per endpoint with jitter and respect server guidance. Keep local playback
autonomous. Never forward local messages automatically.

**Diagnostics.** Use owner snapshots and native logging outside render work.
Separate operation identity, trace, scope generation and timeline epoch.
Link shared attempts to each demand. Count lag, recovery, cancellation and
stalls with bounded labels. Exclude secrets, URLs and private content. Require
redaction and user review for export.

Capture occurrence time and safe operation context at the producer. Bound
field sizes and formatting cost there. Ordinary coordination must never wait
for a sink or for buffer space. Deliver asynchronously, cap queued records
and retention, and count overload drops without recursively logging them.
Isolate write failures from domain results, cleanup and subsequent records.
Keep native timing probes at the measured boundary. Audio render callbacks
must never enter the ordinary logging pipeline.

Drain only within a fixed budget where the process owns an orderly exit.
Termination can lose diagnostics. No correctness decision depends on delivery.
Verify a stalled sink, saturation, and failure with controlled tests. Document
which limits the client enforces and which remain platform-managed.

**Overload and pressure.** Filter at the source where supported. Limit routine
traffic so a DEBUG/INFO burst leaves room for warnings and errors. Preserve
FIFO for admitted records and reject even severe arrivals at capacity. Never
fall back to synchronous delivery. Severity describes the condition. A normal
recovery or scheduling choice can still matter for diagnosis. Preserve its
reason and outcome in the owner's bounded state when needed, without raising
severity just to win admission.

Expose capacity, pending work, admission losses by level and observable write
results through a local snapshot readable while the sink is stalled. Keep
labels fixed. Distinguish filtered events, rejected records, failed writes
and successful sink returns. Downstream persistence and loss may be unknown.
Concurrent counter samples need not form a transaction.

**Decision Observability.** Significant coordination decisions, such as
scheduling promotions, source hedging, recovery actions, and cache
invalidation, should provide bounded structured diagnostics covering the
relevant inputs, the chosen action, the reason, and the resulting outcome.
Expose these decisions through owner snapshots or bounded sinks without
blocking audio rendering or domain messaging. Diagnostic events must remain
bounded in size, rate, and retention to prevent diagnostic pressure from
degrading core coordination.
