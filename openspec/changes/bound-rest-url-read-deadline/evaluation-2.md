## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: `29fba8fc656aad41d2b74ed2e493523b3413643d`, against base `3bb55c6700161bbf4714f38dbf31b568900c1cbf`.
This covers the changes since evaluation-1. Its findings on the unchanged code still stand.

### Phase 1: Spec Review — PASS
Issues: none.
- Design D4 is now met: an unpaged run read past its limit says "Read time limit exceeded" at every refusal in the issuer.
- D5 now says that an unpaged read's parse wait is capped by the read's time left. That matches the code and the spec delta.

### Phase 2: Code Review — PASS
Issues: none.

Change requests of evaluation-1:
1. Fixed. `issueOutcome` takes `budgetPassed` and passes it to all seven refusal points. The new test in
   `RestReadCapacitySpec` was red before the fix with the old text
   (`red-run/unpaged-time-limit-message-red.txt`) and also checks that slot and body are free.
2. Fixed. The space in `RestEphemeralReads.scala` is back.

Paged and BigQuery texts are unchanged. The default is still `Pagination total time budget exceeded`. The paged retrier
(`RestApiConnectorDriver.scala:84`) and `issuePage`, which BigQuery uses, both take the default. Only `fetchWithRetry`
passes another text.

Merge `50cf1eeb2`: mechanical. `git merge-tree` of its two parents gives the same tree as the commit
(`53f7a4aa33748a24e98e30298941422dc2b8a769`), and no file of this change's backend code is touched by HEL-2235.

The `p3-1.txt` failure ("release the slot when the body pool throws"): I accept the executor's explanation.
- The symptom, an expected exception that never arrived, is what one `recover` around the reservation would cause.
- The file was written at 21:32 and commit 98337c2f4 was made at 21:48.
- The committed code maps only the lookup's failure and `send`'s own, so a reservation failure propagates. The test passes.
- That first version was never committed, so I could not inspect it.

Gates run by me on the merged tree:
- `testOnly` for the REST, default-read, BigQuery, guarded-fetch, large-read-gate and connection-test specs and all of
  `services.sources`: 1,285 passed, 0 failed, 3 canceled (opt-in `HELIO_MEASURE` latency reports).
- `check:scala-quality`, `check:openspec`, `format:check`: clean.
- Not re-run: the full backend suite. It passed on 429f9acd3 in evaluation-1 (14,951 passed). Since then the only backend
  changes are this message parameter and one spec file from HEL-2235, which is in the set above. CI runs the full suite on the
  merged tree.

### Phase 3: UI Review — N/A
This change has no UI diff. The frontend files in the range since evaluation-1 came from main with HEL-2235.

### Overall: PASS

### Non-blocking Suggestions
- Still open from evaluation-1: `DefaultReadStub.beforeAll` can give the "closed" port and the stub the same number (measured
  at about 1 in 9,000). Binding the stub first removes the flake. MINOR, test fixture only, not introduced here.
- `RestRetry.scala:96` and `RestRequestIssuer.scala:68` each hold the paging text. One shared constant would stop them drifting.
