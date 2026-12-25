## Context

`TestShards.lpt` packs suites into legs by `test-suite-weights.tsv`; a suite with no row weighs the median (1.3 s).
A leg then runs its suites in four forked groups, two at a time, so its time is about half its weight sum.

Profile of five main runs whose four backend legs were green on their first attempt (51824757211, 51791138037,
51750891981, 51739010059, 51729167983), 20 legs, step 519-801 s:

- Runner speed: the same suites take 0.82-1.20 of their own five-run mean, depending on the leg's machine.
- Step time over half the leg's weight sum: 0.94-1.36, median about 1.11. Runner speed is the larger part of that spread.
- Test time: 1,447 suites weigh 4,695 s. The 173 with no row weigh 835 s in total, against 232 s at the median.
- Split: today's weights put 1,098, 1,234, 1,207 and 1,156 s on the four legs, about 12% apart.

## Goals / Non-Goals

**Goals:** no backend leg near 840 s, with HEL-604 (about 249 s of weight) and HEL-2264 (about 55 s) on main.
**Non-Goals:** a longer limit, more forks, faster suites, product code, any test file, the e2e matrix.

## Decisions

**D1: five legs. OWNER decision of 2026-12-25, relayed by the driver ("Add a fifth group").** The 840 s limit and two
forks at once per leg stay. Planned weight per leg with both open pull requests counted in, and the step it projects to:

| Legs | Weight per leg | Half | x 1.11 (median) | x 1.36 (slowest seen) |
| ---- | -------------- | ---- | --------------- | --------------------- |
| 4    | about 1,250 s  | 625  | 694 s           | 850 s (over 840)      |
| 5    | about 1,000 s  | 500  | 555 s           | 680 s                 |

So an even split alone was not enough. Five legs keep about 160 s under the limit on the slowest machine seen; that worst
case is a little over the ticket's "about 650 s", the median is well under. Pass line for this change's own CI run: each
leg's step under 720 s (the 120 s margin HEL-2210 used). Over it: stop and report the numbers.

**D2: regenerate the weights with the existing command**, `gen-test-suite-weights.py --setup test-suite-setup.tsv`, over
those five runs through `extract-fresh-junit.py`. Each main suite gets the mean of its runs. Then add rows for suites that
are not on main yet, under a second `#` header line that names them: HEL-604's 22 rows, unchanged, and HEL-2264's five
suites (its lane's JUnit time + 1.0; they wait on real deadlines, so machine speed matters little). A row for a suite that
does not exist is ignored by the packing. If the two branches conflict in this file, the version on main is the right one.

**D3: the leg count is one edit, checked.** `HELIO_TEST_SHARD_COUNT` already follows `strategy.job-total`. Two literals do
not follow by themselves: `if: matrix.shard == 3` (already guarded) and `max-parallel: 4`, which would quietly make the
fifth leg wait for another leg to end. `check-ci-backend-selftest-leg.mjs` now also fails when `max-parallel` is present
and differs from the number of legs. Alternative: drop `max-parallel`. Kept, because it documents the owner's cap.

**D4: exactly-once stays as it is.** `TestShards.select` checks the partition before any test runs. Evidence: mutate the
packing to drop a suite and to put one on two legs, show each run fail naming the suite, revert, then show five legs
covering every discovered suite once. The change's CI run is checked the same way from its JUnit reports.

## Risks / Trade-offs

- One more job per run behind the account's limit of 20 -> accepted by the owner with D1.
- Weights age again as specs are added -> new suites weigh the median, and five legs leave room; regenerating is one command.
- `DraftPreviewHeapSpec` alone weighs 202 s, close to one whole group of a leg (250 s) -> reported as a follow-up.

## Migration Plan

Merge, then read the leg times of the next five main runs. Rollback is a revert.

## Gate-Chain Implications Checklist

`.husky/pre-commit` runs neither changed script (`check:ci-sbt-guard` and its selftest are CI-only).
**What does it execute?** The guard reads one file, `ci.yml`, and compares numbers.
**What environment does it inherit, and from where?** None that it uses; it runs in the CI `frontend` job.
**Does it write anything outside its own sandbox?** No, it writes only to stdout and stderr.
**Does it behave differently from a linked worktree than from a main checkout?** No, it resolves `ci.yml` from its own path.
**What happens on its first run?** It passes on the new `ci.yml` and fails if a leg literal disagrees.
