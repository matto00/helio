## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `6bb9039d637dd8031db794d39ac52b425f916121`. Base resolved live: `resolve-review-base.sh <wt> main origin` printed `bd51630fc06e36c62a845ee9634c107ac170a389` (exit 0). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/resolve-api-urls-origin/hel-2117`. I read lane-constraints.md in full. I read no .env file and made no prod access. I started no servers.

### What I verified (with evidence)

**The merge after the evaluator's PASS**
- `git diff --stat d13fe945d 6bb9039d6 -- frontend eslint.config.cjs .husky .github` is empty. The merge did not touch frontend code, the lint config or the hooks.
- The merge is not strictly "e2e-only". It also changes `helio-mcp/scripts/*`, `scripts/landing-captures/run.mjs`, `scripts/prune-orphan-conversation-folders.mjs` and one root `package.json` line (`check:e2e-db-guard:selftest`). None of these feeds the frontend jest suite. The driver's claim that the full frontend jest suite does not need re-running after the merge holds, though its wording was imprecise.

**Red-first commit 2ff9d3137**
- `git show --stat` shows the commit holds only test files, the guard harness and its selftest, planning artifacts and red `.txt` files. It contains no implementation.
- The commit body states the `--no-verify` bypass and its reason, as CLAUDE.md requires.
- `evidence/1.2-red-jest.txt` records 5 failing suites. The 3 origin suites received root-relative URLs. The 2 `apiOrigin` suites failed with TS2307 because the module did not exist yet.
- `evidence/1.3-red-guard.txt` records the harness at exit 1 with all 7 expected reports missing.
- The evaluator separately re-ran the red commit in a throwaway worktree.

**Acceptance criteria**

1. **The run-events stream is built from the API origin.**
   - `pipelineRunFanout.ts:272` and `usePipelineRunEvents.ts:195` call `fetch(apiUrl(`/api/pipelines/${pipelineId}/run-events`))`.
   - The same bug at `pipelineRunFanout.ts:204` (`runs/latest`) is also fixed.
   - `apiUrl` is `${apiOrigin()}${path}`, and `httpClient` uses `baseURL: apiOrigin()`, so both builders share one origin.
   - Tests: `pipelineRunFanout.origin.test.ts` and `usePipelineRunEvents.origin.test.ts` assert the exact `https://api.example.test/...` URLs. They passed in my run (below).
2. **Repo-wide sweep.** I ran my own grep for every sink in non-test `frontend/src`: `fetch(`, `fetchImpl(`, `EventSource`, `sendBeacon`, `window.open`, `location.*`, `new URL(`, `XMLHttpRequest`, `.src =` and `download =`.
   - Every API `fetch` now goes through `apiUrl`: fanout ×2, hook, `draftPreviewClient`, `preferencesSaveQueue`, `track`, `betaRequest`.
   - `mcpConnectService` targets the MCP origin, not `/api`.
   - `navigateTo` and `main.tsx` take SPA paths or a URL passed in.
   - `API_BASE_URL` is now read only in `config/apiOrigin.ts` (plus `env.ts`, which defines it, and `envMock.ts`).
   - Path constants: `BASE_PATH`, `REFINEMENTS_ENDPOINT` and `foldersPath` each reach only `httpClient.*` calls (grep traced every use).
   - Backend: only `UploadRoutes.scala:63` and the cookie `Path` emit a root-relative `/api` string. This matches the inventory.
   - No stream bypasses `httpClient` except the 3 `getReader` sites, all of which are fixed or converted.
   - The inventory in design.md is complete against my sweep.
3. **Guard, red by mutation.**
   - `npm run check:api-url-guard` printed `OK`, and its `:selftest` printed `OK` (both exit 0).
   - `npm --prefix frontend run lint` exited 0, so the root config applies to `frontend/src`. The 3.5a evidence shows it reporting at `frontend/src/.../pipelineRunFanout.ts:272:28`, and the evaluator re-did that mutation.
   - My own adversarial probe (`/home/matt/Development/helio/.concertino/scratch/HEL-2117/skeptic-guard-probe.mjs`, linting snippets against the real config, read-only) gave 0 misses across 15 cases:
     - reported: a JSX `href={`/api/...`}`, exact `"/api"`, an object `url:` property, a `String.raw` tag, `as const`, `sendBeacon`, `location.assign`, a `landing/` file and an `<img src>` at the `src/` root;
     - not reported: `fetch(apiUrl(...))` nested, `httpClient.post` with a template, and a regex literal;
     - `no-restricted-imports` fires on a 3-level relative import and on `./env` inside `config/`.
   - The guard and its selftest are wired into the root `package.json`, `.husky/pre-commit` and `ci.yml`, beside `check:eslint-ts-rules`.
   - No other config block sets `no-restricted-syntax` or `no-restricted-imports`, so nothing is overridden today.
