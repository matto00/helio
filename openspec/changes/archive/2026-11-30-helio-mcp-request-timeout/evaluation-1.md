## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: e6203dee3bacb3b534a81fd9f3810aa18e6386b3 (base e9969629ae50210b261f3af1202f6ef19dc6a4d8, resolved live).
Commits: 8b812de6e (stub migration), e6203dee3 (tests + implementation).

### Phase 1: Spec Review — PASS

- AC1 (never-resolving fetch -> timeout `HelioApiError` at the configured limit): met. `httpClient.timeout.test.ts`
  "rejects with HelioTimeoutError exactly when the timer fires..." asserts 7_000 ms requested, not settled before
  the injected timer fires, settled after.
- AC2 (empty 200 -> undefined; `<html>` 200 -> `HelioApiError` with status and URL): met ("success body" group).
- AC3 (401 body cancelled; retried 429 body consumed): met ("discarded bodies" group).
- Owner rulings C1-C3: 120 s floor for ask/refinements via `max(configured, 120)` (helioApi.ts askDashboard,
  proposePatchSet); `HELIO_API_TIMEOUT_SECONDS` 1..300 default 30 in both loaders, refused at load; invocation signal
  aborts the attempt's fetch. C5: unreachable-error template (httpClient.ts L460-462) is byte-identical to main L287-289
  (still `this.baseUrl`); no new "credential" word in helio-mcp/src (no added line matches; the set of files containing
  the word is identical at base and HEAD); new messages use pathname only.
- The pinned HEL-1381 "already-aborted signal" test rewrite is the planned D5 behaviour change, disclosed in design.md.
- README: both the stdio and HTTP config tables gained a `HELIO_API_TIMEOUT_SECONDS` row.
- Tasks all ticked and match the diff. No scope creep; no migration; no HEL-1900/HEL-1898 files touched.
- CONSTRAINTS C1-C5 honoured, with C4's evidence caveat below (Phase 2, CR 2).

### Phase 2: Code Review — FAIL

Gates (my own fresh runs, in WORKTREE_PATH after `npm ci` at the root, which had no node_modules):
- `npx jest --maxWorkers=3 helio-mcp`: 86 suites, 907 tests, all passed.
- `npx eslint helio-mcp --max-warnings=0`: clean.
- `npx prettier --check helio-mcp openspec/changes/helio-mcp-request-timeout`: clean.
- `helio-mcp: npm run typecheck`: clean. `npm run build`: clean.
- No `frontend/**` or `backend/**` changes, so the frontend build and `sbt testFull` gates do not apply.

Red run, checked myself in a throwaway detached worktree at e6203dee3 (since removed): with the five source files
restored to base and the COMMITTED tests, the four suites fail (timeout, config, httpConfig suites fail to compile
with TS2305/TS2339/TS2353; httpClient.test.ts fails 1 behavioural test, the rewritten HEL-1381 test). Red is real.
But `red-run.txt` is NOT a run of the committed tests against the unchanged implementation, as `red-run-note.txt`
says: it shows lines such as `expect(t.all[0].ms).toBe(7_000)` and `toBeInstanceOf(mod.HelioTimeoutError)`
(red-run.txt ~L96, L109) that the committed file replaced with `t.first().ms` and a static import, and its 192-test
total compiled where the committed tests cannot against base. See CR 2.

Mutations re-run myself (same 10 suites as the executor plus httpApp.test.ts, 205 tests):
- M1 timer fires nothing: 5 red, same five tests as mutation-results.txt.
- M3a signal not passed to fetch: 2 red, matches.
- M4a model-route floor removed: 3 red, matches.
- M5a non-JSON 2xx throws a raw SyntaxError: 1 red, matches.
- M6 401 body not cancelled: 1 red, matches.
- Extra: both `if (abortError) throw abortError;` removed: 5 red. Only the inner one (fetch catch, httpClient.ts
  ~L456) removed: 0 red; the outer catch (~L469) already maps it (see suggestions).
- Extra (the question the orchestrator raised): delete `requestTimeoutSeconds: config.apiTimeoutSeconds,` from
  httpApp.ts L218: the FULL helio-mcp suite stays green (883/883 in the scratch tree). See CR 1.

Checklist:
- Canonical code quality: no inline-FQN equivalents; CONTRIBUTING.md L24 soft budget: httpClient.ts was 431 lines
  and is now 558; the rule asks for a proposed split in the PR description (suggestion, not blocking).
- DRY: `DEFAULT_API_TIMEOUT_SECONDS` (config.ts) and `DEFAULT_REQUEST_TIMEOUT_SECONDS` (httpClient.ts) are the same
  30 defined twice (suggestion).
- Type safety, security (no body echo, pathname only), error handling, readability: fine. Timer and listener are
  released in `finally`; the abort promise has a no-op catch so it never surfaces as unhandled.
- Tests meaningful: yes for the client; one gap on the HTTP-mode wiring (CR 1).
- No dead code beyond the redundant inner check noted below.

### Phase 3: UI Review — N/A

helio-mcp only; no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes (the spec delta
lives under the change dir). No servers were started.

### Overall: FAIL

### Change Requests

1. **Pin the HTTP-mode timeout wiring.** `helio-mcp/src/httpApp.ts:218` (`requestTimeoutSeconds:
   config.apiTimeoutSeconds`) is the only place the remote connector (the production mcp.helioapp.dev surface) gets the
   configured value: the stdio path passes `loadConfig()` wholesale (`index.ts:44`), but httpApp hand-builds the
   config. Deleting that line leaves every helio-mcp test green, so `HELIO_API_TIMEOUT_SECONDS` could silently stop
   working in HTTP mode while `loadHttpConfig` still validates it. Add a test that fails when the line is removed, e.g.
   in `httpApp.test.ts`, mock `./httpClient.js`'s `HelioHttpClient` constructor (or add an injectable client factory
   to `HttpAppOptions`) and assert a `/mcp` request builds the client with `requestTimeoutSeconds` equal to a non-default
   `apiTimeoutSeconds` (e.g. 77). Record the mutation (line deleted -> red) in mutation-results.txt.
2. **Correct the red-run evidence note.** `openspec/changes/helio-mcp-request-timeout/red-run-note.txt` says the red
   run is "against the unchanged implementation". `red-run.txt` was produced from an earlier variant of
   `httpClient.timeout.test.ts` (`t.all[0]`, `mod.HelioTimeoutError`) and must have had type-level scaffolding, since
   the committed tests do not compile against base. State that plainly in the note (which test variant, what
   scaffolding), or regenerate `red-run.txt` from the committed tests against base and note that three suites go red
   at compile time and one (the HEL-1381 rewrite) behaviourally, with behavioural red for the new tests carried by
   mutation-results.txt.

### Non-blocking Suggestions

- `httpClient.ts` ~L456: the inner `if (abortError) throw abortError;` in the fetch catch is redundant with the outer
  catch at ~L469 (removing it alone changes no test result). Drop it or comment why it is kept.
- Export one default (e.g. reuse `DEFAULT_API_TIMEOUT_SECONDS` from config.ts in httpClient.ts) instead of two 30s.
- httpClient.ts is 558 lines: propose a split in the PR description (CONTRIBUTING.md L24), e.g. moving
  `attemptOnce` and the error classes out.
- A non-abort failure while reading a 2xx body (connection reset mid-body) still escapes as an untyped error without
  the URL; pre-existing behaviour, a possible follow-up.
