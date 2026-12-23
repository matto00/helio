## Why

HEL-2221's same-hash CPU probes assert that one request over 16,000 same-hash names costs at most a fixed 600 ms of
process CPU. Process CPU on a shared 4-vCPU CI runner (two forked test JVMs at once, SMT siblings) runs up to 3 times the
local figure: `DraftSaveSameHashSpec` measured 1350/890/710 ms on PR #1567 twice and failed a PR that never touched
draft save. A fixed ceiling cannot be both red on the quadratic code and green on every runner.

## What Changes

- `RequestCpu` (test support) gains a same-run baseline: the CPU of building a hashed map of the same 16,000 names,
  measured in the same test, interleaved with the request runs. Each probe asserts the request costs at most 0.8 of
  that baseline, so code that still builds even one hashed map of the names fails, as `request-name-limits` states
  ("far less CPU than building a hashed map of those names"). A slower or busier runner slows both sides alike.
- `RequestCpu.BudgetMs` is removed; its five users (DraftSave, DraftPreview, Proposal, Step and Source same-hash specs)
  move to the baseline comparison. `DraftSaveSameHashSpec` gets the warm-up request its siblings already have.
- Every changed assertion is shown red on the pre-HEL-2221 code and by a recorded mutation per probe (a TreeMap branch
  off, or one hashed map of the names built before the refusal), and green on the current code with headroom, under
  idle and loaded local runs and on two PR CI attempts.

## Capabilities

### New Capabilities

### Modified Capabilities

None: the canonical `request-name-limits` requirement is unchanged; only its tests stop depending on runner speed.

## Impact

Test code only: `backend/src/test/scala/com/helio/testsupport/RequestCpu.scala` and the five specs named above. No
production code, schema, API or migration change.

## Non-goals

- Changing `MaxSameHashNames` or any refusal (production limits).
- HEL-2249 (DataSourceRoutesRowsAppendSpec in the sources route package), unless it proves to share a cause.
- `CpuTime`-based thread-CPU comparisons from HEL-2212 (already a same-run ratio).
