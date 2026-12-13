## Context

HEL-2087 (9d832e1b7) moved e2e to 12 legs. Its PR measurement: on EPYC 7763 runners leg 1 took 1271/1203/1245 s, the
other nine 7763 legs 1009-1129 s; every other class was at most 1046 s. On a non-7763 runner leg 1 took 810 s (run
48907373046, EPYC 9V45). So leg 1 holds more real 7763 work than its weight says (1781 s test time vs 1312 weighted s;
`hel2029-backgrounds-pinned` 349 vs 278, `hel1668-schema-panel-copy` 184 vs 141, `hel1632-live-output-server-step-and-
screenshots` 166 vs 119), and 7763 legs in general sit within ~70-190 s of the line.

Orchestrator planning measurements on 8e71ef77c (`plan 12`, scratch `plan12-main-8e71ef77c.txt`):
- Legs are now planned at 1381-1386 weighted s (was 1311-1314): +5.6% load since HEL-2087, with 18 spec files defaulted
  to the median weight (48 s) because they merged after the last regeneration.
- `hel1578-home-changed-dot` (239 s weight) is in leg 4, not leg 1. The ticket's lever does not target leg 1 directly.
- Four `waitForTimeout(62_000)` sites exist: `hel1578-home-changed-dot.spec.ts:229` and `:232` (pure rate-window
  drains), `hel1392-remount-request-burst.spec.ts:137` (also carries the test's ">30 s on screen" retention premise:
  "read > 30s on the dashboard, then 3 crossings in a burst"), and `hel1575-switch-measurement.spec.ts:136` (opt-in,
  `test.skip` unless `HEL1575_MEASURE=1`, weight 1 s: 0 s in CI). The CI-relevant saving is about 155 s of worker time
  (124 s + about 31 s), about 13 s per leg after re-partition. Necessary but almost certainly not sufficient: E1 below is
  expected to fire.
- `playwright.config.ts`: `fullyParallel: false`, 2 CI workers, so a file is one worker's serial unit.
- The backend already starts in the background before npm/apt/Playwright install (`e2e-setup/action.yml`), so setup is
  not a cheap lever (HEL-2087 profile 4.1).

Projection: 7763 legs that ran 1009-1129 s at 1312 weighted s would run about 1065-1190 s at 1385 weighted s. The line
is at risk for every leg on a 7763, not only leg 1.

## Goals / Non-Goals

Goals: every leg < 1200 s on 7763 over >= 5 counting attempts, reported per CPU class with raw leg times; every test
keeps its intent; the 25-minute timeout stays; balance either within 15 s or an owner-ruled spec change.

Non-goals: changing the leg count or the 15 s line without an owner ruling; raising the timeout; touching production
rate limits; dropping or shortening any assertion, viewport, theme or case.

## Decisions

### D1 Measure first, from main runs that already exist (no reruns)
Before choosing beyond D2/D3, collect every main `ci.yml` run on a head at or after 9d832e1b7 (12 legs): per leg job
wall, test step, setup, CPU model (runner record), and per-file durations from `playwright-json-shard-*`. Reuse
HEL-2087's scripts (`.concertino/runs/HEL-2087/evidence/scratch/fetch-reports.sh`, `measure.sh`, `specstats.mjs`,
`after.sh`), copied into `.concertino/scratch/HEL-2093/`. Output: `measurements.md` "BEFORE" with per-class table and
per-file actual-vs-weight on 7763 vs other classes. Main runs are observations, not reruns; `gh run rerun` is never used
to collect samples.

### D2 Test-only reset of the caller's general rate-limit bucket (security change)
- Route: `POST /api/test-hooks/rate-limit/reset`, session only, CSRF header as for any `/api` POST. A PAT caller (scoped
  or not) gets `403` and nothing is reset, following the `MfaService.requireSession` pattern (the general limiter keys a
  PAT as `pat:<tokenId>`, not the session key this route clears). No credential: refused (`401`), nothing reset. Resets
  ONLY the general `/api` limiter's key `user:<id>` of the calling session user (`RateLimitDirective.resolveKey`). It
  does not touch any other limiter or user. Answers `204`.
