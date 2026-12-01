## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `22de65b357423c3216c1508d7e39f0f896d76911` against the live-resolved base
`b781a193998cf12d126e1e9150fa253191a1c8f9` (`resolve-review-base.sh`, exit 0). The spawn-cwd guard
returned READY. I read no `.env` file. No servers were started and no browser was used: the change has no UI.

### What I verified (with evidence)

- **Diff scope.** `git diff --name-only BASE...HEAD`, excluding `openspec/`, lists only
  `helio-mcp/src/httpAttempt.ts`, `helio-mcp/src/httpClient.ts` and `helio-mcp/src/httpErrors.ts`.
  `git diff --quiet` over every helio-mcp test file, `helio-mcp/scripts`, `helio-mcp/src/testing`, the root
  jest/package config and `helio-mcp/package.json` exits 0, so no test, harness or script was edited.
  config.ts, httpConfig.ts, helioApi.ts and the README are untouched (also exit 0).
- **The moved code is verbatim (I compared the full base file with the new modules line by line).**
  - `httpErrors.ts`: all six error classes plus `describeCause` and `pathOf` match base lines 55-170
    character for character, including the HEL-1904 `scrubUrlUserinfo`/`maskUrlUserinfo` chokepoint.
  - `httpAttempt.ts`: `attemptOnce`, `sleepUnlessAborted` and `readErrorBody` match the base private
    methods. The only changes are `this.deps` -> `deps`, `this.displayBaseUrl` -> `displayBaseUrl` and
    `this.readErrorBody` -> `readErrorBody`. None of these bodies uses `this` in any other way, and
    `deps.sleep(...)` still runs with the same receiver object (`this.deps` is what gets passed in).
    `CANCELLED_MESSAGE`, `ErrorBody`, `HelioRequestInit` and `HelioHttpClientDeps` are unchanged.
  - `httpClient.ts`: `dispatch` now calls the module functions with `this.deps`/`this.displayBaseUrl` as
    arguments, in the same order and with the same values. `defaultDeps`, `retryAfterSeconds`,
    `rateLimitError`, `describeError` and the constants are unchanged.
- **Public surface is preserved.** `httpClient.ts` re-exports every value it exported before: the 6 error
  classes, `HelioRequestUrlError`, `HelioHttpClient`, `LONG_REQUEST_TIMEOUT_SECONDS`,
  `RATE_LIMIT_WAIT_BUDGET_MS`, `runWithRateLimitScope` and `isInRateLimitScope`. It also re-exports the types
  `HelioRequestInit`, `HelioHttpClientDeps` and `HelioRequestOptions`. `ErrorBody` and `CANCELLED_MESSAGE`
  are not re-exported, so the surface does not grow. Each class exists once, so `instanceof` identity
  holds. There is no import cycle: httpErrors imports only requestUrl and types, and httpAttempt imports
  only httpErrors. `httpApp.timeout.test.ts` partially mocks `./httpClient.js` through `requireActual`,
  and it still passes.
- **The suites pass unedited from the repo root, with equal counts per file and in total. I measured both
  sides myself.**
  - HEAD: `nice -n 19 npx jest helio-mcp/ --maxWorkers=3 --json` exits 0 with 86 suites and 933 tests
    passed.
  - Base: I ran the same command after `git checkout b781a1939 -- helio-mcp/src/httpClient.ts`, which is the
    only file the base needs. It exits 0 with 86 suites and 933 tests passed. Afterwards I restored the
    file with `git checkout HEAD --`.
  - A node comparison of the two JSON outputs reports `files 86 86 diffs 0`, so every file has the same
    total and passed counts. This matches the executor's `evidence/before.txt` and `after.txt`.
- **Static gates (exit codes read directly, not through a pipe).**
  - `tsc --noEmit -p tsconfig.typecheck.json` exits 0, and so does `tsconfig.build.json`.
  - `eslint --max-warnings=0` on the 3 files exits 0.
  - `prettier --check` on the 3 files exits 0.
- **I reproduced the mutation evidence myself. Every file was reverted with `git checkout HEAD --`, and
  `git status` afterwards shows only the pre-existing untracked `evaluation-2.md`.**
  - HEL-1904 masking chokepoint (`httpErrors.ts`, `super(scrubUrlUserinfo(message, url))` -> `super(message)`):
    exit 1, with 8 tests failing in `userinfoRedaction.test.ts` and `httpClient.bodyRead.test.ts`.
  - HEL-1911 own-abort checks (`httpAttempt.ts`, both `if (abortError) throw abortError;` deleted):
    exit 1, with 17 tests failing across `httpClient.timeout`, `longRequestTimeout` and `bodyRead`.
  - The executor's note that deleting only the inner check is an equivalent mutant holds up. The
    HelioBodyReadError thrown there is caught by the outer `catch`, and `abortError` is still set at that
    point, so the outer catch rethrows it.
  - `evidence/red-timeout.txt` (the timer callback emptied) is consistent with the code. I did not re-run it
    because the two mutations the brief requires were already reproduced.
- **Size guideline (CONTRIBUTING.md:24, a soft budget of about 250 lines).** `httpErrors.ts` has 125 lines
  and `httpAttempt.ts` has 138, so both are under it. `httpClient.ts` went from 603 to 379 lines, which is
  below the 400-line "propose a split" threshold.
- **No "credential" word.** `grep -niE credential` over the 3 files finds nothing (exit 1), so
  `CredentialSurfaceEnumerationSpec`'s allow-list is unaffected.
- **The design Amendment is justified.** Keeping `defaultDeps` in `httpClient.ts` is consistent with the
  unedited `requestPathGuard.test.ts` pin of the `fetch(` call site. It is recorded in design.md, and the
  change to the plan is that this block stays where it was rather than moving.

### Acceptance criteria

1. "No behaviour change: the existing helio-mcp suites pass unchanged, run from the repo root": **met.**
   The moved code is verbatim, the suites pass unedited at 86/933 before and after with no per-file
   difference, and the exported surface is identical.
2. "Each new module is under the size guideline": **met** (125 and 138 lines, against about 250).

Driver brief:
- **Suites unedited, run from the root, counts recorded:** met.
- **Re-exports, so callers and tests need no changes:** met.
- **Red proof including HEL-1904 masking and HEL-1911 own-abort:** met, and I reproduced both.
- **Structural-only change:** met.
- **No "credential" word:** met.
- **Forbidden files untouched:** met.

### Verdict: CONFIRM

### Non-blocking notes
- The `HelioRequestInit` doc comment refers to "the `dispatch` doc", which now lives in another file
  (`httpClient.ts`). The comment was moved verbatim, so this is cosmetic only.
- Follow-ups the executor offered for triage. Both are reasonable and are not filed here:
  - The inner `if (abortError) throw abortError;` in `attemptOnce` is redundant.
  - `requestPathGuard` pins a file name rather than a property.
- `httpClient.ts` is still 379 lines, above the 250 soft budget but within the ticket's scope.
