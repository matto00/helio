## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed head: `706897117f263770d25c0720522d7e40e3374c32` (PR #1429 head, draft). Review base resolved live with
`resolve-review-base.sh`: `3dda7b08b0ff54a041c3db87387f8a2733c96ce4` (merge-base with origin/main; origin/main is now
`f9aafc47f`, HEL-2081, which changes only `backend/` and `openspec/`).

Owner rulings verified in `.concertino/runs/HEL-2087/events.jsonl`. Both are `escalation.answered` with
`answer_source: "human"`:
- line 6: `legs-12` (escalation `HEL-2087-1797028530860-f2f2d7`, 2026-12-11 22:44 UTC)
- line 20: `accept` (escalation `HEL-2087-1797036005442-7d44c3`, 2026-12-12 01:33 UTC)

### Phase 1: Spec Review — PASS
- AC1 (measure across CPU classes): met. The before set is 25 main runs and 264 legs, and the after set is 60 legs, each per class.
- AC2 (more legs, with before and after timings): met. The leg count is 12 per the owner ruling. Per-leg cost was profiled and no cut was taken (see Phase 2).
- AC3 (slowest class at or under 20 min): NOT met on EPYC 7763. The owner's `accept` ruling covers this. measurements.md, the spec
  delta's delivery note and the PR body all state it plainly ("NOT met on EPYC 7763"). Each gives the per-class table with the three
  over-line legs: 1271, 1203 and 1245 s, all on leg 1. Each also says the 8370C was not observed and that the main watch is
  not claimed. The figures are exact. I re-derived all of them (see Phase 2).
- Constraint C1 is honoured. The executor returned an ESCALATION instead of shipping "reported as not met", and the owner chose `accept`.
- All tasks are checked and match the diff. There is no scope creep. One extra one-line comment change in the `e2e-prod-build` job
  (ci.yml:925, "12 by default") goes slightly beyond the proposal's "e2e job only" wording. It is a comment and it is correct.
- The spec delta passes `openspec validate --strict` and `check:spec-structure` (591 specs, 0 issues).

### Phase 2: Code Review — PASS
Gates I ran myself in WORKTREE_PATH. No `frontend/**` or `backend/**` file changed, so the jest, build and sbt gates
are not triggered. I ran the relevant ones instead:
- `npm run check:e2e-shard:selftest`: 28 cases passed.
- `prettier --check` on every changed file and the change dir: clean. `eslint --max-warnings=0 .`: clean.
- `check:openspec`: clean. `check:ci-complete-needs`: OK.

Leg-count sites. All agree on 12: the ci.yml matrix `[1..12]`, `max-parallel: 12` (ci.yml:699),
`DEFAULT_E2E_LEGS = 12` (`scripts/e2e-shard/reports.mjs:8`), the ci.yml comments at 690 and 925, `playwright.config.ts:187`,
`e2e/README.md:142,148` and `MISTAKES.md:211`. `plan` prints 12 legs at 1311-1314 weighted s, with no `defaulted` file.

The selftest guard can fail. I checked this myself, beyond the red .txt files. In a throwaway detached worktree I made two mutations:
`max-parallel: 11` fails with "max-parallel is 11 but DEFAULT_E2E_LEGS is 12", and `DEFAULT_E2E_LEGS = 11` fails with
"matrix has 12 legs but DEFAULT_E2E_LEGS is 11". The worktree was removed afterwards.

ci.yml is 1007 lines, the same as base, so it did not grow. The diff has three hunks, at 687, 696 and 922. None of them touches the `frontend` job (line 21) or the
`frontend-jest` job (line 203). No file this change creates or grows is over 400 lines. The largest is
`e2e/shard-weights.tsv`, which went from 239 to 248 lines.

Weights are reproducible with no hand edits. I downloaded `playwright-json-shard-*` from the five named runs myself
(48880871132, 48854048740, 48793309105, 48741413898, 48733750326; each is attempt 2, main, success, 8 reports). I generated my
own `--list` JSON for this tree and ran `weights --legs 8 --list`. The output is byte-identical to `e2e/shard-weights.tsv`,
headers included. Stderr was empty.

