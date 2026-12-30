# Repeats under load, on the final code

Two busy processes at `nice -n 19`, started by the runner and stopped by exact PID (`repeats-runner.txt`,
`repeats-browser-runner.txt`), on a machine that other sessions were loading too (1-minute load 5 to 26).

## How it is known that each repeat executed the tests

sbt 2 can serve cached results, so this was checked first: two `testOnly` of one spec in one session printed two ScalaTest runs,
each with its own `Run completed in` time and its own log lines with later timestamps. Each backend repeat is one `testOnly`
(a fresh forked JVM), in sbt sessions of 10, and is counted from its `Run completed in` line and its `Tests: succeeded` line.

## Backend: 420 runs

| test | spec | runs | failed runs | seconds per run (min / mean / max) |
| ---- | ---- | ---- | ----------- | ---------------------------------- |
| D1 S3 | S3ObjectSourceConfigEditSpec | 50 | 0 | 4.9 / 5.9 / 9.6 |
| D1 GCS | GcsObjectSourceConfigEditSpec | 50 | 0 | 5.9 / 7.6 / 9.8 |
| D4 | OAuthTokenClientSpec | 50 | 0 | 3.1 / 3.5 / 4.4 |
| D7 | SqlTlsPostgresSpec | 50 | 0 | 3.6 / 3.9 / 4.3 |
| D10 | SqlHostSeamSpec | 50 | 0 | 0.7 / 0.8 / 0.9 |
| D10 | SqlConnectorRebindingSpec | 50 | 0 | 1.4 / 1.5 / 1.6 |
| D8 | SqlRowReaderSpec | 20 | 0 | 11.6 / 11.7 / 11.8 |
| D9 | WideRowRunSameHashSpec | 20 | 0 | 11.1 / 12.3 / 14.6 |
| D2 | SchemaHoldSpec | 20 | 0 | 11.4 / 11.7 / 12.0 |
| D3 | WebhookSigningSecretSpec | 20 | 0 | 16.0 / 18.4 / 22.3 |
| **D6** | **WebhookSigningSecretBodySpec** | **20** | **3 (4 cases)** | 28.7 / 32.8 / 37.9 |
| D5 | OutboundHeadersNotQuotedSpec | 20 | 0 | 11.9 / 12.7 / 13.8 |

R2's excess ratio over the 20 `widerow` runs was 0.04 to 0.09, all on the fast path (`repeats-widerow-ratios.txt`).

**D6 did not pass, and is not fixed here**: see `d6-repeat-failures.txt`, `d6-probe.txt` and `d6-continue-probe.txt`. The server
resets the connection with no answer at all when it sees the request's sending side end or fail before its answer is ready.
That is product behaviour, parked for the owner. The row above ran the change to the test that has since been removed; the
spec is as on main.

## After the meter change

WideRowRunSameHashSpec, 20 runs under two load processes: 0 failed (`repeats-meter.txt`). Ratios (min / mean / max): R1
-0.13 / -0.01 / 0.12, R2 excess 0.03 / 0.04 / 0.07, control run 0.19 / 0.22 / 0.24, control read 0.04 / 0.05 / 0.06.
The D9 row and the R2 figures above, and `r2-noise.md`, were taken with the old meter (process CPU).

## Browser: 45 runs, 2 workers

| case | runs | failed |
| ---- | ---- | ------ |
| "+ lane step: Discard restores the saved pipeline with no request" | 20 | 0 |
| the other five desktop Discard cases, 5 each | 25 | 0 |

Raw: `repeats-browser-lane.txt`, `repeats-browser-others.txt`.
