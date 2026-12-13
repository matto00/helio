## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed cold against the tree at 277464faf5492b1281fc1a85af1881ac841f52d3 (planning artifacts untracked, nothing committed). Earlier verdicts were not relied on.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ... branch=bug/resolve-api-urls-origin/hel-2117`.
- **Current state claims in design.md "Context" hold:**
  - `frontend/src/config/env.ts:1` `API_BASE_URL = import.meta.env.VITE_API_BASE_URL ?? ""` has no strip. `MCP_ORIGIN` strips.
  - `frontend/jest.config.cjs:12` maps `^.*/config/env$` to `src/test/envMock.ts` (`API_BASE_URL = ""`). Since the mapper matches the raw specifier, `apiOrigin.ts` importing `"../config/env"` is mocked and `"./env"` is not, as Decision 1 says.
  - Bare sites: `pipelineRunFanout.ts:203` (`runs/latest`), `:271` (`run-events`), `usePipelineRunEvents.ts:194` (`run-events`).
  - `${API_BASE_URL}` sites: `betaRequest.ts:19`, `draftPreviewClient.ts:160`, `preferencesSaveQueue.ts:35`, `useGoogleSignIn.ts:9`, `track.ts:94`, `uploadImageUrl.ts:20`. These are all the non-test importers of `API_BASE_URL` apart from `httpClient.ts`.
  - `eslint.config.cjs` has no `no-restricted-syntax` or `no-restricted-imports` today, so the new blocks replace nothing.
  - Precedent `scripts/check-eslint-ts-rules.mjs` takes an optional config path, and its selftest writes fixtures under `os.tmpdir()`. It is wired at `package.json:65-66`, `.husky/pre-commit:30-31` and `ci.yml:89-90`, so the plan to mirror it is concrete.
  - CORS: `ApiRoutesTree.scala` wraps routes in `cors(corsSettings)`. Task 2.2 confirms the run-events and latest-run routes are inside it.
- **The guard selectors work.** I ran a probe (`/home/matt/Development/helio/.concertino/scratch/HEL-2117/skeptic-d3-selector-probe.mjs`) with ESLint's Node API, the main checkout's node_modules and the worktree's REAL `eslint.config.cjs` plus the Decision 3 block. All 15 design cases came out as intended:
  - Flagged (bad): `fetch`, template `fetch`, `EventSource`, `window.open`, JSX `<img src>`, a const, and a bare `"/api"`.
  - Not flagged (ok): `apiUrl(...)` (literal and template), `httpClient.get`, a comment, `"/apiary"`, and `*.test.ts`, `features/x/test/` and `src/test/` paths.
  - The one mismatch was my own extra case: a string `/api` passed as a NON-first argument of an `httpClient` call is exempt. That matches the design's wording ("an argument of a member call on httpClient") and does no harm.
- **The `no-restricted-imports` entry works.** I probed it with `/home/matt/Development/helio/.concertino/scratch/HEL-2117/skeptic-d3-imports-probe.mjs`, using `patterns: [{group: ["**/config/env"], importNames: ["API_BASE_URL"]}]`:
  - It reports `"../config/env"` and `"../../../config/env"`.
  - It allows `MCP_ORIGIN`, and allows the import in `config/apiOrigin.ts` when that file is turned off.
  - It does NOT report `"./env"` from inside `config/` (see the non-blocking notes).
- **Empty-base (dev/e2e) proof already exists and can fail.** `pipelineRunFanout.test.ts:120-126` asserts the exact root-relative `/api/pipelines/pipe-1-1/run-events` and `/runs/latest` under the default envMock `""`. Any prefix leak turns it red.
- **AC trace:**
  - AC1: tasks 1.2 and 3.3.
  - AC2: task 2.1 plus the inventory.
  - AC3: tasks 1.3, 3.4, 3.5(a) and (c).
  - AC4: Decision 1, task 1.2 (both forms) and task 3.5(b).
  - AC5: existing empty-base assertions and the e2e run in 4.2.
  
  Every AC has a task.
- **File length:** `pipelineRunFanout.ts` has 367 lines and `usePipelineRunEvents.ts` has 261. Both have room. Task 4.3 checks them.

### Verdict: REFUTE

### Change Requests

1. **A load-time `API_ORIGIN` const breaks the existing upload tests that task 3.2 says "still pass", and makes Decision 4's "mutable mock" option unsound.**
   - Decision 1 defines `API_ORIGIN = stripTrailingSlashes(API_BASE_URL)`, which runs once when the module loads.
   - `frontend/src/services/uploadImageUrl.test.ts:4-9` mocks `config/env` with a getter read at CALL time: `get API_BASE_URL() { return mockEnv.base; }`. It sets `mockEnv.base = ""` at `:23` and `:55` and expects root-relative `/api/uploads/image/<id>`.
   - Today that works because `uploadImageUrl.ts:20` reads `API_BASE_URL` on every call. Task 3.2 routes `uploadImageUrl` through `apiUrl`, and so through `API_ORIGIN`. The value is then fixed when `apiOrigin.ts` is first imported, which happens through the hoisted import of `./uploadImageUrl`. Either the getter is read while `const mockEnv` is still uninitialised (ReferenceError on import), or it captures `"https://api.example.test"` and the two empty-base cases fail. In both cases task 3.2's "Existing uploadImageUrl tests still pass" is false.
   - The executor would then have to edit a passing test to get green. That is the "fixture change is a symptom" pattern this repo treats as a defect.
   - The same mechanism breaks Decision 4's alternative ("or a mutable mock read at call time") for the trailing-slash fanout test. A getter changed between tests cannot change a const that was already computed. The trailing-slash case would silently see whichever value was set at load, so its red/green would depend on test order.

   Required revision: pick one design and state it in design.md and tasks 1.2 and 3.1–3.2.
   - (a) Make the origin a function read at call time, for example `apiOrigin()`, which returns `stripTrailingSlashes(API_BASE_URL)` on each call. `apiUrl` calls it per request. `httpClient`'s `baseURL` may still take it once at `axios.create`. Existing getter-based tests then keep passing unchanged, and the strip stays in one jest-executed place (C1 still holds: removing the strip call turns the trailing-slash test red).
   - (b) Keep the const, list `uploadImageUrl.test.ts` as a test that must change, give the reason, and specify the new shape: separate files per base, or `jest.isolateModules`/`jest.resetModules` around a re-import. Then remove "mutable mock" as an option in Decision 4.
   
   Either way, task 1.2's trailing-slash fanout test must say how its base is set (its own file-level static mock, or isolateModules) so that mutation 3.5(b) is guaranteed to turn it red.

### Non-blocking notes

- `no-restricted-imports` with `group: ["**/config/env"]` does not match the `"./env"` specifier, so another module inside `frontend/src/config/` could import `API_BASE_URL` unflagged (probe above). Adding `"./env"` to the group, or scoping the pattern to `["**/config/env", "./env"]`, closes it cheaply. The selftest's restricted-import case could cover it too.
- Task 3.5 lists three mutations. Selftest (d), the removed `no-restricted-imports` entry, covers the imports guard mechanically. That is enough, but the PR should say the imports entry has no separate production-code mutation.
- Disables for indirect httpClient arguments (the `pipelineServiceRuns.ts:32-33` ternary, `foldersPath`, `REFINEMENTS_ENDPOINT`, `shellRouting.ts:10`, the `httpClient.ts:45-47` `includes` checks) look comfortably under the ~25 stop threshold.
