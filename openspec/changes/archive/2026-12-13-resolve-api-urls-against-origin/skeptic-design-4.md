## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed cold against base 277464faf (worktree HEAD 277464faf5492b1281fc1a85af1881ac841f52d3; the change dir is untracked, no code changes yet).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/resolve-api-urls-origin/hel-2117`.
- **Round-3 CR 1 is resolved in the artifacts.** Decision 1 and task 3.1 now specify a call-time `apiOrigin()` function, not a load-time const. Decision 4 and task 1.2 put the trailing-slash case in its own file with a static file-level mock. The `no-restricted-imports` group now includes `./env`, which closes round 3's non-blocking note.
- **Inventory of production `API_BASE_URL` readers matches the design.** `grep -rn API_BASE_URL frontend/src` (non-test) lists exactly `httpClient.ts:13`, `uploadImageUrl.ts:20`, `draftPreviewClient.ts:160`, `preferencesSaveQueue.ts:35`, `telemetry/track.ts:94`, `useGoogleSignIn.ts:9` and `landing/betaRequest.ts:19`, plus `env.ts`. The three bare sites exist where the design says: `pipelineRunFanout.ts:203` and `:271`, and `usePipelineRunEvents.ts:194`.
- **The guard selectors still behave as specified.** I re-ran `/home/matt/Development/helio/.concertino/scratch/HEL-2117/skeptic-d3-selector-probe.mjs` against the real root `eslint.config.cjs`: 15 of 16 cases match. The one mismatch is the same known exemption round 3 noted (a `/api` string passed as a non-first argument of an `httpClient` call), which is harmless.
- **No override collision.** `eslint.config.cjs` has no existing `no-restricted-syntax` or `no-restricted-imports` block. The precedent `scripts/check-eslint-ts-rules{,.selftest}.mjs` exists and is wired in `package.json:65-66`, `.husky/pre-commit:30-31` and `ci.yml:89-90`, so the planned wiring is concrete. `scripts/check-landing-build.mjs` exists.
- **Interaction with existing tests that mock `config/env` (the check I was asked to make). This one FAILS.**
  - Eight test files mock `config/env` with a factory. Two of them do not define `API_BASE_URL`: `commandPalette/model/commandRegistry.test.ts:3` (`{ IS_DEV: true }`) and `mcpConnect/ui/ConnectMcpPage.test.tsx:14-18` (only a `MCP_ORIGIN` getter).
  - With `/home/matt/Development/helio/.concertino/scratch/HEL-2117/skeptic-d4-reach.mjs` I traced the import graph. `commandRegistry.test.ts` never reaches `httpClient`. `ConnectMcpPage.test.tsx` does, through `authReducer` → `authSlice.ts:5` → `authService.ts:12` → `httpClient.ts`. Its factory mock of `apiTokenService` blocks one path, but not this one.
  - **Empirical probe.** I made a detached scratch worktree at 277464faf, removed afterwards and with no lane files touched. In it I applied exactly the design's shape: `config/apiOrigin.ts` with `stripTrailingSlashes(value) = value.replace(/\/+$/, "")` and `apiOrigin() = stripTrailingSlashes(API_BASE_URL)` imported from `"../config/env"`, then `httpClient.ts` `baseURL: apiOrigin()`, then `apiUrl.ts`, then `uploadImageUrl.ts` routed through `apiUrl`. I ran jest on the eight env-mocking suites:
    ```
    FAIL src/features/mcpConnect/ui/ConnectMcpPage.test.tsx
      ● Test suite failed to run
        TypeError: Cannot read properties of undefined (reading 'replace')
    Test Suites: 1 failed, 7 passed, 8 total
    ```
  - It reproduced on a second run, with this stack:
    ```
    at stripTrailingSlashes (src/config/apiOrigin.ts:4:16)
    at apiOrigin (src/config/apiOrigin.ts:7:10)
    at Object.<anonymous> (src/services/httpClient.ts:13:21)
    at Object.<anonymous> (src/features/auth/services/authService.ts:12:1)
    at Object.<anonymous> (src/features/auth/state/authSlice.ts:5:1)
    ```
  - With `httpClient.ts` reverted to base, the same suite passes: `Tests: 12 passed, 12 total`.
  - Today `baseURL: API_BASE_URL` with an undefined value is harmless. The design's `baseURL: apiOrigin()` turns it into a crash when the module loads. Task 3.1's acceptance signal ("the full frontend jest suite still compiles and passes") is therefore false as written. The executor would hit this and have to improvise, either by editing a passing test (the "fixture change is a symptom" pattern) or by quietly changing the strip.
  - The same hazard applies at module load to `useGoogleSignIn.ts:9` `LEGACY_KICKOFF` once it becomes `apiUrl(...)`. It also applies at call time to `preferencesSaveQueue`/`track` under any mock without `API_BASE_URL`.
  - The positive side of the probe: `uploadImageUrl.test.ts` (getter mock), `uploadApiOrigin.test.tsx`, `PublicDashboardViewerPage.uploadOrigin.test.tsx`, `dashboardCanvasImage.test.ts` and both `demoFixture` tests all pass unchanged under the call-time design. That confirms round-3 CR 1 is actually fixed.
