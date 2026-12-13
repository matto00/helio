## Standing Constraints

- [C1] Red first: each test group's red run is recorded and committed as `.txt` before its implementation code (the
  task order below lists groups by area; execution order is 1, then each test's red, then its implementation).
- [C2] No `gh run rerun` to collect measurement samples; pushes are the measurements. Leg count and the 15 s line change
  only with an owner ruling (design D6 E1/E2).
- [C3] Owner ruling legs-14 (escalation HEL-2093-1797137765382-578c42): e2e matrix is 14 legs; weights regenerated for
  14 legs from named main runs; the 25-minute timeout is unchanged.
- [C4] Owner ruling change-spec-line (same escalation): the 15 s balance line becomes "the planned weighted-load spread
  is at most 15 s" plus a per-CPU-class leg-time report; the 20-minute line stays.

## 1. Measurement (before)

- [x] 1.1 Collect main ci.yml runs on heads at/after 9d832e1b7 (12 legs): per-leg job/test/setup/CPU, raw rows in scratch
- [x] 1.2 Per-file actual vs weight per CPU class from playwright-json-shard-* (7763 factor per file); leg tails
- [x] 1.3 Write measurements.md BEFORE: per-class table, per-leg median/max, imbalance, run ids, plan 12 on the base
- [x] 1.4 Decide D5 (split a tail file or not) from 1.2, with numbers (decision: split hel2029-backgrounds-pinned)
- [x] 1.5 After 3.2: project per-leg 7763 times (regenerated plan 12, per-file 7763 factors, minus ~155 s); raise E1 if > ~1150 s (E1 fires; escalated, matrix unchanged)

## 2. Backend

- [x] 2.1 Add `reset(key)` to the RateLimiter trait and InMemoryRateLimiter
- [x] 2.2 Add pure TestHooksConfig.fromEnv(Map) (flag exactly "true" AND no K_SERVICE); prod calls it once with sys.env
- [x] 2.3 Expose the general directive's limiter instance (ApiRoutesCoreWiring) to the hook
- [x] 2.4 New TestHookRoutes: POST /api/test-hooks/rate-limit/reset, session only (PAT 403), resets user:<id>; mounted only when enabled
- [x] 2.5 Exempt exactly that method+path from the general /api limiter, only when the hook is enabled
- [x] 2.6 Set `HELIO_E2E_TEST_HOOKS=true` in `scripts/e2e-backend.sh start` only

## 3. CI / tooling

- [x] 3.1 Add scripts/check-no-e2e-test-hooks-in-deploy.mjs plus selftest; wire both into an existing CI checks job
- [x] 3.2 Regenerate e2e/shard-weights.tsv from the 5 latest all-green 12-leg main runs (weights --legs 12 --list)
- [x] 3.3 If 1.4 says split: split the tail spec file by describe block, titles/viewports/themes unchanged

## 4. Frontend (e2e)

- [x] 4.1 Add e2e/support/rateWindowReset.ts (204 ok; 404 throws under CI, else 62 s fallback)
- [x] 4.2 Replace hel1578-home-changed-dot.spec.ts:229 and :232 sleeps with the reset
- [x] 4.3 hel1392-remount-request-burst.spec.ts:137: keep a 31 s dwell (retention premise), then the reset
- [x] 4.4 Update e2e/README.md and MISTAKES.md if they describe the rate-window sleeps or the hook (README section added; MISTAKES.md describes neither)

## 5. Tests

- [x] 5.1 ScalaTest via fromEnv: no flag -> 404, caller still 429, request still charged (mutation: mount unconditionally)
- [x] 5.2 ScalaTest via fromEnv: flag + K_SERVICE -> 404; "TRUE"/"1" -> 404 (mutation: ignore K_SERVICE)
- [x] 5.3 ScalaTest: caller-only reset; second user still 429; another limiter untouched; PAT 403; unauthenticated refused (mutation: reset all keys)
- [x] 5.4 ScalaTest: the route is admitted while the caller's general bucket is exhausted
- [x] 5.5 Red: one sleep removed without the reset fails its spec (committed .txt); then full runs of hel1578-home-changed-dot.spec.ts and hel1392-remount-request-burst.spec.ts (plus any 3.3 split file) green; helper uses page.request with the CSRF header
- [x] 5.6 Deploy-scan selftest fails on a planted mention
- [x] 5.7 Full rate-limit backend specs and selftests (`check:e2e-shard:selftest`) green

## 6. Measurement (after) and delivery

- [x] 6.1 PR CI: >= 5 counting attempts from pushes; per-attempt raw leg rows and per-class table in measurements.md
- [x] 6.2 Escalate E1/E2/E3 per design D6 when triggered, with numbers and a recommendation
- [x] 6.3 Merge origin/main before the final gate; re-check `plan 14` defaulted files after each merge
