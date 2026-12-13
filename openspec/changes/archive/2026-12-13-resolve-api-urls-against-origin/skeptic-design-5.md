## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed cold against base 277464faf (worktree HEAD 277464faf5492b1281fc1a85af1881ac841f52d3). The change dir is untracked and there are no code changes yet.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/resolve-api-urls-origin/hel-2117`.
- **Artifacts are valid:** `openspec validate resolve-api-urls-against-origin --strict` returned `Change 'resolve-api-urls-against-origin' is valid`.
- **Round-4 CR 1 (`apiOrigin()` crashing under a `config/env` mock that lacks `API_BASE_URL`) is resolved.**
  - Design Decision 1 and task 3.1 now specify `stripTrailingSlashes(API_BASE_URL ?? "")`, plus a unit test that `apiOrigin()` returns `""` under such a mock.
  - They also require `ConnectMcpPage.test.tsx` and `uploadImageUrl.test.ts` to pass unchanged, and they note the module-level `LEGACY_KICKOFF` in `useGoogleSignIn.ts`.
  - Round 4 reproduced a `TypeError` at `.replace` on `undefined`, from `ConnectMcpPage.test.tsx:14-18` reaching `httpClient.ts:13`. `?? ""` removes exactly that.
  - The design hedges against a type-aware lint rule rejecting `?? ""`. That hedge is moot: `eslint.config.cjs` enables only `tseslint.configs.recommended`, which is not type-checked, so no `no-unnecessary-condition` rule is active.
- **The existing tests that mock `config/env` are fully enumerated.** `grep "jest.mock(...config/env"` finds 8 files:
  - `uploadImageUrl.test.ts` (getter), `dashboardCanvasImage.test.ts`, `uploadApiOrigin.test.tsx`, both `demoFixture` tests, `PublicDashboardViewerPage.uploadOrigin.test.tsx`, `ConnectMcpPage.test.tsx` (no `API_BASE_URL`) and `commandRegistry.test.ts` (no `API_BASE_URL`).
  - `jest.config.cjs:12` maps `^.*/config/env$` to `envMock.ts`, whose `API_BASE_URL` is `""`.
  - A call-time `apiOrigin()` that tolerates a missing value works with every one of these mock shapes. Round 4 showed empirically that the non-tolerant variant passes 7 of the 8 files and fails only `ConnectMcpPage`, which the tolerance fixes.
- **`no-restricted-imports` entry (with `./env` added this round):** I ran the probe `/home/matt/Development/helio/.concertino/scratch/HEL-2117/skeptic-d5-imports-probe.mjs` against the real root config plus the planned blocks, on ESLint 9.39.3. All 5 cases pass:
  - `../config/env` and `../../../config/env` report in `services/` and `features/`.
  - `./env` reports in `config/other.ts`.
  - An `MCP_ORIGIN` import does not report.
  - An import in `config/apiOrigin.ts` does not report.
  - Without `./env` in the group, the `./env` case was a miss. The round-5 artifacts include it.
- **Guard selectors:** I re-ran `skeptic-d3-selector-probe.mjs` against the real config. 15 of 16 cases match. The one mismatch is the known non-first-argument `httpClient` exemption, which is harmless.
- **The 3 bare sites still exist** at `pipelineRunFanout.ts:203` and `:271` and at `usePipelineRunEvents.ts:194`. Test files already sit beside both modules, so the new tests have an established place to go.
  - Line counts are 367 and 261, so a 1-line import change keeps both under ~400.
- **CORS (Risk 1 / task 2.2):** `ApiRoutesTree.scala:89` opens `cors(corsSettings) {`, and `PipelineRunLatestRoutes` (:295) and `PipelineRunStreamRoutes` (:298) are mounted inside that scope.
- **Each planned proof can be turned red by a production mutation:**
  - 3.5(a) re-adds the bare fetch. Lint catches it (selector probe: a bare template `fetch` reports), and so do the 1.2 URL assertions.
  - 3.5(b) removes the strip call. The static mock with a trailing slash never strips, so the test is red regardless of test order.
  - 3.5(c) and selftest cases (b) to (d) run against the real config, so they are red when the block is removed or overridden.
  - The direct `stripTrailingSlashes` tests and the tolerance test both exercise production code. Removing `?? ""` reproduces round 4's `TypeError`.
- **AC trace:**
  - AC1 (run-events built from `API_BASE_URL`): tasks 1.2 and 3.3, plus the spec scenario.
  - AC2 (sweep): task 2.1, with the inventory classes in design.md, including the html files, `public/` and backend-emitted URLs.
  - AC3 (guard proved red by mutation): tasks 1.3, 3.4 and 3.5(a)/(c), plus selftest cases (a) to (d).
  - AC4 (trailing slash): Decision 1, the own-file test in 1.2 and 3.5(b).
  - AC5 (dev/e2e unchanged): the existing fanout tests that assert root-relative URLs (envMock `""`) and the e2e run in 4.2.

### Verdict: CONFIRM

### Non-blocking notes

- **Tolerance test placement (task 3.1).** The "returns `""` under a mock without `API_BASE_URL`" test needs its own file, or `jest.isolateModules`/`jest.doMock`, so it does not share a static mock with the direct strip tests. This is a mechanical choice for the executor.
- **Tolerance mutation not in 3.5.** Removing `?? ""` is not listed as a recorded mutation. Recording it would complete the set, and the tolerance unit test already covers it.
- **Redundant lint hedge.** The "`typeof` check if lint objects" fallback is unnecessary, because no type-aware rules are enabled.
- **Sweep inventory classification.** `uploadImageUrl.ts`'s `UPLOADS_PATH_PREFIX` and its prefix matching will be flagged by the guard. Classify them in the inventory: restructure them, or line-disable them with a reason.
- **Known harmless exemption.** The non-first-argument `httpClient` exemption from rounds 3 and 4 remains.
