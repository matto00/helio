## Standing Constraints

- [C1] Every guard/strip proof must be failable by mutation against PRODUCTION code: a test whose own mock applies the behaviour is not proof; the lint guard harness lints with the real eslint.config.cjs and exempt cases assert no no-restricted-syntax message (not no messages).

## 1. Red first

- [x] 1.1 Install root AND frontend dependencies: `nice -n 19 npm ci` at the worktree root (eslint/typescript-eslint are root devDependencies), then `cd frontend && nice -n 19 npm ci`. Verify with `npm --prefix frontend run lint` exiting 0 on the unchanged tree.
- [x] 1.2 Write failing jest tests with `config/env` mocked to `API_BASE_URL: "https://api.example.test"` asserting the exact fetch URL of `pipelineRunFanout.ts` run-events and runs/latest and `usePipelineRunEvents.ts` run-events; plus, in its OWN test file with a file-level static `jest.mock` of `config/env` (`API_BASE_URL: "https://api.example.test/"`, the mock never strips), the fanout run-events assertion expecting `https://api.example.test/api/pipelines/<id>/run-events` (design Decision 4); plus direct unit tests of `stripTrailingSlashes` (`""`, `"https://api.x"`, `"https://api.x/"`, `"https://api.x///"`). Run them red, save the output as `.txt` under the change dir `evidence/`, and commit before any implementation.
- [x] 1.3 Write `scripts/check-api-url-guard.mjs` + `scripts/check-api-url-guard.selftest.mjs` (design Decision 3 harness: optional config path defaulting to the real root `eslint.config.cjs`; exempt cases assert no `no-restricted-syntax` message; selftest cases (a)-(d) from the design's selftest contract, fixture configs under `os.tmpdir()`); run the check red with the rule absent; commit the red `.txt`. The selftest must pass once 3.4 lands.

## 2. Sweep

- [x] 2.1 Grep `frontend/src` (non-test), `frontend/*.html`, `frontend/public/**` and backend-emitted URLs per design.md "Sweep inventory"; fill the inventory table in design.md with every hit and its verdict. Verify by re-running the grep and matching row count.
- [x] 2.2 Confirm backend CORS covers `run-events` and `runs/latest` (design Risk 1; skeptic round 1 cites `ApiRoutesTree.scala:88-89`); record file:line evidence in design.md.

## 3. Implementation

- [x] 3.1 Add `frontend/src/config/apiOrigin.ts` (`stripTrailingSlashes` and the call-time FUNCTION `apiOrigin()`, never a load-time const), importing `API_BASE_URL` from `"../config/env"` (NOT `"./env"`, with a comment explaining the mapper); switch `httpClient.ts` to `baseURL: apiOrigin()`. `apiOrigin()` tolerates a missing `API_BASE_URL` (`?? ""`, or a `typeof` check if lint objects); add a unit test that it returns `""` under a config/env mock without `API_BASE_URL`. Existing `uploadImageUrl.test.ts` and `ConnectMcpPage.test.tsx` must pass UNCHANGED. `useGoogleSignIn.ts`'s module-level `LEGACY_KICKOFF` will call `apiOrigin()` at load once converted, which is fine with the tolerant strip. The full frontend suite must run green. Verified by: the full frontend jest suite still compiles and passes, the strip unit tests pass, and the trailing-slash fanout test is green with the strip (after 3.3) and red with it removed (3.5(b)).
- [x] 3.2 Add `frontend/src/services/apiUrl.ts` (`apiUrl(path: \`/api/${string}\`)`, imports only `config/apiOrigin`); refactor `uploadImageUrl.ts` to use it; add a line to `services/README.md`. Existing uploadImageUrl tests still pass.
- [x] 3.3 Convert the three bare sites and every `${API_BASE_URL}/api/...` raw site from the inventory to `apiUrl`; tests from 1.2 pass.
- [x] 3.4 Add the `no-restricted-syntax` guard and the `no-restricted-imports` entry for `API_BASE_URL` (allowed only in `config/apiOrigin.ts`) to `eslint.config.cjs`, with the override-hazard comment; classify every flagged site (convert, or line-disable with reason); `npm --prefix frontend run lint` passes at zero warnings; `check:api-url-guard` and its selftest pass; wire them into root `package.json`, `.husky/pre-commit` and `.github/workflows/ci.yml` beside `check:eslint-ts-rules`.
- [x] 3.5 Mutations, each recorded as failing `.txt` evidence then reverted (verify each revert with `git diff`): (a) re-add a bare `fetch(\`/api/pipelines/${pipelineId}/run-events\`)` in `pipelineRunFanout.ts` → lint and the 1.2 test fail; (b) remove the `stripTrailingSlashes` call in `apiOrigin.ts` → the trailing-slash fanout test fails; (c) delete the guard block from `eslint.config.cjs` → `check:api-url-guard` fails.

## 4. Verification

- [x] 4.1 `npm --prefix frontend run typecheck`, `lint`, `format:check`, `node scripts/check-landing-build.mjs` (or its npm script; landing bundle stays axios-free), and the full frontend jest suite (3 workers) pass.
- [x] 4.2 Lane DB + servers via start-servers.sh (DATABASE_URL exported in the same command); run the e2e specs that touch pipeline run-status and image panels/uploads (Playwright, 2 workers) and save results as evidence; stop servers.
- [x] 4.3 Check line counts of every touched file stay under ~400 (split any that crosses in this PR).
