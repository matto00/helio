# Changed files

- `backend/project/TestShards.scala` — a suite with no row weighs the nearest-rank 75th percentile (`defaultWeight`)
- `backend/project/test-suite-weights.tsv` — regenerated from eleven `main` runs; no hand-added rows
- `e2e/shard-weights.tsv` — regenerated from 57 `main` runs with `--list` and `--legs 14`
- `scripts/e2e-shard/partition.mjs` — the same 75th percentile default for specs
- `scripts/e2e-shard/reports.mjs` — `defaultE2eLegs()` reads the leg count from `ci.yml`
- `scripts/e2e-shard.mjs` — uses and exports `defaultE2eLegs`
- `scripts/e2e-shard-selftest/partition-cases.mjs` — percentile cases
- `scripts/e2e-shard-selftest/report-cases.mjs` — derived leg count, and mutated-workflow cases
- `scripts/check-ci-backend-selftest-leg.selftest.mjs` — numbers taken from the workflow
- `.github/workflows/ci.yml` — 17 e2e legs and 6 backend legs (`max-parallel`, last-leg condition), and their comments
- `e2e/README.md` — default weight and leg-count prose
- `playwright.config.ts` — comment only
- `MISTAKES.md` — points to the `ci.yml` blocks for both leg counts
