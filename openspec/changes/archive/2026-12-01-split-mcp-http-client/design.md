## Context

`helio-mcp/src/httpClient.ts`, 603 lines at main b781a1939. Blocks by line:
- header doc 1-41; imports 43-53 (`HelioRequestUrlError` re-export at 53);
- error classes 55-149 (`HelioApiError` 56-72 holds the HEL-1904 userinfo chokepoint: `scrubUrlUserinfo` on the
  message, `maskUrlUserinfo` on `url`), helpers `describeCause` 151-162, `pathOf` 164-170;
- constants `LONG_REQUEST_TIMEOUT_SECONDS` 175, `RATE_LIMIT_WAIT_BUDGET_MS` 180; rate-limit scope 182-201;
  `MAX_RATE_LIMIT_RETRIES`, `BASE_BACKOFF_MS`, `CANCELLED_MESSAGE`, `CANCELLED_NOTE`, tier codes 203-214;
- types `ErrorBody` 216, `HelioRequestInit` 225, `HelioRequestOptions` 234, `HelioHttpClientDeps` 240; `defaultDeps` 250-270;
- class 272-603: public verbs, `send`, `dispatch` (retry loop), `attemptOnce` 465-520 (HEL-1163 timeout/cancel and the
  outer-catch own-abort rethrow at 514, blame 0d68cd03c; HEL-1911's inner 2xx body-read own-abort check at 510, blame
  0a5677453), `sleepUnlessAborted` 524-548, `retryAfterSeconds`, `rateLimitError`,
  `readErrorBody` 583-589, `describeError`.

Importers of `./httpClient.js`: 61 files (src, tools, scripts, testing harness, tests). `httpApp.timeout.test.ts`
`jest.mock`s `./httpClient.js` spreading `requireActual` and replacing only `HelioHttpClient`.

## Goals / Non-Goals

**Goals:** each new module <= 250 lines (CONTRIBUTING.md:24 soft budget); `httpClient.ts` <= 400 (the split
threshold; target near 250); byte-identical behaviour; every helio-mcp test file unedited and green with equal
per-file and total counts before and after, run from the repo root.
**Non-Goals:** see proposal.md.

## Decisions

**D1. `httpErrors.ts` holds the six error classes plus `pathOf` and `describeCause`, verbatim.** It imports
`maskUrlUserinfo`/`scrubUrlUserinfo` from `./requestUrl.js` and `type DashboardResponse` from `./types.js`. `pathOf`
and `describeCause` stay module-private (not exported). Class names, `name` assignments, constructor signatures and
message templates are unchanged character for character.

**D2. `httpAttempt.ts` holds the attempt/timeout machinery as module functions.**
- Types moved and exported: `ErrorBody` (was unexported; exported now only so `httpClient.ts` can type `dispatch`'s
  use, not re-exported from `httpClient.ts`), `HelioRequestInit`, `HelioHttpClientDeps`.
- `defaultDeps` moved verbatim (exported to `httpClient.ts`; not re-exported). (superseded by Amendment: `defaultDeps` stays in `httpClient.ts`)
- `CANCELLED_MESSAGE` moved and exported (used by both `dispatch` and the attempt).
- `attemptOnce(deps, displayBaseUrl, url, init, timeoutSeconds, invocationSignal)`: the body of the private method
  verbatim, with `this.deps` -> `deps`, `this.displayBaseUrl` -> `displayBaseUrl`, `this.readErrorBody` ->
  `readErrorBody`. No other edit.
- `sleepUnlessAborted(deps, delay, signal)`: verbatim, `this.deps` -> `deps`.
- `readErrorBody(response)`: verbatim (exported only if `httpClient.ts` needs it; today only `attemptOnce` calls it).
- Doc comments move with their code.
Rejected: a class holding `deps` (adds a second object per client and an indirection with no state of its own);
keeping `attemptOnce` as a thin private delegate on the class (adds lines for no caller; nothing reaches the private
method by name: grep of tests for `attemptOnce`/`["dispatch"]` is empty).

**D3. `httpClient.ts` re-exports every public symbol it exported before, from its new home:**
`HelioApiError`, `HelioLayoutConflictError`, `HelioAuthError`, `HelioRateLimitError`, `HelioTimeoutError`,
`HelioBodyReadError`, `HelioRequestUrlError` (as today), and types `HelioRequestInit`, `HelioHttpClientDeps`.
`HelioRequestOptions`, `LONG_REQUEST_TIMEOUT_SECONDS`, `RATE_LIMIT_WAIT_BUDGET_MS`, `runWithRateLimitScope`,
`isInRateLimitScope` and `HelioHttpClient` stay defined in `httpClient.ts`. Re-export (`export { X } from`) keeps class
identity, so `instanceof` checks across modules are unchanged, and the `httpApp.timeout.test.ts` `jest.mock` spread
still sees every export. The exported-name set of `httpClient.ts` before and after is compared mechanically
(tasks 3.4) and must be equal.

