## Context

See proposal.md (Why). State on main (a599a03f3):

- `.github/workflows/ci.yml` (1007 lines) job `e2e`: `timeout-minutes: 25`, `strategy.max-parallel: 8`,
  `matrix.shard: [1, 2, 3, 4, 5, 6, 7, 8]`; each leg runs `node scripts/e2e-shard.mjs run ${{ matrix.shard }}
  ${{ strategy.job-total }}`, so the count reaches the partitioner only through the matrix size. Each leg uploads
  `e2e-runner-shard-<n>` (`identity.txt`, `cpu_model:` line) and `playwright-json-shard-<n>`.
- `scripts/e2e-shard/reports.mjs:8` `DEFAULT_E2E_LEGS = 8` (also `EXPECTED_SHARD_REPORTS`, and the default for
  `plan`). `scripts/e2e-shard-selftest/report-cases.mjs:75-91` asserts the ci.yml matrix length, `max-parallel` and
  `EXPECTED_SHARD_REPORTS` all equal `DEFAULT_E2E_LEGS`. The selftest runs in CI (`frontend` job) and in
  `.husky/pre-commit:34` (`npm run check:e2e-shard:selftest`).
- `ci-complete` needs the `e2e` job id; a matrix job fails if any leg fails, so new legs are gated with no change there.

Measured before set (orchestrator planning measurement, 25 main runs 47917558893..48880871132, 264 legs; evidence
`.concertino/runs/HEL-2087/evidence/.concertino/scratch/HEL-2087/planning-measurement.md`, rows in `legs.tsv`,
script `measure.sh`): EPYC 7763 17% of legs, 10 of 11 cancellations, mean green job 22.7 min (34 of 35 green legs over 20 min; plus 1 failed leg, run 48611642899 leg 7);
Xeon 6975P-C 47%, mean 16.9 min. Setup (`Run ./.github/actions/e2e-setup`) 112-161 s mean by class; it does not
shrink with more legs. Projection for 12 legs on the 7763: slowest job about 17.5-18.7 min.

## Goals / Non-Goals

**Goals:**
- 12 e2e legs (owner ruling 2026-12-11) with every leg-count site agreeing.
- Weights regenerated so the specs merged since HEL-2074 are measured, not defaulted.
- A per-leg cost profile (setup sub-steps and slowest specs), with cuts only where every test keeps its intent.
- Before/after leg tables per CPU class; the slowest class's slowest leg at or under 20 min, measured, or stated as
  not observed.

**Non-Goals:**
- Raising `timeout-minutes` (owner ruling); a paid, larger or pinned runner class (owner ruling, HEL-1793).
- Any change to the `frontend` or `frontend-jest` jobs (HEL-2086 lane), the backend job, app code or migrations.
- Weakening, skipping, quarantining or deleting any test; changing Playwright `workers`.

## Decisions

