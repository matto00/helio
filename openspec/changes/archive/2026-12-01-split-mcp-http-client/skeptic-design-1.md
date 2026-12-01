## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD b781a193998cf12d126e1e9150fa253191a1c8f9 (planning artifacts untracked under openspec/changes/split-mcp-http-client/).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/split-mcp-http-client/HEL-1913`.
- Line map in design.md Context matches the live `helio-mcp/src/httpClient.ts` (603 lines, `wc -l`): error classes 55-149, `describeCause` 151-162, `pathOf` 164-170, `attemptOnce` 465-520, `sleepUnlessAborted` 524-548, `readErrorBody` 583-589. Correct.
- Exported-symbol set at base (read in full): `HelioRequestUrlError` (re-export), `HelioApiError`, `HelioLayoutConflictError`, `HelioAuthError`, `HelioRateLimitError`, `HelioTimeoutError`, `HelioBodyReadError`, `LONG_REQUEST_TIMEOUT_SECONDS`, `RATE_LIMIT_WAIT_BUDGET_MS`, `runWithRateLimitScope`, `isInRateLimitScope`, types `HelioRequestInit`, `HelioRequestOptions`, `HelioHttpClientDeps`, class `HelioHttpClient`. D3 accounts for every one (moved-and-re-exported or staying). `export { X } from` preserves class identity. `ErrorBody`/`defaultDeps`/`CANCELLED_MESSAGE` are unexported today and remain absent from httpClient.ts's surface. Sound.
- No other module references `ErrorBody` or `defaultDeps` (grep over helio-mcp/src: only httpClient.ts hits).
- `this.` uses inside `attemptOnce` (lines 485, 493, 499, 505) are `deps`, `displayBaseUrl`, `readErrorBody`; inside `sleepUnlessAborted` (529, 542) only `deps`. D2's enumeration is complete. Converting to module functions is behaviour-preserving (no `this` identity is observed).
- Import direction: errors <- attempt <- client; no cycle. `HelioTimeoutError` (used by `attemptOnce`) lives in httpErrors.ts. OK.
- Size: errors ≈ 116 moved lines + header/imports ≈ 130; attempt ≈ types 33 + defaultDeps 21 + attemptOnce 60 + sleep 27 + readErrorBody 8 + header/imports ≈ 165; httpClient ≈ 603 - ~262 moved + ~10 import/re-export ≈ 350. All under the stated targets (<=250 new, <=400 shrunk). Ticket says "each new module under the size guideline"; design's reading (CONTRIBUTING ~250) is consistent.
- Test count: `find helio-mcp -name '*.test.ts'` (excluding node_modules/dist) = 86, matching the plan.
- Mutation (a) HEL-1904 chokepoint is in moved code and in scope of `userinfoRedaction.test.ts`; plausible kill.
- Mutation (c): `httpClient.timeout.test.ts:131-141,187` assert `cleared` on the fake timer, and lines 125-128 assert `HelioTimeoutError`; either variant is killable.
- **Mutation (b) is an equivalent mutant (the defect below).** `git blame` at b781a1939: line 510 (`if (abortError) throw abortError;` in the 2xx body-read catch) is from 0a5677453 (HEL-1911); line 514 (the outer catch's `if (abortError) throw abortError;`) is from 0d68cd03c (HEL-1163). Control flow: if line 510 is deleted, line 511 throws `HelioBodyReadError`, which is caught by the enclosing `catch (error)` at 513, where `abortError` is still set (assigned synchronously in `abortWith`, never cleared), so 514 rethrows `abortError`. The observable result is identical. `httpClient.bodyRead.test.ts:161` ("own timeout -> HelioTimeoutError") and `:170` ("own cancel") will pass with line 510 deleted. Task 3.2 cannot produce a red, and the ticket's binding requirement "one [mutation] against HEL-1911's own-abort checks" is left without a working plan. design.md also mislabels line 514 as a HEL-1911 own-abort check; it belongs to HEL-1163.

### Verdict: REFUTE

### Change Requests

1. design.md D6 (b) and tasks.md 3.2: replace the HEL-1911 own-abort mutation with one that the unedited suites can kill. Deleting line 510 alone is masked by line 514. Valid options, each killed by `httpClient.bodyRead.test.ts:161/170` (or `:16x` HelioBodyReadError cases):
   - delete BOTH own-abort checks (510 in the body-read catch and 514 in the outer catch) together. This is the HEL-1911 own-abort behaviour as it actually holds (own timeout/cancel during a 2xx body read keeps its error); or
   - in the 2xx body-read catch, replace `if (abortError) throw abortError;` with an unconditional `HelioBodyReadError` throw AND remove 514. That is the same as the first option, so pick it.
   Additionally, keep a separate HEL-1911 classification mutation if wanted (for example `throw cause` instead of `new HelioBodyReadError(...)`). It must not be presented as the own-abort mutation. Record in the evidence that line 510 alone is an equivalent mutant, with the 513-515 reasoning, so the evaluator does not rediscover it.
2. design.md Context: correct "HEL-1911 own-abort checks at 510 and 514". Line 510 is HEL-1911 and line 514 is HEL-1163 (blame 0a5677453 vs 0d68cd03c).
3. design.md D6 (a) and (c) each offer an "or". Pin one concrete mutation per item so the evidence is reproducible: (a) `super(message)` instead of `super(scrubUrlUserinfo(message, url))`, or `this.url = url`; (c) remove `abortWith(new HelioTimeoutError(...))`. Also state which test file/case is expected to go red for each. A mutation with a predicted killer is falsifiable. One with "unedited suites fail" is not.

### Non-blocking notes

- The redundancy of line 510 under line 514 is existing dead-ish code. Per refactor discipline it must move verbatim, not be removed. Report it as a follow-up for triage; do not fix it here.
- Task 3.4's "runtime keys via a throwaway ts-node/jest probe" must not leave a file in the tree. Put it under the lane scratch dir (C13) and record only the output.
- D2 says `readErrorBody` is "exported only if needed". After the split only `attemptOnce` calls it, so it should stay module-private. That is fine as written.