- **Mutation-failability of the planned proofs.**
  - 3.5(a), a re-added bare fetch: lint and the 1.2 test would go red.
  - 3.5(b), the strip call removed: the trailing-slash test has a static mock with a trailing slash and asserts no `//api`, so it goes red regardless of test order.
  - 3.5(c) and selftest (b) to (d): the harness lints with the real config, so they are red when the block is removed or overridden.
  - The direct `stripTrailingSlashes` unit tests run production code.
  - All of these can fail.
- **AC trace:**
  - AC1 (run-events uses `API_BASE_URL`): tasks 1.2 and 3.3.
  - AC2 (sweep): task 2.1 plus the inventory.
  - AC3 (guard proved red by mutation): tasks 1.3, 3.4 and 3.5(a)/(c).
  - AC4 (trailing slash stripped): Decision 1, task 1.2 and task 3.5(b).
  - AC5 (empty base in dev/e2e): the existing `pipelineRunFanout.test.ts` root-relative assertions and task 4.2's e2e run.
  
  Every AC has a task and a failable proof. AC "suite still passes" is the gap above.

### Verdict: REFUTE

### Change Requests

1. **Specify how `apiOrigin()` behaves when an existing test's `config/env` mock lacks `API_BASE_URL`, so the full jest suite stays green without improvising.**
   - The evidence is above. `ConnectMcpPage.test.tsx:14-18` mocks `config/env` without `API_BASE_URL` and loads `httpClient` through `authSlice.ts` → `authService.ts`. The planned `baseURL: apiOrigin()` with `value.replace(...)` then throws `TypeError` when the module loads, and the suite fails to run.
   - Pick one option and record it in design.md Decision 1 and in task 3.1.
   - **(a) Make the strip tolerate a missing value.** For example, `apiOrigin()` returns `stripTrailingSlashes(API_BASE_URL ?? "")`, with a one-line comment saying a factory mock may omit the export. This keeps every existing test unchanged.
     - Confirm this does not trip any type-aware lint rule. If it does, use `String(API_BASE_URL ?? "")` or an explicit `typeof` check.
     - Add a unit test proving `apiOrigin()` returns `""` under a mock without `API_BASE_URL`.
     - Mutation 3.5(b) must still turn the trailing-slash test red.
   - **(b) Name `ConnectMcpPage.test.tsx` as a test that must change**, and add `API_BASE_URL: ""` to its mock factory with the stated reason. Its behaviour assertions stay unchanged.
   - Either way, task 3.1's acceptance must explicitly list running the full suite, and the `ConnectMcpPage` suite in particular. It should also note that `useGoogleSignIn.ts`'s module-level `LEGACY_KICKOFF` will call `apiOrigin()` at load once converted.

### Non-blocking notes

- The guard's non-first-argument `httpClient` exemption is still present. It is harmless, as round 3 noted.
- `uploadImageUrl.ts`'s `UPLOADS_PATH_PREFIX = "/api/uploads/image/"` const and the `resolveUploadImageUrl` prefix matching will be flagged by the guard. Classify them in the inventory: disable with a reason, or restructure. The ~25 disable threshold looks safe.
- `commandRegistry.test.ts` also omits `API_BASE_URL`, but it does not reach `httpClient` or any `apiUrl` caller (traced: 5 modules), so it is unaffected today.
