## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: 8e71ef77cea60e5828d5649a4105ce5068fe0dd2 (branch task/cut-e2e-leg-cost/HEL-2093). The change dir is untracked,
so there are no commits yet.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/cut-e2e-leg-cost/HEL-2093`.
- **The four sleeps exist** at the cited lines (`grep 62_000 e2e`): hel1578:229, hel1578:232, hel1392:137, hel1575:136.
- **hel1575-switch-measurement never runs in CI.** At `e2e/hel1575-switch-measurement.spec.ts:22-25` there is
  `test.skip(process.env.HEL1575_MEASURE !== "1", ...)`. The header (lines 7-11) says it "never runs in the default e2e
  glob". Its weight row is `hel1575-switch-measurement.spec.ts 1` (shard-weights.tsv:77, plan12 line 75). When it is
  opted in, the sleep sits inside `for (let run = 0; run < RUNS; run++)` with `RUNS = 5` (line 27), so it costs 310 s,
  not 62 s. Either way, this site contributes 0 s to CI.
- **The hel1392 wait does two jobs.** The test at line 130 is titled `"read > 30s on the dashboard, then 3 crossings in
  a burst"`. The comment at lines 134-136 says: "On screen for > 30s (retention is anchored to the card being mounted,
  not fetch time); the wait **also** drains the 60s rate-limit window". The other test in the file, `"crossing within
  seconds of the first load"` (line 163), already covers the case with no dwell. Replacing the whole 62 s with a reset
  would turn test 1 into a copy of test 2 and lose the >30 s retention intent.
- **Savings arithmetic.** The design says 4 x 62 = 248 s of worker time. The CI-relevant figure is 124 s (hel1578) plus
  at most ~31 s (hel1392, if the 30 s dwell is kept), so about 155 s, or about 13 s per leg over 12 legs.
- **Limiter code (D2 premises).** The `RateLimiter` trait has only `tryAcquire` (RateLimiter.scala). There is one
  implementation, `InMemoryRateLimiter`. The general directive builds its limiter inline
  (`ApiRoutesCoreWiring.scala:132-137`, `new InMemoryRateLimiter()`), so a reference to it has to be exposed. The
  directive key is `user:<id>` for a session and `pat:<tokenId>` for a PAT (RateLimitDirective.scala, `resolveKey`).
  An exemption hook exists (`rateLimit(exempt = ...)`), used today as
  `rateLimitDirective.rateLimit(exempt = DraftPreviewRoutes.isDraftPreviewRequest)` at ApiRoutesTree.scala:107. The
  design's claims here hold.
- **Session-only precedent exists.** `MfaService.requireSession` (MfaService.scala:50) answers a PAT caller with `403`.
- **How CI starts the backend.** `ci.yml` e2e (:780), e2e-prod-build (:901) and `e2e-slow.yml` (:62) all use
  `.github/actions/e2e-setup`. That action runs `scripts/e2e-backend.sh start` (action.yml:63-65), which runs
  `setsid sbt --server run`, and `Compile / run / fork := true` (build.sbt:109). The forked JVM inherits the parent
  environment, and `DATABASE_URL` already reaches it the same way. Setting the flag in `e2e-backend.sh start` therefore
  covers all three CI jobs and `lane-start`. The claim holds.
- **Deploy paths.** The real paths are the root `Dockerfile` (`backend/Dockerfile` does not exist),
  `.github/workflows/cd-backend.yml` (`--update-env-vars`, which is **additive**: it keeps any env var already set on
  the live service), and `infra/deploy-backend.sh` (`--set-env-vars` plus `"$@"` passthrough). The planned scan covers
  these, with whichever-exist globbing. Because `--update-env-vars` keeps out-of-repo env and `"$@"` passes flags
  through, a repo scan alone cannot prove the flag is absent in prod. The `K_SERVICE` gate is what actually closes that
  gap, and the design has it. Cloud Run sets `K_SERVICE` on every service and it cannot be overridden. The double gate
  is sound.
- **Leg-cost claims against HEL-2087 evidence.** archive measurements.md:99-102 shows 1271/1203/1245 s, all leg 1 on a
  7763. Line 120 shows 9V45 max 810 s. Line 144 shows 299.2 s imbalance. plan12 shows legs at 1381-1386 weighted s,
  18 defaulted files, and hel1578 (239 s) outside leg 1. All confirmed.