**D4. The class's private methods `retryAfterSeconds`, `rateLimitError`, `describeError` and the rate-limit scope
stay in `httpClient.ts`.** They are 429/retry policy, not attempt/timeout handling, and the ticket names only the two
concerns. If after D1-D2 `httpClient.ts` is still > 400 lines, stop and escalate rather than moving more.

**D5. Header doc.** The 41-line header of `httpClient.ts` stays (it documents the 429 policy that stays). Each new
module gets a short header naming what it holds and that it was split from `httpClient.ts` (HEL-1913). No comment
rewrites beyond that and a moved doc comment that cites a method by `this.`-relative name.

**D6. Evidence that behaviour is unchanged.**
- Before/after: from the repo root, `npx jest helio-mcp/` (root `jest.config.cjs`; 3 workers, `nice -n 19`) on the
  base commit and on the final head, every helio-mcp test file (86 files at b781a1939), per-file and total test
  counts recorded as `.txt` under the change's `evidence/`; equal sets, equal counts, all green.
- `git diff <base> -- 'helio-mcp/**/*.test.ts' helio-mcp/src/testing helio-mcp/scripts` is empty.
- Red proof (C12 for a refactor): one pinned mutation per item, each in moved code, each with a predicted killer in
  the UNEDITED suites; failing output as `.txt`, reverted, never committed:
  (a) HEL-1904 chokepoint, `httpErrors.ts` `HelioApiError`: `super(scrubUrlUserinfo(message, url))` -> `super(message)`.
      Predicted killer: `userinfoRedaction.test.ts` "HelioApiError masks the url and scrubs userinfo text out of the
      message" (and the network-failure / tool-result cases).
  (b) HEL-1911 own-abort, `httpAttempt.ts` `attemptOnce`: delete BOTH `if (abortError) throw abortError;` lines (the one
      in the 2xx body-read catch and the one in the outer catch). Predicted killers: `httpClient.bodyRead.test.ts`
      "own timeout -> HelioTimeoutError, not HelioBodyReadError" and "own cancel -> the cancellation error, not
      HelioBodyReadError". Deleting the inner check alone is an EQUIVALENT mutant: the `HelioBodyReadError` it lets
      through is caught by the outer `catch (error)`, where `abortError` is still set (assigned synchronously in
      `abortWith`, never cleared), and rethrown. The evidence records this reasoning. The redundancy moves verbatim
      (C1); it is offered as a follow-up for triage, not removed here.
  (c) HEL-1163 timeout, `httpAttempt.ts` `attemptOnce`: the timer callback `() => abortWith(new HelioTimeoutError(url,
      timeoutSeconds, init.method))` -> `() => {}`. Predicted killers: `httpClient.timeout.test.ts` "rejects with
      HelioTimeoutError exactly when the timer fires at the configured limit" and "the rejection is a HelioTimeoutError
      with status 0 and the configured seconds".
  A mutation whose predicted killer stays green is a finding to report, not something to re-word around.
- Typecheck (`npm run check:helio-mcp-types`), lint, and the pre-commit hook pass.

## Risks / Trade-offs

- [ESM import cycle] -> `httpErrors.ts` and `httpAttempt.ts` never import `httpClient.ts`; `httpAttempt.ts` imports
  `httpErrors.ts`. One direction only.
- [A moved function loses `this`-bound state] -> D2 enumerates every `this.` use in the moved bodies (`deps`,
  `displayBaseUrl`, `readErrorBody`); the timeout/cancel suites (`httpClient.timeout.test.ts`,
  `httpClient.bodyRead.test.ts`, `httpClient.longRequestTimeout.test.ts`, `userinfoRedaction.test.ts`) exercise them.
- [Credential-surface enumeration] -> no new identifier or comment contains the word "credential".
- [Main moves (HEL-1917 merges first)] -> it does not touch httpClient.ts; merge main and re-run the list if needed.

## Planner Notes

- Self-approved: `ErrorBody` and `CANCELLED_MESSAGE` (`defaultDeps` superseded by Amendment: it stays in `httpClient.ts`) become module exports of `httpAttempt.ts` (needed
  for `httpClient.ts` to use them) but are NOT re-exported from `httpClient.ts`, so its public surface is unchanged.
- "Size guideline" read as CONTRIBUTING.md:24's ~250-line soft budget for the new modules (the driver's wording),
  ~400 for the shrunk `httpClient.ts`.

## Amendment (Execution cycle 1, orchestrator-approved)

- `defaultDeps` stays in `httpClient.ts` instead of moving to `httpAttempt.ts` (D2). The unedited
  `requestPathGuard.test.ts` GUARD (b) pins `httpClient.ts` as the only `fetch(` call site outside `oauth/`; moving the
  block turned 2 of its tests red, and editing the guard is forbidden by C2. Keeping it is one fewer verbatim move, no
  behaviour difference; `httpClient.ts` is 379 lines (<= 400). Offered as a follow-up for triage (a guard that does not
  pin a file name), not changed here.
