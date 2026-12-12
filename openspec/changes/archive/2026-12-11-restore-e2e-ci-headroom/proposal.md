## Why

The e2e CI matrix runs 8 legs under a 25-minute job timeout, and the e2e-ci-sharding spec requires the slowest leg to
finish within 20 minutes. Measured over the 25 most recent main runs (264 legs, CPU model from each leg's runner
record), runners with AMD EPYC 7763 CPUs carry 17% of legs. They account for 10 of the 11 legs cancelled at 25 minutes,
34 of their 35 green legs ran over 20 minutes (one more 7763 leg failed), and 27 of 33 run-attempts had at least one 7763 leg. On 2026-12-11 three
main runs needed reruns (48793309105, 48854048740, 48880871132) with no failing test. HEL-2074 showed that regenerating
weights alone cannot restore headroom. Evidence: `.concertino/runs/HEL-2087/evidence/.concertino/scratch/HEL-2087/planning-measurement.md`.

## What Changes

- The e2e CI matrix goes from 8 to 12 legs (owner ruling 2026-12-11, `legs-12`, recorded as `escalation.answered` in
  `.concertino/runs/HEL-2087/events.jsonl`). `timeout-minutes` stays 25. Every site that states the leg count is
  updated with it: the matrix and `max-parallel`, `DEFAULT_E2E_LEGS`, and the comments and docs that state the count.
- `e2e/shard-weights.tsv` is regenerated from recent 8-leg main runs (`weights --legs 8`) so the specs merged since
  HEL-2074 (HEL-2029 backgrounds, HEL-2048, HEL-2035) carry measured weights instead of the median default.
- Per-leg cost is profiled (setup steps and the slowest specs). A cut lands only if every test keeps its assertions and
  intent; no test is weakened, skipped or deleted.
- Before and after leg tables per CPU class, from main runs (before) and at least 5 counting PR CI runs of the change
  (after), with every leg's CPU model.

## Capabilities

### New Capabilities

### Modified Capabilities
- `e2e-ci-sharding`: the headroom requirement records the owner's 12-leg ruling, and leg-count measurements report
  leg wall time per runner CPU class and name the slowest class seen.

## Impact

- `.github/workflows/ci.yml` (the `e2e` job's matrix, `max-parallel` and comments only; the `frontend` and
  `frontend-jest` jobs are not touched).
- `scripts/e2e-shard/reports.mjs` (`DEFAULT_E2E_LEGS`), the e2e-shard selftest, `e2e/shard-weights.tsv`,
  `e2e/README.md`, `playwright.config.ts` comment, `MISTAKES.md`.
- A run starts 23 jobs instead of 19; with a 20-concurrent-job cap about 3 short jobs queue for 1-3 minutes.
- No app code, no migration, no backend change.
