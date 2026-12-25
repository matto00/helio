## Standing Constraints

(none promoted yet)

## 1. After-profile

### Data
- [x] 1.1 Confirm the 44 runs: attempt 1, `success`, push on main, 14 reports and 14 runner records each. Confirm set A is strictly consecutive in the full list of main runs.
- [x] 1.2 `profile.md` (design 2, 6): sets A and B against HEL-2131's before-profile, per-CPU tables, slowest leg per run, same-spec CPU factors, CPU-corrected leg loads of the old and new plan, the 20-minute answer with a leg-count projection for both the expected and the slowest 7763 leg, the skipped runs of the set B window with attempt 1's reason and slowest leg, the count of runs that hit the 25-minute limit, the 1500 s cut-off note, gaps.

- [x] 1.3 Command output goes to scratch by redirect and is copied into the change directory with `cp`. `DEV_PORT=7584` is set for `plan` and `playwright --list`.

## 2. Weights

### Data
- [x] 2.1 Capture `plan 14` before (`plan-before.txt`) and generate `list.json` on the worktree tree.
- [x] 2.2 Regenerate `e2e/shard-weights.tsv` with the documented command from the 44 runs. Keep stderr (`weights-stderr.txt`).
- [x] 2.3 Capture `plan 14` after (`plan-after.txt`): no defaulted spec, spread at most 15 s (design 5).
- [x] 2.4 `evidence.md`: every run used and every excluded run with its reason; before and after leg table; defaulted specs with new weight and sample count; specs with fewer than 5 samples; edited specs with their gap (design 4); named specs of the ticket (hel2107, hel2039, hel2038, HEL-2040's, HEL-2125's).

## 3. Checks

### Tests
- [x] 3.1 `node scripts/e2e-shard.selftest.mjs` green (`selftest.txt`). Regenerating a second time gives a byte-identical table.
- [x] 3.2 After each merge from main: design 8. (No merge was needed before the final gate: main was still c150c80cd.)
- [ ] 3.3 After the PR opens: append the PR CI leg times and CPUs to `profile.md`, labelled indicative.
