## Why

`RowCapRunSpec` "the large-read permit should be held from before the first page request until the rows exist, one permit per read (R6/M11 order)" fails intermittently on CI with `2 was not equal to 1 (RowCapRunSpec.scala:162)` — two `RELEASED` events where one is expected. It has failed on main (run 47073482806) and on at least one unrelated PR, so it costs reruns and erodes trust in a test that guards HEL-1012's large-read permit semantics. The root cause is not yet confirmed.

## What Changes

- Confirm the root cause with a recorded probe: either a test race (an asynchronous `RELEASED`/`ACQUIRED` from another test landing in the shared request `log` after this test's `log.clear()`, or this test's own `RELEASED` landing late) or a real double acquire/release of `LargeReadGate`'s permit.
- If a test race (expected): make the spec deterministic so the M11 order test no longer depends on the timing of another test's async events, without weakening what it asserts (exactly one ACQUIRED, exactly one RELEASED, every page request strictly between them). The test title stays byte-identical.
- If a real permit defect: fix `LargeReadGate` / its call site with a red-first test and mutations; HEL-1012's semantics (one per-instance permit held across every page and retry of one read until the rows exist) are preserved.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. A test-race fix changes no product behaviour; `.openspec.yaml` sets `skip_specs: true`. If the probe instead proves a permit defect, the fix restores the behaviour already specified by HEL-1012 (no requirement change); this proposal is revisited if that is not the case.

## Impact

- `backend/src/test/scala/com/helio/services/pipelines/RowCapRunSpec.scala` (the `recordingGate` wrapper and the "the large-read permit" block).
- Possibly `backend/src/test/scala/com/helio/testsupport/PagingRunHarness.scala` (shared `log`), only if needed.
- Production code (`LargeReadGate`, `RestApiConnectorDriver`) only if the probe proves a defect.
