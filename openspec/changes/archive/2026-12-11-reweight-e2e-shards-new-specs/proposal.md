## Why

Main CI's e2e legs are running near or past their 25-minute job limit again (e2e (6) timed out on 0c65851a6, run
48733750326; legs ranged 16-25 min). Spec files merged after HEL-2067's regeneration (e1b5d362b) have no row in
`e2e/shard-weights.tsv`, so `scripts/e2e-shard.mjs` weights each at the median and the longest-processing-time-first
partition is skewed. The owner ruled on 2026-12-11 to regenerate now rather than wait for five runs per new spec.

## What Changes

- Regenerate `e2e/shard-weights.tsv` with `node scripts/e2e-shard.mjs weights --list <list.json> <runDirs>` from the
  Playwright JSON artifacts of the most recent main `ci.yml` runs with all 8 e2e legs green (no hand edits).
- Record before/after `plan` leg totals and defaulted-spec counts, and which runs fed each new spec's weight.
- Add `outputKind` (HEL-2048) to the CLAUDE.md `GET /api/dashboards/:id/panels` entry, one entry only.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None: no requirement text changes (`skip_specs: true`). This does not imply compliance: the change is subject to
`e2e-ci-sharding`'s "shard balance is measured in CI" (partly met, gaps disclosed in design D7) and does not meet its
"legs keep headroom under the job timeout" 20-min line, which main already misses (design D8, follow-up at Delivery).

## Impact

- `e2e/shard-weights.tsv` (data only), `CLAUDE.md` (one API entry).
- CI e2e leg assignment changes; no test, script or workflow code changes.

## Non-goals

- Changing `scripts/e2e-shard.mjs`, the leg count, the job timeout, or any spec file.
- Weighting HEL-2029's specs (not merged; they default to the median until a later regeneration).
- The `.github/workflows/ci.yml` frontend job (HEL-2076).
