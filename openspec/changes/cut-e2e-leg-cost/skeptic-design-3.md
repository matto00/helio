## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed tree: 8e71ef77cea60e5828d5649a4105ce5068fe0dd2 (branch task/cut-e2e-leg-cost/HEL-2093). The change dir is
untracked; there are no branch commits yet. Spawn guard: `assert-cwd.sh` printed
`READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/cut-e2e-leg-cost/HEL-2093`.

### Round-2 change request, checked against the artifacts

CR1 (leftover scope text) is addressed at every cited place:
- design.md:117: "Only the rate-window part of the three in-scope sites (hel1578:229, hel1578:232, hel1392:137) is
  replaced."
- design.md:144 (D4): "the two migrated specs stay over-weighted ... (hel1578 by 124 s, hel1392 by about 31 s)".
- design.md:178 (Risks): "for two specs".
- tasks.md 5.5 names `hel1578-home-changed-dot.spec.ts` and `hel1392-remount-request-burst.spec.ts` (plus any 3.3
  split file), and says the helper uses `page.request` with the CSRF header.

The round-1 fixes still hold: the hel1392 dwell, hel1575 out of scope with about 155 s CI saving, PAT `403`, and the
pure `fromEnv` seam with an exact `"true"` match and `K_SERVICE` absent.

### Fresh checks against the tree

- **Sleep sites.** `grep 62_000 e2e` finds exactly hel1392:137, hel1578:229, hel1578:232 and hel1575:136, which
  matches the inventory.
- **hel1392's 31 s dwell keeps the test's intent.**
  - `REMOUNT_GRACE_MS = 30_000` is in `frontend/src/features/panels/state/outputFreshness.ts:14`. Its header says
    retention survives "however long the user had been reading".
  - The dwell starts after `openDashboard` and `quiet(rec)`, so by the first crossing more than 31 s have passed since
    both the fetch and the mount.
  - A regression that anchored trust on fetch time plus 30 s would still fail the zero-rows/zero-outputMeta
    assertions, so the mutation the test exists to catch is still caught.
  - `burstStart` is taken after the reset point, so the burst counts are not polluted.
- **hel1578: one reset covers both the page and the request fixture.** `registerAndLogin(page, request, ...)`
  (`e2e/support/auth.ts:82-96`) registers through `request` and logs the same credentials into `page`. Both are keyed
  `user:<id>`, so a single reset clears the bucket the twelve `request` POSTs and the page loads share.
- **Limiter wiring.**
  - The general directive wraps everything under `requireCsrfHeader` and is outside `confineScopedToken`
    (`ApiRoutesTree.scala:101-118`), with the draft-preview `exempt` precedent at :107. So:
    - when the hook is disabled, the request is charged before the unknown-route `404`;
    - a scoped PAT gets `403` from confinement;
    - a cookie-bearing reset needs the CSRF header.
  - `InMemoryRateLimiter` is the only `RateLimiter` implementation in `backend/src` (grep for
    `extends/with/new RateLimiter`), so adding `reset(key)` to the trait breaks no test double.
- **Size limits.** `ApiRoutesTree.scala` is 372 lines and `ApiRoutesCoreWiring.scala` is 244. A separate
  `TestHookRoutes` file keeps both under ~400.
- **Deploy scan coverage.**
  - Workflows are cache-janitor, cd-backend, cd-frontend, ci, dependabot x2, e2e-slow and publish-helio-mcp. The
    only backend deploy workflow is `cd-backend.yml`, which the `cd-*.yml` glob covers.
  - `infra/**` and the root `Dockerfile` are covered too.
  - The CI wiring precedent exists: `ci.yml:69-70` runs `check:deploy-env-no-emails` and its selftest.
  - `K_SERVICE` remains the real prod gate for out-of-repo env (`--update-env-vars` is additive).
- **AC coverage.**
  - AC1 (< 1200 s per leg on 7763 over 5 counting attempts): D6/6.1 cover it, with E1/E3 escalation.
  - AC2 (balance or an owner-ruled spec change): E2.
  - AC3 (intent kept; reset test-only and proven unreachable): D2(a)/(b), 5.1-5.6, and the spec scenarios.
  - AC4 (25-minute timeout stays): a stated non-goal.
  - No scope drift found. No API contract delta is needed: the route is test-only and absent in prod, so it is not
    part of the client/server contract.

### Verdict: CONFIRM

### Non-blocking notes

- **E1 arithmetic (design D6 E1, task 1.5).** "less the ~155 s D3 saving" can be misread as subtracting 155 s from
  every leg's projection. That would overstate the saving about 12x and suppress the early E1 the design wants.
  - The intended computation: subtract 124 s from hel1578's per-file 7763 time and about 31 s from hel1392's, then
    sum per leg.
  - Only the legs holding those two files get lighter; the Context line already says "about 13 s per leg after
    re-partition".
  - The later E1 trigger (any 7763 leg > 1200 s in a counting attempt) is a backstop, so this is not blocking. The
    executor should still compute it per file.
- **`publish-helio-mcp.yml` is outside the scan glob.** That is harmless today because it deploys helio-mcp, not the
  backend. If the scan is simpler as `.github/workflows/*.yml` minus `ci.yml`/`e2e-slow.yml`, that is fine too.
- **The helper should use `page.request`.** It is not routed through `page.route` interception, and it does not fire
  `page.on("request")`, so it bypasses `isolateLivePage` and the hel1392 recorder. That is the desired behaviour;
  keep it that way.
