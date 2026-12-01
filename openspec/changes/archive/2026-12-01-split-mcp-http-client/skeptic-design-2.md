## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD b781a193998cf12d126e1e9150fa253191a1c8f9. The planning artifacts are untracked under openspec/changes/split-mcp-http-client/. I made no source edits and ran no mutations.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/split-mcp-http-client/HEL-1913`.
- **Line map in design.md Context:** I read the live `helio-mcp/src/httpClient.ts` in full. `wc -l` gives 603. Every cited range matches the file:
  - error classes 55-149, `describeCause` 151-162, `pathOf` 164-170
  - constants 175/180, rate-limit scope 182-201
  - `ErrorBody` 216, `HelioRequestInit` 225, `HelioRequestOptions` 234, `HelioHttpClientDeps` 240, `defaultDeps` 250-270
  - `attemptOnce` 465-520, `sleepUnlessAborted` 524-548, `readErrorBody` 583-589
- **Round-1 CR2 (attribution) is fixed.** `git blame` gives line 510 = 0a5677453 (HEL-1911) and line 514 = 0d68cd03c (HEL-1163). The design now states this correctly.
- **Round-1 CR1 (equivalent mutant) is fixed.** D6(b) / task 3.2 now delete BOTH `if (abortError) throw abortError;` lines. I traced the control flow for the "own timeout" test (`httpClient.bodyRead.test.ts:161`; a real fetch, a 0.3 s timer and a stalled body):
  1. The abort rejects `guard(response.text())`.
  2. With 510 gone, the inner catch throws `HelioBodyReadError`.
  3. With 514 gone, the outer catch rethrows that error.
  4. The test's `toBeInstanceOf(HelioTimeoutError)` / `not.toBeInstanceOf(HelioBodyReadError)` assertions fail, so the mutant is killable.

  The "own cancel" test at :170 follows the same path. The plan also records why deleting the inner check alone is an equivalent mutant, and offers the redundancy for triage rather than removing it. That is correct refactor discipline.
- **Round-1 CR3 (pinned mutations) is fixed.**
  - (a) is pinned to `super(message)`. The killer is `userinfoRedaction.test.ts:56`, which asserts the scrubbed `err.message` exactly, so the mutation is killable.
  - (c) is pinned to timer callback `() => {}`. The killers are `httpClient.timeout.test.ts:87/103`: `fetchImpl` is `never`, so the promise never settles and the test goes red.
- **D2 `this.` enumeration is complete.** The only `this.` uses are:
  - in `attemptOnce`: 485 and 493 (`deps`), 499 (`displayBaseUrl`), 505 (`readErrorBody`)
  - in `sleepUnlessAborted`: 529 and 542 (`deps`)

  The other free identifiers the moved bodies use are `CANCELLED_MESSAGE` (moved and exported) and the error classes (imported from httpErrors.ts). None of them is class state.
- **No test or source reaches the moved private members.** A grep over helio-mcp for `attemptOnce|sleepUnlessAborted|readErrorBody|["dispatch"]|["deps"]|defaultDeps|ErrorBody|prototype` finds hits only inside httpClient.ts itself (plus unrelated `prototype` comments in connectorSchema). Moving them out of the class is therefore unobservable.
- **D3 export surface.** The base exports are:
  - `HelioRequestUrlError`, the six error classes, `LONG_REQUEST_TIMEOUT_SECONDS`, `RATE_LIMIT_WAIT_BUDGET_MS`, `runWithRateLimitScope`, `isInRateLimitScope`
  - the types `HelioRequestInit`, `HelioRequestOptions`, `HelioHttpClientDeps`
  - `HelioHttpClient`

  D3 accounts for every one. The only `jest.mock` of `./httpClient.js` is `httpApp.timeout.test.ts:5`. It spreads `requireActual` and replaces only `HelioHttpClient`. Re-exports stay enumerable after the spread, and httpAttempt.ts / httpErrors.ts never import httpClient.ts, so the mock's behaviour does not change.
- **No source-text guard names the file.** `git grep` for `helio-mcp/src/httpClient` / `src/httpClient.ts` outside openspec finds nothing. The hits that do exist refer to the frontend's own `services/httpClient`.
- **Credential guard.** `CredentialSurfaceEnumerationSpec` pins the `grep -rniIl credential helio-mcp/src` file list. New files without the word cannot change that list. Task 3.6 checks for the word explicitly.
- **Test set.** `find helio-mcp -name '*.test.ts'` (excluding node_modules/dist) counts 86, which matches the plan. Root `jest.config.cjs` ignores `<rootDir>/.claude/worktrees/` anchored to `<rootDir>`, so a run from the worktree root collects the worktree's own helio-mcp tests. `npm run check:helio-mcp-types` exists in the root package.json.
- **Size guideline.** CONTRIBUTING.md:24 sets a ~250-line soft budget and a ~400-line split threshold. Estimates by line ranges:
  - httpErrors.ts: about 130 lines
  - httpAttempt.ts: about 165 lines
  - httpClient.ts: about 350 lines

  Task 2.3 measures these, and D4 says to stop and escalate if httpClient.ts stays over 400 lines.
- **Scope and lane constraints.**
  - Only httpClient.ts plus two new modules change.
  - config.ts, httpConfig.ts, helioApi.ts and the README are untouched.
  - No test, harness or script is edited, and any import-path change escalates first.
  - Evidence goes to `.txt` files, the 3.4 probe goes in the lane scratch dir, and mutations are never committed.

  All of this is consistent with lane-constraints.md and the ticket's driver brief. I found no TODO/TBD placeholders and no contradictions between proposal, design and tasks.

### Verdict: CONFIRM

### Non-blocking notes

- **Mutation (c) red mode.** With `fetchImpl: never`, the tests will most likely go red through jest's per-test timeout rather than an assertion. That is still a valid kill, but the evidence `.txt` should say so, so that an evaluator does not mistake it for flakiness. Optionally, `httpClient.timeout.test.ts:144` ("gives fetch a signal that is aborted on timeout") may fail on an assertion as well.
- **`ErrorBody` export.** D2 exports `ErrorBody` from httpAttempt.ts because `rateLimitError`/`describeError` in httpClient.ts use it in their signatures. That is fine. It must not be re-exported from httpClient.ts, and task 3.4's export-set comparison will catch it if it is.
- **Unused import.** After the move, httpClient.ts still needs `maskUrlUserinfo` and `buildRequestUrl` but no longer needs `scrubUrlUserinfo`. Lint will flag the stale import if it is left in.
