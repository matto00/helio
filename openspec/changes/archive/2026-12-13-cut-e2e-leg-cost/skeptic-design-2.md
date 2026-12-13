## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: 8e71ef77cea60e5828d5649a4105ce5068fe0dd2 (branch task/cut-e2e-leg-cost/HEL-2093). The change dir is
untracked, so there are no commits on the branch yet. Spawn guard: `assert-cwd.sh` printed
`READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/cut-e2e-leg-cost/HEL-2093`.

### Round-1 change requests, checked against the tree

1. **hel1392 dwell (CR1): addressed.** D3, task 4.3 and a new spec scenario ("A dwell premise is kept") now keep
   `waitForTimeout(31_000)` and then reset. The requirement text adds the general rule ("that part of the wait SHALL
   stay"). Tree check: `e2e/hel1392-remount-request-burst.spec.ts:130-137`. The dwell starts after `openDashboard` and
   `quiet(rec)`, so 31 s from there is more than 30 s since the card mounted. The reset comes before
   `burstStart = rec.size()`, so the burst assertions (`rows`/`outputMeta` 0, `rateLimitedPanels` 0 in `after` mode,
   which is the CI default per line 19) are unchanged.
2. **hel1575 premise and arithmetic (CR2): mostly addressed, with stale text left over.** The proposal "Why", design
   Context, D3 and E1/task 1.5 now say about 155 s, about 13 s per leg, and hel1575 out of scope. Four places still
   describe the old scope. See CR1 below.
3. **PAT behaviour (CR3): addressed.** D2 now says PAT (scoped or not) gets `403` with nothing reset, following
   `MfaService.requireSession` (`MfaService.scala:50-51`: `user.tokenId.isDefined` gives Forbidden). There is a spec
   scenario "PAT caller is refused", and task 5.3 covers it. This is consistent with the limiter:
   `RateLimitDirective.resolveKey` prefers the session cookie and keys `user:<id>`, and keys a PAT as
   `pat:<tokenId>`. A scoped PAT is already refused earlier by `confineScopedToken`, which wraps the whole branch
   (`ApiRoutesTree.scala:118`), so it also gets `403`.
4. **Config seam (CR4): addressed.** D2 and task 2.2 specify a pure `TestHooksConfig.fromEnv(Map)`, enabled only for
   an exact `"true"` with `K_SERVICE` absent, called once with `sys.env`. Tasks 5.1 and 5.2 go through `fromEnv`, and
   the "ignore K_SERVICE" mutation is listed. A spec scenario covers `TRUE` and `1`. The round-1 non-blocking notes
   were taken up too: the exemption is active only when enabled (spec scenario "A disabled backend still counts the
   request"), the route lives in a `TestHookRoutes` file, and E1 can be raised early.

### Other premises verified

- **Limiter.** The `RateLimiter` trait has only `tryAcquire`. `InMemoryRateLimiter` is a `ConcurrentHashMap` of
  fixed windows, so `reset(key)` = `buckets.remove(key)` gives a fresh window on the next request. The general
  directive's limiter is built inline at `ApiRoutesCoreWiring.scala:132-138`. The exemption hook exists
  (`ApiRoutesTree.scala:107`, `DraftPreviewRoutes.isDraftPreviewRequest`, which matches method plus `unmatchedPath`),
  and `requireCsrfHeader` wraps it from outside, so the reset still needs the CSRF header, as D2 says.
- **The waits drain the general limiter.** hel1578:228 says "per-user /api rate window (120 requests per 60 s)".
  Nothing under `scripts/e2e-backend.sh`, `e2e-setup/action.yml` or the workflows overrides `RATE_LIMIT_*`, so CI
  uses the 120/60 default. `request` and `page` belong to the same registered user, so one reset of `user:<id>`
  through `page.request` clears both, and the file's tests each have their own user (`isolate: true`).
- **Flag reach.** `lane-start` runs `bash "$0" start` (`e2e-backend.sh:112`), so setting the flag in `start` covers
  CI's `e2e-setup` (action.yml:65) and lanes. No existing `HELIO_E2E_TEST_HOOKS`, `K_SERVICE` or `test-hooks` usage
  exists in backend, e2e, scripts or .github. There is no name collision.
- **Deploy scan.** The deploy-touching files are `.github/workflows/cd-backend.yml`, `infra/deploy-backend.sh` and
  `infra/deploy-mcp.sh`, plus the root `Dockerfile`. All are inside the planned globs. There is precedent for wiring:
  `check:deploy-env-no-emails(+:selftest)` runs in ci.yml:69-70. The gate-chain section correctly says no
  `.husky/**` change.

### Verdict: REFUTE

### Change Requests

1. **Remove the leftover pre-revision scope text, which now contradicts D3** (narrow; artifact text only):
   - `design.md:74`: "Only the four sleeps are replaced." D3 now replaces two sleeps in full and the rate-window part
     of a third, and leaves hel1575 alone. Reword it, for example: "Only the rate-window part of the three in-scope
     sites (hel1578:229, :232, hel1392:137) is replaced."
   - `design.md:96`: "the three migrated specs stay over-weighted by at most their removed sleeps". Only two specs
     migrate. Make it "two" (hel1578 by 124 s, hel1392 by about 31 s).
   - `design.md:131` (Risks): "for three specs". Make it "two".
   - `tasks.md:44` (task 5.5): "full runs of the 3 specs green" is ambiguous. It can be read as including the opt-in
     hel1575, which costs 5 x 62 s, or as a split file. Name the files exactly:
     `hel1578-home-changed-dot.spec.ts` and `hel1392-remount-request-burst.spec.ts`, plus any file 3.3 splits.

   Task 5.5 is the acceptance evidence for D3. A task that two competent implementers could read two ways, about
   exactly the scope round 1 asked to fix, has to be pinned before execution.

### Non-blocking notes

- `proposal.md:5` ("Four ... calls exist in three specs") and `design.md:13` ("Four ... sites exist") are accurate
  inventory statements. Leave them as they are.
- The hel1578 test at :214 also loads 12 pipeline pages. Each may call the separate source-fetch limiter (30 per
  window, its own `InMemoryRateLimiter`), which the reset does not clear. The 124 s used to drain that window too.
  The before/after full runs in 5.5 will show whether it matters. If they show a 429 from that limiter, record it.
  Do not widen the reset to cover it.
- In the helper, use `page.request` with the CSRF header, so the reset carries the page's session cookie and is not
  counted by the hel1392 page `recorder`.