- **Can the plan meet <1200 s on a 7763?** Probably not, and the design says so ("necessary but probably not
  sufficient"). The design's own projection is 1065-1190 s. Leg-1 history is 1203-1271 s. The corrected saving is
  about 13 s per leg, not 10-20. Weight regeneration (D4) can fix leg 1's 7763 skew (hel2029 349 vs 278 s and others),
  but it cannot remove the +5.6% load growth. The E1/E2/E3 escalations to the owner are correctly framed: leg count and
  the 15 s line stay owner decisions, and no reruns are used to collect samples.

### Verdict: REFUTE

### Change Requests

1. **hel1392 must keep its >30 s dwell** (design D3, tasks 4.3, spec "keeps every assertion"). The 62 s at
   `e2e/hel1392-remount-request-burst.spec.ts:137` serves both the ">30 s on screen" retention premise of the test
   titled "read > 30s on the dashboard" and the rate-window drain. Revise D3 and task 4.3:
   - keep a dwell just over 30 s (for example `waitForTimeout(31_000)`, with the reason in the comment);
   - follow it with `resetRateWindow(page)`;
   - state the saving as about 31 s, not 62 s;
   - add a spec scenario or design line saying that when a sleep also carries a non-rate-limit timing premise, that
     part of the wait stays.
2. **Correct the hel1575 premise and the savings arithmetic** (proposal "Why", design Context bullet 3, D3, task 4.4).
   `hel1575-switch-measurement` is opt-in (`test.skip` unless `HEL1575_MEASURE=1`, weight 1 s). It saves 0 s in CI, and
   when opted in its sleep runs 5 times. Make these changes:
   - re-state the CI-relevant saving as about 155 s (hel1578 124 s plus hel1392 about 31 s);
   - redo the per-leg projection on that number;
   - either drop hel1575 from scope, or keep it explicitly as a local-only convenience with no CI-time claim. Its CI
     throw branch is unreachable, because the spec is skipped in CI.
3. **Fix the garbled, ambiguous PAT behaviour in D2.** The text reads "a PAT gets `403`/absent behaviour is not
   needed", which contradicts itself. Make these changes:
   - state exactly what a PAT caller gets. Recommended: `403`, nothing reset, using the existing
     `MfaService.requireSession` pattern. The general limiter keys a PAT as `pat:<tokenId>`, which is not the session
     key the reset clears.
   - add a spec scenario for it ("PAT caller is refused and nothing is reset");
   - add a ScalaTest to task 5.3.
4. **Pin the config seam so the K_SERVICE mutation test is not vacuous** (design D2, tasks 2.2 and 5.2). Make these
   changes:
   - specify a pure `TestHooksConfig.fromEnv(env: Map[String,String])`;
   - have production wiring call it exactly once with `sys.env` at the single construction site;
   - make test 5.2 go through `fromEnv`, with `HELIO_E2E_TEST_HOOKS=true` and `K_SERVICE` set, and reach the route
     (`404`).

   Without this, a test that injects `TestHooksConfig(enabled = false)` directly would stay green under the "ignore
   K_SERVICE" mutation. Also state the flag comparison: exact `"true"`, so any other value disables the hook.

### Non-blocking notes

- Make the general-limiter exemption predicate active only when the hook is enabled, so that a prod
  `POST /api/test-hooks/rate-limit/reset` is still counted against the bucket before its `404`. As planned it is
  harmless, but it is a needless unthrottled path.
- For stronger proof, the `docker-image` CI job could run the built image (no flag, no `K_SERVICE`) and assert the
  route is `404`. Optional.
- With the corrected saving of about 13 s per leg, E1 will very likely fire. Raise E1 right after D1/D4 if the
  per-file 7763 projection is over ~1150 s, rather than spending several pushes first. The design already allows this,
  so prefer acting on it early.
- ApiRoutesTree.scala is 372 lines. Mount the hook through a small `TestHookRoutes` file so the tree stays under ~400.
- D4 keeps hel1578's weight (239 s), which still includes 124 s of sleep. After the change, leg 4 is over-weighted by
  that amount until the next regeneration. Note it in measurements.md when judging balance (E2).
