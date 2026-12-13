## Context

See proposal.md (Why). Current state, verified at planning time on base 277464faf:

- `frontend/src/config/env.ts`: `API_BASE_URL = import.meta.env.VITE_API_BASE_URL ?? ""` (no trailing-slash strip); `MCP_ORIGIN` already strips with `.replace(/\/+$/, "")`. Jest maps `config/env` to `src/test/envMock.ts` (`API_BASE_URL = ""`); per-file overrides use `jest.mock(".../config/env", ...)` (precedent `dashboardCanvasImage.test.ts`, HEL-2104's tests).
- `frontend/src/services/httpClient.ts`: axios `baseURL: API_BASE_URL`. Axios joins `baseURL` and a relative `url` with its own `combineURLs` (strips the base's trailing slash), so every `httpClient.get("/api/...")` already targets the API origin. Those ~200 sites are SAFE and out of scope except as the allowed builder.
- `frontend/src/services/uploadImageUrl.ts` (HEL-2104): `${API_BASE_URL}${"/api/uploads/image/"}${id}`.
- Raw `fetch` sites that already prefix `${API_BASE_URL}`: `draftPreviewClient.ts:160`, `preferencesSaveQueue.ts:35`, `telemetry/track.ts:94`, `useGoogleSignIn.ts:9` (`LEGACY_KICKOFF`), `landing/betaRequest.ts` (executor confirms).
- Raw `fetch` sites with a BARE root-relative `/api` URL (the bug): `features/panels/services/pipelineRunFanout.ts:203` (`/runs/latest`) and `:271` (`/run-events`); `features/pipelines/hooks/usePipelineRunEvents.ts:194` (`/run-events`). The ticket named only :271; :203 and the hook are the same bug.
- Root-relative `/api` strings that are NOT browser URLs (expected safe; executor confirms each): `landing/shellRouting.ts` `PASS_THROUGH_PREFIXES` (path matching of the current location), `pwaConfig.ts` (Workbox route patterns), comments, `httpClient.ts` interceptor `url.includes(...)` checks.
- `eslint.config.cjs` is the flat config at repo root (128 lines); frontend lint is `eslint src --max-warnings=0`.

## Goals / Non-Goals

**Goals:** every browser request/URL to the API targets `API_BASE_URL`; exactly one string-joining helper for raw (non-axios) API URLs; a full sweep inventory recorded below; a lint guard proved red by mutation; trailing-slash normalisation at the definition.

**Non-Goals:** backend changes (unless the CORS check in Risk 1 finds a gap, which would be escalated, not silently fixed); changing axios call sites; rewriting stored URLs; helio-mcp (`helio-mcp/` is a Node service, not a browser client, out of scope); `e2e/` and test files.

## Decisions

1. **Normalise once, in code jest executes.** `env.ts` is jest-mapped to `envMock.ts`, so a strip written in `env.ts` never runs under test and any test of it would be unfailable (skeptic round 1, CR 2). Instead:
   - `env.ts` keeps exporting the raw `API_BASE_URL` (unchanged).
   - New `frontend/src/config/apiOrigin.ts` (NOT matched by the `^.*/config/env$` mapper) imports `API_BASE_URL` from `"../config/env"`. That specifier is deliberate: the mapper matches the RAW import specifier, so `"./env"` would load the real `import.meta` module (TS1343 under ts-jest) and bypass a test's `jest.mock`. A one-line comment states this (skeptic round 2, CR 1). The module exports a FUNCTION `apiOrigin()` that returns `stripTrailingSlashes(API_BASE_URL ?? "")` on every call. The `?? ""` is there because an existing factory mock may omit the export: `ConnectMcpPage.test.tsx:14-18` loads `httpClient` with no `API_BASE_URL` (skeptic round 4, CR 1, option a). A unit test proves `apiOrigin()` returns `""` under such a mock. If a type-aware lint rule rejects `?? ""` on a `string`, use a `typeof API_BASE_URL === "string"` check instead. The module also exports plus the pure `stripTrailingSlashes(value)` (`value.replace(/\/+$/, "")`). It is not a load-time const (skeptic round 3, CR 1, option a). `uploadImageUrl.test.ts` mocks `config/env` with a getter read at call time and switches the base between tests; a const computed at import time would freeze one value and break those passing tests.
   - `apiUrl.ts` calls `apiOrigin()` on each call. `httpClient.ts` passes `apiOrigin()` once to `axios.create({ baseURL })`, which is fine in production because the base is fixed at build time. No other module reads `API_BASE_URL`: an ESLint `no-restricted-imports` entry (`importNames: ["API_BASE_URL"]`, patterns `**/config/env` and `./env`) allows it only in `config/apiOrigin.ts`. `MCP_ORIGIN` keeps its existing strip in `env.ts` and is out of scope.
   - Proof: a test that mocks `config/env` with `API_BASE_URL: "https://api.example.test/"` and asserts the fanout's `run-events` fetch URL is exactly `https://api.example.test/api/pipelines/<id>/run-events` runs through the production strip in `apiOrigin.ts`. Mutation: remove the `stripTrailingSlashes` call in `apiOrigin.ts` → that test goes red (recorded). `stripTrailingSlashes` is also unit-tested directly with `""`, `"https://api.x"`, `"https://api.x/"` and `"https://api.x///"`. The mock never applies the strip itself.
   Alternative (strip in each builder) rejected: that is N places to forget.
2. **One helper: `apiUrl(path)` in `frontend/src/services/apiUrl.ts`.** Returns `${apiOrigin()}${path}`, so the origin is read at call time. It imports only `config/apiOrigin`, never `httpClient`/axios, because `landing/betaRequest.ts` keeps axios out of the landing bundle and `scripts/check-landing-build.mjs` exists. `path` must start with `/api/` (typed as a template-literal type `` `/api/${string}` `` so a non-API path is a type error). `uploadImageUrl.ts` is refactored to call `apiUrl` (so there are not two joiners), and every raw-fetch/navigation site above (fixed and already-correct alike) is converted to `apiUrl(...)`, so the guard below has one allowed shape instead of tolerating hand-rolled `${API_BASE_URL}/api/...` templates. Alternative (leave the already-correct `${API_BASE_URL}` templates): rejected because the guard could then only be satisfied by recognising that template shape, which is easy to get subtly wrong (e.g. `${API_BASE_URL ?? ""}`) and is exactly the "third builder" the brief forbids.
3. **Guard: ESLint `no-restricted-syntax` in `eslint.config.cjs`**, scoped to `frontend/src/**/*.{ts,tsx}`. It ignores `**/*.test.{ts,tsx}`, `frontend/src/test/**`, `frontend/src/**/test/**` (co-located fixtures such as `features/dashboards/test/PublicDashboardViewerPageLayoutFixtures.tsx`) and `__tests__`. The selectors were verified by the round-1 skeptic (19 cases, 0 mismatches): `Literal[value=/^\/api(\/|$)/]:not(:matches(CallExpression[callee.name='apiUrl'], CallExpression[callee.object.name='httpClient']) > Literal)` plus the `TemplateLiteral[quasis.0.value.raw=...]` twin. A comment beside the block warns that a later block setting `no-restricted-syntax` for overlapping files would silently replace these selectors; the harness below catches that. It reports any string `Literal` whose value matches `^/api(/|$)` and any `TemplateLiteral` whose first quasi matches the same, EXCEPT when that node is (a) the first argument of `apiUrl(...)`, or (b) an argument of a member call on `httpClient` (`httpClient.get|post|put|patch|delete|request(...)`). Comments are never AST nodes, so no comment false positives. Implementation via selectors with `:not(...)` parent conditions; if the parent-exclusion selector cannot express a case cleanly, a tiny local rule module in `eslint-rules/` (loaded as a local plugin) is acceptable — executor picks and records why.
   - Every remaining literal the guard flags is classified in the inventory below: converted to `apiUrl`/`httpClient`, or kept with a line-level `// eslint-disable-next-line no-restricted-syntax -- HEL-2117: <reason>` (e.g. path-matching prefixes, Workbox patterns). Service modules that build a path in a const and pass it to `httpClient` (e.g. `REFINEMENTS_ENDPOINT`, `foldersPath`) are restructured only if cheap; otherwise disabled with reason "passed to httpClient (axios baseURL)". The disable count is recorded in the inventory; if it exceeds ~25 the executor stops and reports, since that would mean the rule shape is wrong.
   - **Red proof harness (skeptic round 1, CR 1, option a):** `scripts/check-api-url-guard.mjs` plus `scripts/check-api-url-guard.selftest.mjs`, modelled on `scripts/check-eslint-ts-rules.mjs` and its selftest. It is wired into root `package.json` (`check:api-url-guard` and `:selftest`), `.husky/pre-commit` and `.github/workflows/ci.yml`, beside the `check:eslint-ts-rules` entries. It is node-native, with no jest. It lints fixture snippets via ESLint's Node API using the REAL root `eslint.config.cjs` (the file the check loads, so it is red with the rule absent and red if a later block overrides it), with `filePath` set to production paths under `frontend/src/`. These must each report a `no-restricted-syntax` message: `fetch("/api/x")`, `` fetch(`/api/p/${id}/run-events`) ``, `new EventSource("/api/x")`, `window.open("/api/x")`, `<img src="/api/x" />`, `const u = "/api/x"`. These must report NO `no-restricted-syntax` message (other rules may fire): `apiUrl("/api/x")`, `httpClient.get("/api/x")`, `// see /api/x`, `"/apiary"`, and the bad snippet with a `*.test.ts` path or a `frontend/src/features/x/test/` path. It also asserts the `no-restricted-imports` entry: importing `API_BASE_URL` from `../config/env` reports in `services/foo.ts` and does not in `config/apiOrigin.ts`. Red run: execute the check before the rule exists and commit the failing output.
   - **Selftest contract (skeptic round 2, CR 2).** Following the `check-eslint-ts-rules` precedent, the check takes an optional config path (default: the real root `eslint.config.cjs`). The selftest asserts:
     - (a) the check is green on the real config;
     - (b) it is red on a fixture config with the `no-restricted-syntax` guard block removed;
     - (c) it is red on a fixture config that appends a later block setting `no-restricted-syntax` for `frontend/src/**` with different selectors (the override hazard);
     - (d) it is red on a fixture config with the `no-restricted-imports` entry removed.

     Fixture configs are written under `os.tmpdir()` (as in the precedent), never in the repo. Both new rule blocks are scoped to `frontend/src/**/*.{ts,tsx}` non-test files. Plus the literal mutation: re-add the bare `fetch(\`/api/pipelines/${id}/run-events\`)` in `pipelineRunFanout.ts`, run `npm --prefix frontend run lint`, record the failure, revert.
4. **Fix the three bare sites** via `apiUrl`. Tests with `config/env` mocked to `https://api.example.test` assert the exact `fetch` URL for: fanout `run-events`, fanout `runs/latest`, and the hook's `run-events`. The trailing-slash case lives in its OWN test file (for example `pipelineRunFanout.trailingSlash.test.ts`). That file has a file-level static `jest.mock` of `config/env` with `API_BASE_URL: "https://api.example.test/"` and expects `https://api.example.test/api/pipelines/<id>/run-events`. Because the mock never strips, mutation 3.5(b) is guaranteed to turn it red regardless of test order. Each test is committed red first, against the unfixed code (C12).
5. **CSRF/credentials unchanged.** The raw fetches keep `credentials: "include"`; GETs need no CSRF header.

## Sweep inventory

Filled in by the executor (task 2.1) from a full grep of `frontend/src` (non-test) for `/api` in string literals and template heads, plus every `fetch(`, `EventSource`, `sendBeacon`, `window.open`, `location.(href|assign|replace)`, `new URL(`, JSX `src=`/`href=`/`action=`, `<form action>`, and service-worker/Workbox config. Columns: file:line, sink, before, verdict (fixed via apiUrl / httpClient-safe / not-a-URL / disabled with reason). Also checked: `frontend/*.html` (`app.html`, `index.html`, `privacy.html`, `terms.html`) and `frontend/public/**` for `/api`.

Inventory row classes also include **backend-emitted root-relative URLs**: the round-1 skeptic found only `UploadRoutes.scala:63` (`/api/uploads/image/<id>`, resolved client-side by HEL-2104's builder) and `OAuthBindingCookie.Path` (a cookie path, not a URL). The executor re-confirms both.

### Sweep inventory (filled, task 2.1)

Method: `grep -rnE "[\"'\`]/api(/|[\"'\`])" frontend/src` (non-test: 200 lines, of which the vast majority are `httpClient.<verb>("/api/...")` arguments, which the guard exempts), plus a second grep for the sinks `fetch(`, `EventSource`, `sendBeacon`, `window.open(`, `location.(href|assign|replace)`, `new URL(`, JSX `src=`/`href=`/`action=`, and a third for every `API_BASE_URL` use. Cross-check: after the change `eslint src` reports 0 problems with the guard on, so every remaining `/api`-leading literal outside an `apiUrl(...)`/`httpClient.<verb>(...)` argument carries one of the 10 reasoned disables below.

| file:line (base 277464faf) | sink | before | verdict |
| --- | --- | --- | --- |
| `features/panels/services/pipelineRunFanout.ts:203` (runs/latest) | `fetch` | bare `/api/pipelines/${id}/runs/latest` | BUG, fixed via `apiUrl` |
| `features/panels/services/pipelineRunFanout.ts:271` (run-events) | `fetch` | bare `/api/pipelines/${id}/run-events` | BUG, fixed via `apiUrl` |
| `features/pipelines/hooks/usePipelineRunEvents.ts:194` | `fetch` | bare `/api/pipelines/${id}/run-events` | BUG, fixed via `apiUrl` |
| `features/pipelines/services/draftPreviewClient.ts:160` | `fetch` | `${API_BASE_URL}/api/...` | correct but hand-rolled, converted to `apiUrl` |
| `features/auth/services/preferencesSaveQueue.ts:35` | `fetch` | `${API_BASE_URL}/api/users/me/preferences` | converted to `apiUrl` |
| `features/telemetry/track.ts:94` | `fetch` | `${API_BASE_URL}/api/events` | converted to `apiUrl` |
| `features/auth/ui/useGoogleSignIn.ts:9` | `LEGACY_KICKOFF`, passed to `navigateTo` (`location.assign`) | `${API_BASE_URL}/api/auth/google` | converted to `apiUrl` (called at module load, fine with the tolerant strip) |
| `landing/betaRequest.ts:19` | `fetchImpl` | `${API_BASE_URL}/api/beta-access/request` | converted to `apiUrl` (imports no axios, landing bundle unchanged) |
| `services/uploadImageUrl.ts:20` | URL builder | `${API_BASE_URL}${prefix}${id}` | converted to `apiUrl` (one joiner) |
| `services/uploadImageUrl.ts:8` (`UPLOADS_PATH_PREFIX`) | prefix constant | `"/api/uploads/image/"` | disabled: prefix matched against stored URLs and joined by `apiUrl()` |
| `services/httpClient.ts:13` | axios `baseURL` | `API_BASE_URL` | converted to `apiOrigin()` |
| `services/httpClient.ts:45-47` | `url.includes(...)` on the request path | `"/api/auth/me"`, `".../mfa"`, `".../google/start"` | not-a-URL, one block disable |
| `landing/shellRouting.ts:10` | `PASS_THROUGH_PREFIXES` | `"/api/"` | not-a-URL (matched against the current location), disabled |
| `pwaConfig.ts:67` | Workbox `/^\/api\//` regex | regex literal, not a string/template | not matched by the guard, network-only invariant unchanged |
| `features/ask/services/askService.ts:57-58` | `httpClient.post(askPath(...))` | path from a helper | passed to httpClient (axios baseURL), block disable |
| `features/assistant/services/assistantConversationsService.ts:15` | `BASE_PATH` for `httpClient` | `"/api/assistant-conversations"` | passed to httpClient, disabled |
| `features/dashboards/services/refinementService.ts:12` | `REFINEMENTS_ENDPOINT` for `httpClient` | `"/api/refinements"` | passed to httpClient, disabled |
| `features/folders/services/resourceFolderService.ts:11` | `foldersPath` for `httpClient` | template | passed to httpClient, disabled |
| `features/pipelines/services/pipelineServiceRuns.ts:32-33` | `url` for `httpClient.post` | template ternary | passed to httpClient, block disable |
| `features/sources/services/dataSourceService.ts:77` | `base` for `httpClient.post` | two string literals | passed to httpClient, disabled |
| `features/sources/services/dataSourceService.ts:96-97` | `url` for `httpClient.get` | template ternary | passed to httpClient, block disable |
| ~200 other `httpClient.get/post/put/patch/delete("/api/...")` call sites | axios | root-relative path | SAFE: axios joins `baseURL` (now `apiOrigin()`), exempt in the guard |
| `features/panels/ui/ImagePanel.tsx:28` | `new URL(url, window.location.origin)` | validates a stored image URL, which `resolveUploadImageUrl` already resolved against the API origin | safe, no `/api` literal |
| `features/mcpConnect/services/mcpConnectService.ts:27` | `fetch` | `${origin}/oauth/pending` (MCP origin, not `/api`) | out of scope |
| `main.tsx:33`, `features/auth/utils/navigateTo.ts:3` | `location.assign` | SPA route paths / a URL passed in | no `/api` literal at the sink |
| `frontend/app.html`, `index.html`, `terms.html` | HTML | no `/api` | none |
| `frontend/privacy.html:188` | `<a href>` | `https://developers.google.com/terms/api-services-user-data-policy` | external, not a root-relative API URL |
| `frontend/public/**` | static assets | no `/api` | none |
| `frontend/vite.config.ts:101` | dev proxy key | `"/api"` | dev-only proxy, intended root-relative |
| backend `UploadRoutes.scala:63` | emitted `url` | `/api/uploads/image/<id>` | resolved client-side by `resolveUploadImageUrl` (HEL-2104), unchanged |
| backend `OAuthBindingCookie.Path` | cookie `Path` | `/api/auth/google` | a cookie path, not a URL |

Disable count: 10 directives (`grep -rn "eslint-disable.*HEL-2117" frontend/src`), covering the 16 reports the guard raised on the first run; under the ~25 ceiling, so the rule shape stands. No local rule module was needed: the selectors with `:not(:matches(...) > ...)` express the exemptions directly (the round-1 skeptic's probe held).

### CORS evidence (task 2.2)

`backend/src/main/scala/com/helio/api/ApiRoutesTree.scala:88-89` opens `handleRejections(TopLevelErrorHandlers.corsRejectionHandler) { cors(corsSettings) {`, and the scope runs to the closing braces at lines 370-371. `PipelineRunLatestRoutes` (:295) and `PipelineRunStreamRoutes` (:298) are mounted inside that scope, the same one every axios route sits in. `corsSettings` (`ApiRoutesServiceWiring.scala:317`) allows GET among its methods, and its allowed origins come from the `CORS_ALLOWED_ORIGINS` env var (`Main.scala:240`, set by `infra/deploy-backend.sh:123`). No gap: both fetches get the same CORS headers as the axios calls. Both are credentialed GETs with no custom header, so there is no preflight.

## Risks / Trade-offs

0. [Guard does not enforce `apiUrl` over a hand-rolled `${apiOrigin()}/api/...` template (its first quasi is empty)] → harmless, since that URL is correct, and the `no-restricted-imports` entry stops new modules reading the raw `API_BASE_URL`. Converting sites to `apiUrl` is a convention, and the PR says so.

1. [Backend CORS does not cover the SSE or latest-run route, so the fixed cross-origin fetch is blocked] → executor reads `ApiRoutes.scala` / `PipelineRunStreamRoutes.scala` / `PipelineRunLatestRoutes.scala` and confirms those routes sit inside the same CORS directive as the axios routes (credentials allowed, frontend origin allowed). A gap is a finding to report (escalate), not a silent backend change.
2. [Streaming fetch cross-origin] → `fetch` + `ReadableStream` works cross-origin with CORS; no EventSource is involved.
3. [Guard false negatives: a path assembled from pieces, e.g. `"/ap" + "i/x"`] → accepted; the guard targets the realistic shape. Stated in the PR.
4. [Cannot reproduce cross-origin in e2e] → e2e runs with empty `API_BASE_URL`; unit tests with a mocked origin are the proof; owner verifies live run-status in prod after release.
5. [File length] → new files small; touched files must not cross ~400 lines (check `pipelineRunFanout.ts` and `usePipelineRunEvents.ts` line counts before/after).

## Migration Plan

None. Ships with the next frontend release; rollback is a revert. Owner checks after release: open a pipeline, trigger a run, and confirm the run-status chip updates live (network tab: `run-events` request goes to the API origin and returns `text/event-stream`).

## Gate-Chain Implications Checklist

This change adds `scripts/check-api-url-guard.mjs` and `scripts/check-api-url-guard.selftest.mjs` to `.husky/pre-commit` (and CI), so the checklist applies.

- **What does it execute?** Plain `node` (no network, no server). The check builds an ESLint instance from the real root `eslint.config.cjs` and lints about a dozen in-memory snippets (`eslint.lintText`) with `filePath` set to paths under `frontend/src/`, asserting which snippets report `no-restricted-syntax` or `no-restricted-imports`. The selftest spawns the check as a child `node` process against the real config and against three fixture configs that wrap it.
- **What environment does it inherit, and from where?** The hook's environment from git, including `GIT_DIR`, `GIT_INDEX_FILE` and `GIT_WORK_TREE` when run from a linked worktree, plus the user's shell variables. The scripts read none of them: paths come from `import.meta.url` (the repo root), and ESLint runs with an explicit `cwd`. No git command is run, so a poisoned `GIT_DIR` has nothing to act on. The isolation test confirms it under a hook-shaped environment.
- **Does it write anything outside its own sandbox?** No. The check writes nothing. The selftest writes only throwaway fixture configs under `os.tmpdir()` (`mkdtempSync`, removed in a `finally`), never inside the repo, and reads the real config by absolute path.
- **Does it behave differently from a linked worktree than from a main checkout?** No. The repo root is derived from the script's own location, so the real `eslint.config.cjs` and `node_modules` resolve the same way in both; it was run from this linked worktree during delivery, and from the isolation fixture. The only dependency is that root `npm ci` has been run, as for the existing `check:eslint-ts-rules`.
- **What happens on its first run?** On a tree where the guard exists it prints `check-api-url-guard: OK` (selftest: `check-api-url-guard selftest: OK`), exit 0. On a tree where the rule is missing or overridden it exits 1 listing each failing probe snippet (the red evidence in `evidence/1.3-red-guard.txt` and `evidence/3.5c-mutation-no-guard-block.txt`). It creates no state, so the first run is the same as every later one. Isolation-test transcripts: `scripts/concertino/test-gate-in-isolation.sh HEL-2117 <script>` printed `PASS` for both scripts.
