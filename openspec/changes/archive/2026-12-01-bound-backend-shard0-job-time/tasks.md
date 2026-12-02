## Standing Constraints

## 1. ### Backend -- red evidence first

- [x] 1.0 Dumps (`PRUNE_SBT_CAS_DUMP_DIR`) and phase output go only under the main checkout's .concertino/scratch/HEL-1926/; keep the 1.2 per-phase lines in the shipped script so the PR canary reports them

- [x] 1.1 Re-run the timing extraction (deduped by job name + started_at + completed_at) for >= 5 recent main runs and the cancelled PR runs; commit `evidence/before-timings.txt` (+ the extraction script as `evidence/extract-backend-timings.py`) before any workflow or script edit
- [x] 1.2 Add per-phase seconds to `scripts/ci-prune-sbt-cas.sh` output and an opt-in `PRUNE_SBT_CAS_DUMP_DIR` list dump; no behavior change
- [x] 1.3 Compile the worktree backend locally (sbt -J-Xmx3g, nice -n 19); run base and 1.2 scripts in `report` mode on the same input; commit additive-only diff check, identical summary counts and the phase breakdown as `evidence/prune-phases-before.txt`

## 2. ### Backend -- fix

- [x] 2.1 Rewrite the dominant prune phase(s); compare `PRUNE_SBT_CAS_DUMP_DIR` dumps of the 1.2 commit vs the rewrite in `report` mode on the same input (byte-identical); commit `evidence/prune-equivalence.txt` with timings before vs after
- [x] 2.2 Move "Selftest sbt hang diagnostics" from shard 0 to shard 3 and update every reference found by grep
- [x] 2.3 Packing check (design D4): per-shard JUnit sums vs LPT prediction for >= 3 main runs; commit `evidence/shard-packing.txt`; regenerate weights only past the 10 % threshold
- [x] 2.4 Raise backend `timeout-minutes` 15 -> 16 with the D3 reason and rewrite the budget comment from the new measurements

## 3. ### Tests

- [x] 3.1 `npm run selftest:ci-prune-sbt-cas` and `npm run selftest:ci-sbt` pass; any CI check scripts touched pass their selftests
- [x] 3.2 Add a selftest fixture: a link to a `sha256-<hex>-<n>`-named file OUTSIDE v2/cas; then mutate (drop the CAS-dirname check), show red, restore; record in `evidence/prune-equivalence.txt`
- [x] 3.3 After the PR's CI run, extract per-shard timings into `evidence/after-timings.txt` and verify every leg meets design D3's headroom, including the explicit budget: the rewritten prune <= 45 s on every CI leg (shard 3 on a PR carries prune + selftest)
