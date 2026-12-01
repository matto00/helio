## Standing Constraints

- [C1] Pure structural refactor: moved code is verbatim except the `this.` -> parameter substitutions design D2 lists;
  no renames, signature changes, error-message, log-line or behaviour changes. A noticed bug becomes an escalation,
  never a fix here.
- [C2] No helio-mcp test file, test harness (`src/testing/`) or script is edited; the same 86-file helio-mcp jest set
  runs unedited before and after from the REPO ROOT with equal per-file and total counts. A test needing even an
  import-path change is an escalation first.
- [C3] Red proof is mutations inside moved code caught by the unedited suites (one HEL-1904 masking, one HEL-1911
  own-abort, one HEL-1163 timeout), recorded as .txt, never committed.
- [C4] Do not touch config.ts, httpConfig.ts, helioApi.ts or helio-mcp/README; add no "credential" word under
  helio-mcp/src.

### helio-mcp

## 1. Baseline

- [x] 1.1 On the base commit (before any source edit), from the repo root, run every helio-mcp test file
  (`nice -n 19 npx jest helio-mcp/ --maxWorkers=3`); record per-file and total test counts in
  `evidence/before.txt`. Verify: all green, 86 files, none with 0 tests; commit evidence.

## 2. Move

- [x] 2.1 Create `helio-mcp/src/httpErrors.ts` (design D1); `httpClient.ts` imports and re-exports from it (D3).
  Verify: `npm run check:helio-mcp-types` passes.
- [x] 2.2 Create `helio-mcp/src/httpAttempt.ts` (D2); `dispatch` calls the module functions; re-export the public
  types (D3). Verify: typecheck passes; `grep -n "this\." helio-mcp/src/httpAttempt.ts` empty.
- [x] 2.3 Measure `wc -l`. Verify: each new module <= 250, `httpClient.ts` <= 400 (else escalate per D4).

### Tests

## 3. Evidence

- [x] 3.1 Mutation (a) per design D6 (`super(message)` in `HelioApiError`); predicted killer `userinfoRedaction.test.ts`
  goes red with the suites unedited; `evidence/red-masking.txt`; revert.
- [x] 3.2 Mutation (b) per D6 (delete BOTH `if (abortError) throw abortError;` in `attemptOnce`); predicted killers
  `httpClient.bodyRead.test.ts` "own timeout" / "own cancel" go red; `evidence/red-own-abort.txt`, which also records
  why the inner check alone is an equivalent mutant; revert.
- [x] 3.3 Mutation (c) per D6 (timer callback no longer aborts with `HelioTimeoutError`); predicted killers in
  `httpClient.timeout.test.ts` go red; `evidence/red-timeout.txt`; revert.
- [x] 3.4 Exported-name set of `httpClient.ts` (runtime keys via a throwaway probe kept under the lane scratch dir
  .concertino/scratch/HEL-1913/, plus exported types by grep; only the output is recorded) is identical before and after; record in `evidence/exports.txt`.
- [x] 3.5 Re-run 1.1 on the final head; `evidence/after.txt` with the same files and counts as `before.txt`.
- [x] 3.6 `git diff <base> -- helio-mcp` touches only `src/httpClient.ts`, `src/httpErrors.ts`, `src/httpAttempt.ts`
  (plus this change dir); no "credential" in the new files; lint, typecheck and the pre-commit hook pass.
