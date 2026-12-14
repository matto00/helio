## Standing Constraints

(none promoted yet)

## 1. Runs

### Data
- [x] 1.1 `cd frontend && nice -n 19 npm ci` (and root `npm ci` if needed); capture `plan 14` before into `plan-before.txt` (change dir).
- [x] 1.2 Bounded poll (D3) of 49324600840 and 49331857831; record each outcome.
- [x] 1.3 Download `playwright-json-shard-*` for every D1 run into the main checkout's `.concertino/scratch/HEL-2131/art/<runId>`; confirm 14 reports per run, no duplicates.

## 2. Weights

### Data
- [x] 2.1 Generate `list.json` (`--project=dev`, worktree tree) into `.concertino/scratch/HEL-2131/`.
- [x] 2.2 Regenerate `e2e/shard-weights.tsv` with `weights --list`; save stderr as `weights-stderr.txt` in the change dir.
- [x] 2.3 Capture `plan 14` after into `plan-after.txt`; confirm spread <= 15 s (escalate otherwise, D5).
- [x] 2.4 `evidence.md`: runs used and dropped (with reasons), before/after leg table and spread, defaulted list before/after, per-spec sample counts (D4), files edited after 3306a9a56 with per-run sums, the hel1578/hel1392 before/after weights, residuals.

## 3. Profile and checks

### Tests
- [x] 3.1 Run the e2e-shard selftest green (`node scripts/e2e-shard.selftest.mjs` or its npm script). Output: `selftest.txt`.
- [x] 3.2 `profile.md` per D6/D7 (before set from D1 runs; per-leg median/max job and Run e2e step; imbalance; per-CPU-model table; 20-min line per run; gaps stated).
- [x] 3.3 Commit; after the PR opens, append the PR CI leg times (indicative after sample) to `profile.md`.
- [ ] 3.4 After each merge from main (D8): regenerate `list.json`, re-run `plan 14`; for any newly defaulted spec with a first-attempt-green main run, add that run and regenerate (re-capture plan-after, spread, evidence); name any remaining defaulted spec as a residual with its merge base.