I re-derived the after set from the GitHub API. Job wall comes from `/runs/{id}/attempts/{n}/jobs`. CPU comes from
`e2e-runner-shard-*/identity.txt`, matched by shard and by `started_utc` falling inside the attempt's job window. Every figure
matches measurements.md exactly:
- Per attempt, slowest and mean: 48898806881 a1 1271 (leg 1, 7763) / 919.9; a2 1203 (leg 1, 7763) / 896.6;
  48907373046 a1 1129 (leg 4, 7763) / 869.6; 48913757169 a1 1245 (leg 1, 7763) / 917.3; a2 1091 (leg 10, 7763) / 917.5.
  All 60 legs were `success`.
- Per class: 7763 12 legs (20%), mean 1113, max 1271, min 1009, 3 over 1200 s (all leg 1). 6975P-C 27, 813/870.
  9V74 8, 933/1046. 8573C 5, 946/986 (all five confirmed 8573C, not 8370C). 6973P-C 4, 909/1030. 9V45 4, 775/810.
- D5a per-leg medians and maxima match all 12 rows, for both job and test step. Imbalance is 1001 - 701.8 = 299.2 s.
- Provenance caveat: GitHub has deleted the runner artifacts for attempt 1 of runs 48898806881 and 48913757169. Their reruns
  uploaded same-named artifacts, and the old artifact ids now return 404. The CPU is also not in the job log, because the record
  step writes it only to the step summary. For those 24 legs, the CPU content comes from the executor's cached `identity.txt`
  files in `.concertino/scratch/HEL-2087/runner/`. I matched them myself against the API job windows by shard and
  `started_utc`. Each matched exactly one leg. The other 36 legs I downloaded fresh from the API.

Measured heads (design D5), checked with git:
- `git diff db8144b64 6167900f7 -- . ':!openspec'` is empty.
- `3ab2a820e` is a merge with parents `6167900f7` and `3dda7b08b`. Outside `openspec/`, the only files it adds are main's three
  `scripts/run-jest-suites*` files (HEL-2086).
- `git diff 3dda7b08b 3ab2a820e -- . ':!openspec'` lists exactly the 6 files this change edits.
- `git diff 3ab2a820e 706897117 -- . ':!openspec'` is empty.
- Main's newer HEL-2081 commit changes no `e2e/`, `frontend/`, `scripts/` or workflow file.

profile.md's "no cut taken" reasons hold up. The setup reasons are sound: the apt install is already cached and offline, and
the backend health wait is CPU-bound. The heavy phone, theme and viewport suites are real coverage. No test, assertion or spec
file was changed, so nothing was weakened. See the non-blocking note on the hel1578 rate-window waits.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed. The spec delta is under `openspec/changes/`.

### Overall: PASS

### Non-blocking Suggestions
- `measurements.md`, section "After imbalance (D5a), 2 attempts only": "Not like-for-like with before, and below the 15 s
  line" is wrong. 306.5 s is far above the 15 s line, so the line is not met. The final section correctly says "The 15 s
  line is NOT met". Change "below the 15 s line" to "over the 15 s line (not met)". The interim section is superseded,
  but the sentence is false as written.
- `profile.md` 4.3 does not list the largest fixed waits found in the heaviest-15 set:
  `e2e/hel1578-home-changed-dot.spec.ts:229,232`, two `waitForTimeout(62_000)` calls that let the per-user `/api` rate window roll over
  (124 s of that spec's 239 s median). Removing them would preserve intent only through a rate-limit change, so "not taken" is
  right. They should still be named with that reason. They are also a candidate for a per-leg-cost follow-up toward the 7763 line.
- `measurements.md` says attempt-2 queue delay "is not measurable from the run's created_at". The attempt endpoint's
  `run_started_at` (23:56:02Z and 02:05:07Z) would give it. This is optional.
- The CI run on the reviewed head (48920374383) was still pending when I checked. That head differs from `3ab2a820e` only in
  `openspec/`.
