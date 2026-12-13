## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed head: `0f6504cb3f9e23bb25da7745b109ef47cafbb817` (PR 1451, draft). Diff base resolved live: `4b39fefb3` (origin/main).
Evaluator evidence (outside the worktree): `.concertino/runs/HEL-2093/evidence/eval1/` (mutation runs, the hook spec run,
the five counting runs' job walls from the GitHub API, the weights regeneration stderr); scratch
`.concertino/scratch/HEL-2093/eval1/`.

### Owner rulings (verified in `.concertino/runs/HEL-2093/events.jsonl`)
- Line 19: `escalation.answered`, `answer_source: human`, escalation `HEL-2093-1797137765382-578c42`, answers
  `["legs-14","change-spec-line"]`.
- Line 23: `escalation.answered`, `answer_source: human`, escalation `HEL-2093-1797147817114-769b34`, answer
  `investigate-leg-1`.

### Phase 1: Spec Review — FAIL
- AC "every leg < 1200 s on a 7763 across >= 5 counting attempts": NOT met. `measurements.md` says so plainly
  (15 of 16 7763 legs under 1200 s; attempt 4 leg 1 at 1210 s). Per the brief this is an owner decision, so it is not
  a change request here. Numbers verified independently below.
- AC balance: met by the owner-ruled spec change (planned weighted-load spread). My `plan 14` on the head: 1389-1395
  weighted s, spread 6 s. The MODIFIED delta matches ruling C4 and keeps the 20-minute line.
- AC test intent and test-only reset: met (Phase 2 and the e2e run below).
- AC 25-minute timeout: unchanged (`timeout-minutes: 25`).
- Tasks: all ticked and match the diff. No scope creep: the hel2029 split is design D5, backed by the measured tail.
- CONSTRAINTS C2-C4: honoured. No `gh run rerun` (every counting run is `run_attempt` 1). 14 legs everywhere
  (`ci.yml` matrix and `max-parallel`, `DEFAULT_E2E_LEGS`, playwright comment, README, MISTAKES; the selftest asserts
  the parity).
- **C1 (red first) is not fully honoured.** The backend red (`red-backend.txt`) is in 41c784cea, before the
  implementation. But `red-e2e.txt` first appears in 52d518ed5, the same commit as `e2e/support/rateWindowReset.ts`
  and both spec migrations. The deploy scan and its selftest also land together in 52d518ed5, and the
  `rateWindowReset` jest spec (b0ad261ee) came after its helper. The red evidence itself is real: the bare-removal
  failure is recorded, and the mutations exist and I reproduced them. Nothing discloses the ordering deviation
  (Change Request 2).
- **Docs contradict the modified spec** (Change Request 1).

### Phase 2: Code Review — PASS (one doc defect, counted under Phase 1)
Gates, run fresh by me on the head (no `frontend/**` changes, so `npm --prefix frontend run build` and the frontend jest
suite are not triggered):
- `npm run lint` exit 0; `npm run format:check` exit 0; `npm run check:e2e-types` exit 0; `check:scala-quality` clean;
  `check:openspec` clean; `check:e2e-user-cleanup` and `check:e2e-evidence-paths` clean.
- `check:e2e-shard:selftest` 28 cases passed. `check:no-e2e-test-hooks-in-deploy` OK (15 files scanned); its
  selftest passed.
- Root jest `scripts/lib/rateWindowReset.spec.ts`: 4/4 (the root `jest.config.cjs` collects it).
- Backend: `nice -n 19 sbt -J-Xmx3g "testOnly TestHookRateLimitResetSpec TestHooksConfigSpec InMemoryRateLimiterResetSpec *RateLimit*"`
  on the lane DB: 81 succeeded, 0 failed, across 10 specs, including RateLimitDirectiveSpec, InMemoryRateLimiterSpec
  and ApiRoutesCorsExposeRateLimitersSpec. The full `testFull` gate comes from CI run 49087769642 on this exact head:
  `backend (0..3)` all success. My local run was the targeted subset, not 16 local shards.

Security review of the reset route (focus 1), confirmed by reading the code and by my own mutations in a detached
scratch worktree (removed afterwards):
- Gate: `TestHooksConfig.fromEnv(env)` enables the hook only when `env.get("HELIO_E2E_TEST_HOOKS").contains("true") && !env.contains("K_SERVICE")`.
  The only production construction site is the `ApiRoutes` default argument, `fromEnv(sys.env)`. `Main.scala:251`
  passes no override, and nothing in `backend/src/main` builds `TestHooksConfig(true)`.
- Disabled: the route is `reject` (not mounted), so it gets the ordinary unknown-route handling. The exemption
  predicate is `testHooksConfig.enabled && isResetRequest`, so a disabled backend still charges the request (the spec
  proves this: the 4th request returns 429).
- Enabled: the route sits inside `authenticate` (no credential returns 401) and behind the CSRF check (403 without
  the header). A PAT gets 403 before anything is reset. Only `user:<id>` of the caller is reset in the general limiter
  instance (`generalRateLimiter`, the same object `RateLimitDirective` uses). The product-events limiter stays
  exhausted. The exemption matches exact `POST` + `/test-hooks/rate-limit/reset` + `PathEnd`.
- My mutations (evidence `eval1/mut-*.txt`):
  - Ignore `K_SERVICE`: 2 failed, the route spec "absent on Cloud Run" and the config spec.
  - Mount unconditionally: 3 failed (no flag, K_SERVICE, flag `TRUE`/`1`).
  - Exempt-always plus no PAT check: 5 failed, each named.
  These reproduce `mutations-backend.txt`.
- Deploy scan: real. It covers `cd-*.yml`, `publish-*.yml`, `infra/**`, `Dockerfile`, `backend/Dockerfile`, and an
  empty tree fails. Mutation in a scratch copy (matcher disabled): all 6 planted-mention cases fail. CI ran both the
  scan and its selftest in the `frontend` job of run 49087769642 ("OK ... (15 files scanned)", "all cases passed").
  The flag appears only in `scripts/e2e-backend.sh` (start, used by the e2e-setup action and lane-start), in the
  helper, the tests and the docs.

Test intent (focus 2). I ran these against a hook-enabled lane backend: `e2e-backend.sh lane-start`, lane DB
`helio_hel2093`, `ANTHROPIC_API_KEY` empty, frontend via `start-servers.sh`, servers stopped after. Command:
`CI=1 ... npx playwright test e2e/hel1578-home-changed-dot.spec.ts e2e/hel1392-remount-request-burst.spec.ts e2e/hel2029-backgrounds-pinned.spec.ts e2e/hel2029-backgrounds-scrolled.spec.ts --workers=2`
gave **36 passed (4.0 m)**. With `CI` set, a 404 from the hook throws, so the passes show the reset itself ran.
- hel1578: only the two pure drains are replaced. Every assertion and request-list check is unchanged.
- hel1392: a 31 s dwell is kept before the reset (`REMOUNT_GRACE_MS = 30_000` in `outputFreshness.ts:14`). The
  comment names the retention premise.
- hel2029: 28 tests across the two files. The moved `scrolled rows ...` test body matches the base file line for line
  (whitespace-insensitive diff). The titles come from the same template, and the viewports and themes are the same.
- No rate-limit test calls the reset. `hel1575-switch-measurement` (opt-in) keeps its 62 s wait, as designed.

Weights provenance (focus 3): I downloaded `playwright-json-shard-1..12` for 49053094522, 49049762490, 49040764743,
49033105325 and 49032421961 myself. I ran `weights --legs 12 --list` with a fresh `--list` from the head. The output
is **byte-identical** to the committed `e2e/shard-weights.tsv`. Stderr shows the same 60 re-attributed results
(pinned to scrolled).

File lengths (focus 5): no file this PR creates or grows passes ~400 lines. `ApiRoutesTree.scala` goes from 372 to
379 lines, and the largest new file is `TestHookRateLimitResetSpec.scala` at 169. `.github/workflows/ci.yml`
(1007 -> 1011) was already over the limit and grows by the 4 check lines (see suggestions).

### Phase 3: UI Review — N/A
None of the triggers match: no `frontend/**`, `schemas/**` or `openspec/specs/**` changes, and the touched
`ApiRoutes.scala` is not the trigger path. The e2e behaviour was still exercised end to end above.

### Measurements honesty (focus 4) — verified against the GitHub API
All 70 job walls of the five counting runs match the raw table in `measurements.md` exactly. I took them from
`/actions/runs/<id>/jobs?filter=latest`, all `run_attempt` 1, all success. All 70 CPU models also match, read from
each leg's `e2e-runner-shard-<n>/identity.txt`. EPYC 7763 legs (16 of 70):

| run | 7763 legs (leg: job s) |
|---|---|
| 49073166508 | 1: 1031, 2: 980, 13: 1072 |
| 49075814887 | 5: 970, 6: 1036 |
| 49077583305 | 4: 1086, 5: 999, 8: 953, 11: 1077, 13: 1105 |
| 49080206775 | 1: **1210**, 8: 994, 10: 1036 |
| 49083201214 | 3: 1067, 8: 1004, 9: 1139 |

7763 mean is 1047.4 s and the max is 1210 s, with 1 of 16 over 1200 s. Every other class stays at or under 1022 s
(the one 8573C leg). `measurements.md` states the AC as **NOT met**, with these numbers and the leg-1 investigation
the owner ruled on. I also spot-checked the BEFORE raw rows: run 49053094522's 12 latest-attempt legs match the API,
and the attempt-1 failed leg is correctly excluded.

CI status of the latest run (49087769642, head 0f6504cb3): **in progress** at review time. frontend, security,
docker-image, e2e-prod-build, backend 0-3, frontend-jest 1-3 and e2e legs 2, 8 and 13 had succeeded. The other 11
e2e legs were still running. The previous run on 7a0ecee23 (49083201214) is all green, including `ci-complete`.

### Overall: FAIL

### Change Requests
1. `e2e/README.md:159`: the acceptance-bar sentence, which this PR edited (the leg-count list), still says the slowest
   leg's median `Run e2e` step minus the mean of the legs' medians "must be <= 15 s and lower than both the 25-run
   before value and a same-window control". That is the bar the owner ruling `change-spec-line` (C4) replaced, and it
   contradicts this change's MODIFIED delta (`specs/e2e-ci-sharding/spec.md`). Rewrite it to match the delta: the
   balance line is on the plan (the largest minus the smallest per-leg weighted seconds from
   `node scripts/e2e-shard.mjs plan <legs>` is at most 15 s), and the measured imbalance is reported, with a per-CPU
   leg-time table, but not bounded (HEL-2093 owner ruling 2026-12-12).
2. C1 disclosure: add one short paragraph to `measurements.md`, in the "Task 3.1 / 4 / 5" section, saying that the e2e
   red (`red-e2e.txt`) was committed in 52d518ed5 together with the helper and the two spec migrations, not before
   them. Also say that the deploy-scan selftest landed with the scan, and the `rateWindowReset` jest spec (b0ad261ee)
   after its helper; their failing evidence is the mutation runs. History is not to be rewritten. The record must
   state the deviation from standing constraint C1 instead of implying red-first throughout.

### Non-blocking Suggestions
- PR body: the test-plan box for the 5 counting attempts is still unticked although 5 exist. The body also does not
  say that the 7763 AC is NOT met (1 of 16 at 1210 s) or that `investigate-leg-1` concluded per-VM variance. Update
  it before un-drafting.
- Consider a HEL-2093 delivery note under the headroom requirement in the delta, like the HEL-2087 note: 14 legs,
  1 of 16 7763 legs at 1210 s, the owner's decision. The archived spec would then record the outcome.
- `.github/workflows/ci.yml` grows by 4 lines while already over 1000. It is a workflow file, not a source file, and
  every CI-check addition grows it, so this is not treated as a Fix-in-PR violation. Flag it for the owner if
  workflow YAML should count.
- The BEFORE set and the weight source runs include runs whose first attempt had a failed leg; the latest attempt is
  used. This is disclosed in `measurements.md`, and the regenerated table reproduces exactly.