4. **Trailing slash stripped.**
   - `stripTrailingSlashes` lives in `config/apiOrigin.ts` and runs inside `apiOrigin()` at call time. `env.ts` is jest-mapped, so the strip lives in code that jest actually executes.
   - `pipelineRunFanout.trailingSlash.test.ts` has a static mock with a trailing slash and never strips. It passed in my run.
   - Mutation 3.5b (strip removed) turned it red with `//api`. This is recorded in evidence and re-done independently by the evaluator.
   - Standing constraint C1 is satisfied.
5. **Dev and e2e unchanged.**
   - `envMock.ts` has `API_BASE_URL = ""`. `apiOrigin()` returns `""`, so URLs stay root-relative.
   - The existing fanout and hook suites, which run against the empty base, still pass.
   - The `?? ""` tolerance is proved by `apiOrigin.tolerance.test.ts` and mutation 3.5d.
   - E2E: `evidence/4.2-e2e.txt` reports 45 passed across the run-status and image specs, and the evaluator observed a live root-relative `run-events` stream returning 200 `text/event-stream`.

**Gates I re-ran (worktree, after `cd frontend && nice -n 19 npm ci`)**
- `npm --prefix frontend run lint`: exit 0
- `npm --prefix frontend run typecheck`: exit 0
- `npm run format:check`: exit 0 ("All matched files use Prettier code style!")
- `npm run check:api-url-guard`: `check-api-url-guard: OK`, exit 0
- `npm run check:api-url-guard:selftest`: `check-api-url-guard selftest: OK`, exit 0
- Targeted jest: the 5 new suites plus every touched module's tests (fanout, hook, uploadImageUrl, ConnectMcpPage, commandRegistry, draftPreview, preferencesSaveQueue, telemetry, betaRequest, Google sign-in, httpClient, Login/Register, landing), 3 workers, lane `DATABASE_URL` exported. Result: `Test Suites: 39 passed, 39 total` / `Tests: 294 passed, 294 total`.
- I did not re-run the full frontend jest suite. The evaluator's full run (1204/1204 suites) was at d13fe945d, and the merge changed no file under `frontend/`.

**CORS**
- `ApiRoutesTree.scala:88-89` opens `cors(corsSettings)` around the tree.
- `PipelineRunLatestRoutes` (:295) and `PipelineRunStreamRoutes` (:298) are mounted inside it.
- `corsSettings` (`ApiRoutesServiceWiring.scala:316`) starts from the Pekko defaults, which allow credentials, and allows GET. This is the same treatment the axios routes already get in prod.

**UI judgment (step 4)**
- Not applicable. The diff changes no markup, styles or layout, only URL construction, so there is no visual surface to judge. I started no servers and took no screenshots.

**Evidence soundness**
- No claim in this review rests on mtime or directory ordering.

### Verdict: CONFIRM

### Non-blocking notes
- `evidence/4.2-e2e.txt` is a prose summary of the Playwright run, not the runner's raw output. The evaluator's own live check and the `hel1643` run corroborate it, so the gap is not load-bearing here.
- `httpClient.ts:44-50`: the `eslint-enable` sits inside the `if` body (the evaluator noted this too). It is cosmetic.
- `ci.yml` grew by 3 lines in a file already over 1000 lines. It is a workflow config, not source.

### Follow-up candidates (not filed)
1. Restrict direct `import.meta.env.VITE_API_BASE_URL` reads outside `config/env.ts`: a `no-restricted-syntax` selector on `MemberExpression[property.name='VITE_API_BASE_URL']`. Today the env read could bypass the strip.
2. Narrow the guard's `httpClient` exemption to the request verbs (`callee.property.name` in `get|post|put|patch|delete|request`).
3. A leading-interpolation template (`${x}/api/...`) is not seen by the guard. Design Risk 0 accepted this, and no such site exists today.
4. After release, the owner checks prod: `run-events` and `runs/latest` go to the Cloud Run origin, are credentialed, carry CORS headers, and the run-status chip updates live. This is already in the Migration Plan.