- The general directive's limiter is built inline (`ApiRoutesCoreWiring.scala:132-137`); expose that one instance so
  the hook resets the same store. The limiter needs `reset(key)` on the `RateLimiter` trait (`InMemoryRateLimiter`
  removes the key's window); no other implementation exists.
- Exempt from the general `/api` limiter (an exhausted caller must be able to reset) through the existing
  `rateLimit(exempt = ...)` hook (ApiRoutesTree.scala:107, the draft-preview precedent), matched on exact method + path,
  and the exemption predicate is active ONLY when the hook is enabled: in a disabled backend that request is still
  counted before its `404`.
- Gate: `TestHooksConfig.fromEnv(env: Map[String, String])`, a pure function: enabled iff
  `env.get("HELIO_E2E_TEST_HOOKS") == Some("true")` (exact; any other value disables) AND `K_SERVICE` is absent (Cloud
  Run always sets it and it cannot be overridden). Production wiring calls it exactly once with `sys.env` at the single
  construction site. Disabled = the route is not mounted at all (an unknown-route `404`), so there is no code path to
  reach in prod. The route lives in a small `TestHookRoutes` file so `ApiRoutesTree.scala` (372 lines) stays under ~400.
- Flag set only by `scripts/e2e-backend.sh start` (CI e2e job, e2e-slow, e2e-prod-build, and a lane's `lane-start`).
  `scripts/concertino/start-servers.sh` is rendered and is not edited; specs fall back (D3) under it.
- Proof it is unreachable in prod: (a) ScalaTest route specs for the spec scenarios, every gate case built through
  `TestHooksConfig.fromEnv` (never an injected `enabled = false`, which would leave the K_SERVICE mutation green): env
  without the flag -> 404 and bucket still 429; flag + `K_SERVICE` -> 404; flag `"TRUE"`/`"1"` -> 404; caller-only reset
  with a second user still 429 and another limiter untouched; PAT -> 403 nothing reset; unauthenticated refused; route
  admitted while the caller's bucket is exhausted. Red first, with mutations (mount unconditionally; ignore
  `K_SERVICE`; reset every key) each shown failing.
  (b) A repo check `scripts/check-no-e2e-test-hooks-in-deploy.mjs` scanning `.github/workflows/cd-*.yml`, `infra/**`,
  `Dockerfile`, `backend/Dockerfile` (whichever exist) for `HELIO_E2E_TEST_HOOKS`, with a selftest that plants a mention
  and expects failure; wired into an existing CI job (the lightweight checks job), not `.husky/**`.
- Rate-limit tests keep their intent: no existing rate-limit test (backend or e2e request-budget guards such as
  `apiRequestCounter` `maxWindow`) calls the reset. Only the rate-window part of the three in-scope sites (hel1578:229, hel1578:232, hel1392:137) is
  replaced.
- The reset clears only the general limiter. If a full run shows a `429` from another limiter (e.g. the source-fetch
  limiter, 30 per window, during hel1578's twelve pipeline loads), record it and keep the wait that drains it (or
  escalate); the reset is never widened to other limiters.

### D3 Replace the rate-window part of the sleeps
A shared helper `e2e/support/rateWindowReset.ts` `resetRateWindow(page)`: POSTs the hook with the page's session; on
`204` returns; on `404` throws under `process.env.CI`, else falls back to `page.waitForTimeout(62_000)` (lane backends
started by `start-servers.sh`).
- `hel1578-home-changed-dot.spec.ts:229` and `:232`: replaced by the reset (pure drains); saving 124 s.
- `hel1392-remount-request-burst.spec.ts:137`: the wait also carries the ">30 s on screen" retention premise, so a
  dwell just over 30 s stays (`waitForTimeout(31_000)`, comment naming the retention premise), followed by the reset;
  saving about 31 s.
- `hel1575-switch-measurement`: out of scope (opt-in, skipped in CI; its CI throw branch would be unreachable).
Rule: where a sleep also carries a non-rate-limit timing premise, that part of the wait stays. Each call site's comment
is rewritten to name the reset and why (the window must start empty before the next batch). Each spec is run in full before (red: timing and the 429
the bare removal causes, recorded) and after, at 2 workers on the lane DB with a backend started via
`e2e-backend.sh lane-start` so the hook is present.

Red evidence plan: remove one sleep without the reset and show the spec fails (429 / missing dot), committed as `.txt`
before the helper exists; then the helper makes it green. This proves the waits were load-bearing and the reset replaces
them rather than the test silently passing.

### D4 Regenerate weights from 12-leg main runs
`node scripts/e2e-shard.mjs weights --legs 12 --list <list.json> <runDir>...` from the 5 most recent main `ci.yml` runs
whose latest attempt has all 12 e2e legs green with 12 reports. Main does not contain D2/D3, so the two migrated
specs stay over-weighted by at most their removed sleeps (hel1578 by 124 s, hel1392 by about 31 s) until the next regeneration; the table is never hand-edited
to compensate. Record the run ids,
stderr, rows added/removed/changed, and `plan 12` before/after in `measurements.md`. If HEL-2109 or other merges land
mid-run, re-check `defaulted` after each merge from main.

### D5 Conditional: split a heavy file only if it is a measured tail
If D1 shows a single file (e.g. `hel2029-backgrounds-pinned`, 278-349 s) finishing last in its leg on 7763 by a margin
that a split would recover, split it into two spec files by `describe` block, behaviour-preserving (titles, viewports,
themes unchanged), the HEL-1778/1789 precedent. Otherwise not taken, with the numbers.

### D6 Measurement on the PR, and escalation triggers
Counting attempt = a PR CI run where all 14 e2e legs succeeded with reports and runner records. Pushes are the
measurements (code commits, evidence commits, merges from main). No `gh run rerun` for samples; C11 single reruns are
for unlisted failures only and such an attempt is reported but labelled. Report per attempt: every leg's job wall /
test step / setup / CPU; per CPU class: legs, share, mean, max, legs > 1200 s; name the slowest class seen and state
when no 7763 leg was seen.

Escalate to the owner, with numbers and a recommendation, when:
- (E1) right after D1 and D4 (before spending pushes) if the per-file 7763 projection of the regenerated `plan 12`,
  less the D3 saving computed per file (124 s off hel1578's 7763 time and about 31 s off hel1392's, then summed per
  leg; never 155 s off every leg), puts any leg above ~1150 s; or later if any 7763 leg exceeds 1200 s in a counting attempt.
  Options `legs-13`, `legs-14`, `accept`, `halt`, with the projected leg times for each. Leg count is an owner decision;
  the executor does not change the matrix without it. D4 keeps hel1578's old weight (which includes its 124 s of sleep),
  so its leg is over-weighted until the next regeneration; note this when judging E2.
- (E2) the 15 s balance line is not met (expected: per-leg medians over 5 attempts are dominated by which runner class
  each leg drew). Options `change-spec-line` (state the proposed text, e.g. measure balance per CPU class or on
  weighted plan load), `accept`, `halt`. The spec is not edited without the ruling.
- (E3) fewer than 5 counting attempts with a 7763 leg are available from ordinary pushes: report counts and ask
  (e.g. accept fewer 7763 samples, or allow measurement reruns).

### D7 Owner rulings of 2026-12-12 (escalation HEL-2093-1797137765382-578c42, answer_source human)
- `legs-14`: the e2e matrix becomes 14 legs (ci.yml matrix and `max-parallel`, `DEFAULT_E2E_LEGS`, comments, README,
  MISTAKES.md). `e2e/shard-weights.tsv` is regenerated for 14 legs from the same five 12-leg main runs with
  `weights --legs 12 --list` (weights are per-file sums, independent of the leg count). The 25-minute timeout stays.
  Counting attempts (D6) now require all 14 legs green.
- `change-spec-line`: the e2e-ci-sharding balance line becomes "the planned weighted-load spread (`plan <legs>`) is at
  most 15 s", with a per-CPU-class leg-time report. The measured imbalance is reported, not bounded, because it is
  dominated by which CPU class each leg drew. Delivered as a MODIFIED delta in `specs/e2e-ci-sharding/spec.md`. The
  20-minute line is unchanged.

## Risks / Trade-offs

- Security: a reset route is a rate-limit bypass for its caller. Mitigated by double gating (explicit flag + not Cloud
  Run), route not mounted when disabled, caller-only scope, deploy-config scan. Residual: a non-Cloud-Run production
  deployment that sets the flag; none exists, and the scan covers the repo's deploy files.
- Weights regenerated from main still include the removed sleeps for two specs until the next regeneration.
- Runner class mix is random; 5 attempts may not include enough 7763 legs (E3).

## Gate-Chain Implications Checklist

No `.husky/**` file or script the pre-commit hook invokes is planned to change. The deploy scan is wired into CI only.
If that changes during execution, this section must be filled in before Delivery.