### D1. 12 legs via the matrix (owner ruling 2026-12-11, `legs-12`)
`matrix.shard: [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12]`, `max-parallel: 12`, `DEFAULT_E2E_LEGS = 12`.
`strategy.job-total` carries the count to the partitioner. The ruling is verified in
`.concertino/runs/HEL-2087/events.jsonl` (`escalation.answered`, `answer: legs-12`, `escalation_id
HEL-2087-1797028530860-f2f2d7`). Every site that states the count is updated in the same commit, citing HEL-2087.
Known sites (from `git grep` on a599a03f3, excluding `openspec/changes/archive/`):
- `.github/workflows/ci.yml` e2e job comments (~lines 683-692: the HEL-1793 history sentence and "backend 4 + e2e 8 =
  12 parallel jobs"), `max-parallel` (~699) and the matrix (~701);
- `scripts/e2e-shard/reports.mjs:8` and any comment stating 8 near it, plus `scripts/e2e-shard.mjs` usage text;
- `playwright.config.ts:187` comment;
- `e2e/README.md:142` (`plan` default), `:144` (report count "8 since HEL-1793" and `--legs` guidance: add `--legs 8`
  for HEL-1793..HEL-2087 runs), `:148` (matrix count);
- `MISTAKES.md:211` ("HEL-1793 to 8 ... backend 4 + e2e 8 = 12" becomes "... HEL-2087 to 12 ... backend 4 + e2e 12 =
  16").
The executor re-derives this list with `git grep -nE` for `8 legs|e2e 8|HEL-1793|max-parallel|DEFAULT_E2E_LEGS` and
any other phrasing that states the e2e count, and records each hit as changed or not-a-count. A zero-hit broad grep
after the edit is the completion check. "The e2e job has 8 legs" appears in the driver's lane brief (C11), not in the
repo; the executor confirms that with a grep and reports it to the orchestrator, who relays it to the driver.

### D2. Guard: the existing selftest, shown failable by mutation
No new guard. `report-cases.mjs:75-91` already fails when the matrix, `max-parallel` and `DEFAULT_E2E_LEGS` disagree.
Red first: with the matrix and `max-parallel` changed to 12 and `DEFAULT_E2E_LEGS` still 8, run
`npm run check:e2e-shard:selftest` and record the failure (`.txt`, committed before the constant changes). Second
mutation: matrix 12, constant 12, `max-parallel` 8, shows the `max-parallel` assertion fails. Then restore and show
it green.

### D3. Weight regeneration (no hand edits)
Download `playwright-json-shard-*` of the 5 most recent main `ci.yml` runs whose latest attempt has all 8 e2e legs
green and 8 reports present, choosing the artifacts of that attempt (artifact `created_at` inside each job's window,
as `measure.sh` does), one directory per run. Generate with the current test list:
`npx playwright test --list --reporter=json --project=dev` on this tree, then
`node scripts/e2e-shard.mjs weights --legs 8 --list <list.json> <dir>/<runId>... ` into `e2e/shard-weights.tsv`.
Report rows added/removed/changed, every name on stderr (moved/stale/dropped), and the `plan 12` output (per-leg
weighted seconds and `defaulted` files). If fewer than 5 qualifying runs exist, use those that do and say so. For each of the HEL-2029
`hel2029-backgrounds-*`, HEL-2048 and HEL-2035 spec files, state how many of the chosen runs contain it (a spec
merged after a run is weighted from fewer runs).

### D4. Per-leg cost profile, cuts only with intent preserved
Write `profile.md` in the change dir:
- Setup: from the job logs of the same 5 runs (`gh run view --log --job <id>`), the time of each sub-step of the
  e2e-setup composite action (sbt cache restore, backend start, node setup and `npm ci` hit/miss, apt deps, Playwright
  install, backend health wait, Vite start), median and max per CPU class.
- Specs: from the same Playwright reports (`node scripts/e2e-profile.mjs json ...`), the 15 heaviest spec files by
  median and their max/median ratio, and the specs the driver named as variable when sharing a leg
  (`hel1668-phone-sheet`, `hel1668-schema-panel-copy`, `hel2010-*`, `hel1579-*`).
A cut is optional. It lands only if (a) it changes no assertion, test title, viewport/theme coverage, or the behaviour
under test (e.g. removing an unconditional fixed sleep that a later web-first assertion already covers, or skipping a
redundant setup download on a cache hit), (b) the evaluator can check that from the diff, and (c) its effect is
measured. Any edited spec file is run in full locally (2 workers, lane DB) before and after. A candidate that does not
meet (a) is listed in profile.md as not taken, with the reason. No `ci.yml` change outside the `e2e` job, and no
change to `.github/actions/e2e-setup/action.yml` semantics that the `e2e-prod-build` job relies on without running it
on this PR.

### D5. Measurement (before and after, per CPU class)
- Before: the planning measurement above, re-cut into the spec's shape: per run slowest and mean leg wall, per leg
  CPU model, and the per-CPU-class table (legs, share, mean and max wall, legs over 20 min). Commit as
  `measurements.md` in the change dir (tables only; the TSV and script stay in run evidence).
- After: at least 5 counting CI runs of the PR's final head (all 12 e2e legs green, every report and runner record
  present): the first run plus whole-run `gh run rerun <runId>` measurement reruns, named in the PR as measurement
  reruns (distinct from the C11 one-rerun failure rule), until 5 counting attempts or 8 attempts in total. Per attempt
  via `/actions/runs/{id}/attempts/{n}/jobs`; artifacts matched to the attempt by creation time. Same tables plus each
  run's queue delay (`started_at - run created_at`) for the extra legs, and the shard-balance imbalance (slowest leg's
  median test step minus the mean of the legs' medians), reported with its value against the 15 s line.
- The AC is judged on the slowest CPU class seen: if no after leg ran on an EPYC 7763 (or the 8370C), the PR says so
  and states the projection as a projection; it never presents it as measured. A leg over 20 min is reported as not
  met with its CPU model and leg factor, never hidden.
- Ordering: CI runs only on `pull_request` and main `push`, so the executor opens the PR as a DRAFT during Execution
  (title `HEL-2087 ...`, body stating it is a measurement draft) after merging origin/main into the branch, and runs
  the after set there, before the final gate. Delivery later squashes (`squash-branch.sh`) and force-pushes the same
  tree: the measured commit is recorded in `measurements.md` and Delivery confirms that the
  measured commit's diff against its merge-base with origin/main equals HEAD's diff against its own merge-base,
  outside `openspec/` (so a later main merge does not void it), before marking the PR ready (Delivery reuses this PR; it does not create a
  second one). If a later merge from main changes the tree, the PR states which tree was measured; the squashed head's
  own CI run is one more counting run reported in the PR. A BEHIND reconcile by `check-pr-mergeable.sh` adds a merge
  commit only.
- The spec's main-branch scenario (5 consecutive all-green main runs after merge) is the driver's post-merge watch,
  stated in the PR, not claimed by this change.
- Leg counts per CPU class in `measurements.md` separate success, failure and cancelled legs, and "legs over 20 min"
  is stated against the success count (e.g. 7763 before: 35 success, 34 over 20 min, 1 failure, 10 cancelled). The
  after set lists each counting attempt as run id + attempt number (attempts of one run are the HEL-1772 precedent for
  "sequential runs"; stated as such).

### D5a. "e2e shard balance is measured in CI" applies (8 to 12 legs and new weights change the assignment)
Delivered in `measurements.md`:
- Before: from the 5 most recent all-green 8-leg main runs (attempt-level, from `legs.tsv`), each leg's median and
  max job wall (`completed_at - started_at` of that attempt's job) and `Run e2e suite` step, and the before imbalance
  (slowest leg's median test step minus the mean of the legs' median test steps). Also the 25-run before imbalance
  over the counting (all-8-legs-green) attempts among the 25 main runs in `legs.tsv`, stating how many qualified.
- After: the same per-leg table (12 legs) and imbalance from the counting after attempts.
Named as not met or not like-for-like, with reasons, in `measurements.md` and the PR: the same-window count-based
control (no count-based sharding has existed since HEL-1361); the 15 s line (accepted as unmet at HEL-1361; its
measured after value is reported); and the before-vs-after comparison, because an 8-leg and a 12-leg imbalance are
not like-for-like (a 12-leg leg holds about 2/3 the weight, so imbalance in seconds is expected to shrink on its own).

### D5b. Acceptance decision for AC3 (orchestrator-owned; the executor and evaluator do not decide it)
- A counting after attempt has a leg over 20 min (1200 s job wall) on any CPU class: the executor first applies any
  remaining D4 intent-preserving cut and re-measures. If a leg is still over 20 min, the executor stops and returns
  `ESCALATION` with the measured per-class table; the orchestrator raises it to the owner with options
  `more-legs, accept, halt`. The change is NOT delivered with "reported as not met" absent that ruling.
- No counting after leg ran on the slowest before-class (EPYC 7763; also the 8370C): delivery proceeds. This is a planning
  decision grounded in AC3's own wording ("the slowest runner class seen"); the coordinator's message of 2026-12-11
  (recorded in ticket.md, "Coordinator message after the ruling") asks for the same. `measurements.md` and the PR state that the slowest class was not observed, give the slowest class that
  was observed with its slowest leg, label the 7763 figure a projection, and name the post-merge main watch as the
  confirming measurement.
- Evaluator signal for AC3: `measurements.md` contains, per counting after attempt, every leg's job wall and CPU
  model; the maximum over the slowest observed class is <= 1200 s; and it states explicitly whether EPYC 7763 /
  8370C legs were observed.

### D6. File length
`ci.yml` is already over the ~400-line limit; this change keeps its line count at or below 1007 (comment edits are
line-neutral or shorter). Every other touched file stays under 400 lines or is not grown past its current length.

## Risks / Trade-offs

- [3-4 more concurrent jobs queue against the account's concurrent-job cap] -> reported per after run as queue delay;
  owner-accepted with the ruling.
- [Runner mix in the PR runs may lack the slowest class] -> stated explicitly (D5); the main-branch watch is the
  confirming measurement.
- [Shard balance at 12 legs may exceed the 15 s imbalance line] -> reported with its value; leg count is not changed
  again here.
- [A spec "cut" silently weakens a test] -> D4's bar, evaluator diff check, and full-file runs; default is no cut.

## Gate-Chain Implications Checklist

`scripts/e2e-shard/reports.mjs` is imported by `scripts/e2e-shard.selftest.mjs`, which `.husky/pre-commit` runs
(`npm run check:e2e-shard:selftest`). Only a constant changes; no `.husky/**` file changes.
**What does it execute?** `node scripts/e2e-shard.selftest.mjs`: pure functions of `scripts/e2e-shard*` plus a js-yaml
parse of `.github/workflows/ci.yml`.
**What environment does it inherit, and from where?** The hook's shell environment; no network, no DB, no servers.
**Does it write anything outside its own sandbox?** No (temporary directories under `os.tmpdir()` only, removed).
**Does it behave differently from a linked worktree than from a main checkout?** No; it reads repo-relative files from
its own checkout.
**What happens on its first run?** The same as every run: it parses ci.yml and asserts the matrix length,
`max-parallel` and `EXPECTED_SHARD_REPORTS` equal `DEFAULT_E2E_LEGS` (12).
