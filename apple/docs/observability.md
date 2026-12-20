# Apple client observability

The client records `love.amon.Chorus` OSLog operation intervals for account transitions, store opens, audio preparation, the first valid render proxy after a play request, seek, output recovery, and verified rendition preparation. Each resource transfer and integrity check has its own interval. Outcome logs omit account identifiers, asset identity, URLs, credentials, titles and content. MetricKit receives reports in the app process where supported and acknowledges payload counts only.

## Inspect signposts

1. Run Chorus on a supported Apple device and open a local audio file. In Instruments, record the Chorus process with the Logging template and add the `os_signpost` instrument.
2. Play, seek, pause and stop. For resource operations, use the current rendition preparation tests or an authorized resource consumer when available. Inspect the `Operations` category under `love.amon.Chorus`.
3. The `Playback request to first render proxy` interval ends at the first observed valid player-node anchor or an explicit terminal outcome. The sampling interval and engine clock affect its duration. Acoustic output and latency require physical measurement.

The equivalent command-line capture is:

```sh
xcrun xctrace record --template Logging --instrument os_signpost \
  --attach Chorus --time-limit 15s --output /tmp/chorus.trace
xcrun xctrace export --input /tmp/chorus.trace --toc
xcrun xctrace export --input /tmp/chorus.trace \
  --xpath '/trace-toc/run[@number="1"]/data/table[@schema="os-signpost-interval"]'
```
