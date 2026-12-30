## Why

Eleven tests fail now and then. In one night they turned main's CI red three times and cost reruns on two PRs. The owner
decided on 2026-12-29 that they are fixed before new features.

## What Changes

- Ten of the eleven tests get their cause removed, in test and test-support code only. The eleventh,
  `WebhookSigningSecretBodySpec` (design D6), is not fixed and stays as on main: under load the server closes a cut-off or
  badly framed request without any answer, which is product behaviour, parked for the owner.
  - tests that read a value another thread is still writing wait for the event that ends the writing;
  - the shared log capture (`RootLogCapture`) becomes safe to read while other threads log, and can stay open for a spec;
  - tests that share a marker or connector id with the test before them get their own, and a last test in each spec that
    guards a secret catches a leak that arrives late;
  - a port pair is taken in an order, and on an address, that cannot collide;
  - the wide-row CPU probe subtracts an ordinary twin, and the CPU meter of the same-hash specs leaves the collector's and
    compiler's threads out, so other work of a full process does not count;
  - the browser test waits for the saved preview before it edits (design D11).
- For each test: the red run on the planted cause, the red run on the product fault it guards, and the count of repeated
  runs under load are saved with the change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. No requirement of the product changes (`skip_specs: true`).

## Impact

- `backend/src/test/scala/**` (the specs, `RequestCpu`, `JvmThreadCpu`, `RootLogCapture`, `FakePgTlsServer`, `FakeStreamingJdbc`, a port-pair helper),
  `e2e/support/hel1684-draft-structural/`.
- No product code, no migration, no API, no dependency.

## Non-goals

- `hel1681-refresh-control` (HEL-2333) and every other listed flake.
- Any product change. The extra read after Discard (design D11), the close without an answer (D6) and the close of a SQL
  result before its connection is aborted (D8) are reported, not fixed.
- Longer timeouts, retries, CI rerun rules.
