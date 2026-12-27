# Changed files

- `backend/project/TestShards.scala` — a suite with no row weighs the nearest-rank 75th percentile (`defaultWeight`)
- `backend/project/test-suite-weights.tsv` — regenerated from eight `main` runs; no hand-added rows
- `e2e/shard-weights.tsv` — regenerated from 54 `main` runs with `--list`
- `scripts/e2e-shard/partition.mjs` — the same 75th percentile default for specs
- `scripts/e2e-shard/reports.mjs` — `defaultE2eLegs()` reads the leg count from `ci.yml`
- `scripts/e2e-shard.mjs` — uses and exports `defaultE2eLegs`
- `scripts/e2e-shard-selftest/partition-cases.mjs` — percentile cases
- `scripts/e2e-shard-selftest/report-cases.mjs` — derived leg count, and mutated-workflow cases
- `.github/workflows/ci.yml` — comments (leg-count source, backend figures); second commit: 17 e2e legs
- `e2e/README.md` — default weight and leg-count prose
- `playwright.config.ts` — comment only
- `MISTAKES.md` — points to the `ci.yml` block for the e2e count
