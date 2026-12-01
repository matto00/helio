## Why

The ER1-overlapping test in `InsightRenderServiceSpec` failed main CI twice (attempt 1 of runs 46598503208 and
46611088988). Both failure logs show render 1 read run 1's data (amounts 10, 20, sum 30), as intended. The assertion
`user should not include "222"` matched a random Output UUID in the prompt (`...-9222-...`, `...c0c222`), not run 2's
value. The 600 ms `TimeoutException` WARN comes from a different test and also appears in the passing reruns. The
same whole-prompt substring check makes the spec's positive `include("222")`, `include("600")` and `include("902")`
assertions able to pass vacuously, so they may miss a real catch-up defect.

## What Changes

- Confirm the root cause with a probe that reproduces the failure deterministically (a prompt whose ids contain the
  sentinel digits), before any test edit.
- Replace whole-prompt substring assertions in `InsightRenderServiceSpec` with assertions on the parsed data values
  inside `<insight_data>` (for example the cited `amount` values), so ids and timestamps can never satisfy or violate
  them.
- Show by mutation that the rewritten assertions still fail when the ER1 catch-up or the render-reads-committed-data
  behaviour is broken.
- Prove determinism with repeated runs under bounded CPU pressure.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None (test-only; `skip_specs: true`).

## Non-goals

- No production code change. If the probe shows a real production race, that is escalated, not fixed here.
- No timeout change: the 600 ms render-timeout test is unrelated to this failure.
- Editing the driver's known-flake list (held outside this repo); the lane reports the removal.

## Impact

- `backend/src/test/scala/com/helio/services/insights/InsightRenderServiceSpec.scala` (and, if a shared helper fits
  better, the insight test fixture in the same package).
