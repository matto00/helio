# Files modified

- `backend/src/test/scala/com/helio/api/routes/assistant/ConverseRequestTimeoutSpec.scala` -- stand-ins rescaled to 4 s / 6 s / 10 s with their delays and bounds; setup calls go through a second, 20 s binding; `beforeAll` primes the converse path once
- `backend/src/test/scala/com/helio/testsupport/ConverseSocketHarness.scala` -- `bindApi` takes a per-binding request-timeout; setup replies fail with status and body

## Root cause and probe

- **Root cause:** test layer. The spec's first request (a setup create) was served cold under the spec's 2 s request-timeout, in a forked JVM sharing CPU with the other fork.
- **Probe:** temporary logging in the spec and harness, `taskset -c <set>` with `-XX:ActiveProcessorCount=4`, the two suites in CI's shard-1 groups.
- **Probe output:** `probe-timings.txt`, `probe-stats-and-stacks.txt`; red reproduction `red-cpu0-run1.txt`, `red-cpu0-ratio.txt` (5/5).

## Margins

- Final scale: every margin met over 16 runs (`split-cpu0-rescaled.txt`). The one slow run seen at the 2 s scale was not reproduced; its cause is unknown (design.md "Fix and margin verdicts").
- Large raw logs of the green and setup-mutation runs: `/home/matt/Development/helio/.concertino/runs/HEL-2251/evidence/` (`green-cpu0-run1.txt`, `mutation-setup-2s-run1.txt`, `green4s-cpu0-run1.txt`, `mutation4s-setup-cpu0-run1.txt`).
