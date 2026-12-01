## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `16000dbd0b0059ee2979cfc0c48296c6e5c406e7` against the live-resolved base `3f571fff1abbd2b7f1e2917478dea643800e81c5`.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (behaviour unchanged, specs unedited): `git diff 3f571fff1...HEAD -- backend/src/test` is empty. I re-ran all 28 suites from tasks.md 1.1 myself in two shards of 14. Results: 130 + 255 = 385 tests, 28 suites completed, 0 failed, 0 aborted, `[hel1468-guard] failed=0`. Each of the 28 suite headers appears exactly once in the output, so no suite ran zero tests. The total matches before.txt and after.txt (385).
- AC2 (line guide): driver 383, RestRequestComposer 173, RestRequestIssuer 115 (`wc -l`). All are at or under 400. D5 (moving `toRowsEither`) was correctly not needed.
- Tasks 1.1-3.4 are all marked done and match the diff. There is no scope creep: the only main-code files touched are the three under `domain/connectors/`.
- Constraints C1-C3 are honoured (verified below). The evidence files name the suite correctly: `RestApiConnectorSpec` is declared in `RestApiConnectorDriverSpec.scala:35`, and before.txt notes this.
- There is no API, schema or migration change, so no contract update is needed.

### Phase 2: Code Review — PASS
Issues: none blocking.

- **Verbatim move:** I extracted the base blocks from `git show 3f571fff1:.../RestApiConnectorDriver.scala` (lines 102-110, 153-276 and 552-573 for the composer; 334-419 for the issuer). I normalised indentation, blank lines and the `private` / `private[connectors]` modifiers and diffed them against the new files. Both diffs are empty, so the moved bodies are verbatim, including comments.
- **Original names kept:** `joinUrl`, `composeRequest`, `resolveTemplatedRequestParts`, `resolveQueryParams`, `resolveHeaderMapValues`, `buildAuthHeaders`, `injectAuthQueryParam`, `buildEphemeralRequest`, `guardedPoolSettings`, `issueAndParse`, `issuePage` and `issueTest`. The driver's public `joinUrl` stays as a one-line delegate (D2). No public driver signature changed.
- **Visibility, defaults and implicits:** visibility was widened only from `private` to `private[connectors]` on the entry points the driver calls (D1/D3). The `issuePage` defaults are unchanged (`_ => Right(())`, `() => Some(30.seconds)`). The issuer takes `ec` and `mat` from `system.executionContext` and `Materializer(system)`, the same derivation the driver uses (D3).
- **Log category:** the base driver uses `LoggerFactory.getLogger(getClass)`, and the issuer uses `getLogger(classOf[RestApiConnectorDriver])`. I searched main and test code for any subclass of `RestApiConnectorDriver`, including anonymous `new RestApiConnectorDriver(...) { }` with a multiline-aware match, and found none. So `getClass` always equals `classOf[RestApiConnectorDriver]`, and the category is preserved. The driver keeps its own `log` for the `toRowsEither` warnings.
- **Gates:** `npm run check:scala-quality` is clean (no inline FQNs; soft-budget warnings only, and those are informational). Test compilation of the whole test tree succeeded as part of `testOnly`, and the build reported no warnings for the changed files. I did not run the full `sbt testFull`, because it cannot finish under the lane's 600 s per-call cap. Instead I re-ran the agreed 28-suite REST list, which covers every spec that drives the real driver. Callers outside the package go through the driver's unchanged public API, and the whole test tree compiled.
- **Mutation (independent):** I widened the 2xx check in `RestRequestIssuer.issuePage` (`code < 300` to `code < 400`). The unedited `RestConnectorEgressGuardSpec` then fails ("should treat a 302 response as an error and never parse its body": 35 passed, 1 failed, exit 1). This confirms red-issuer.txt. I reverted the mutation, and `git status` is clean.
- **Coverage finding (outside this diff):** I also mutated `RestRequestComposer.joinUrl` so the double-slash seam is no longer collapsed (dropped `.stripPrefix("/")`). `RestApiConnectorSpec` still passed 20/20, and a grep of `backend/src/test` finds no spec that references `joinUrl`. The join's seam behaviour is therefore untested, on base as well as head. This does not block the refactor, but a test should be added in a follow-up. I reverted this mutation too.

### Phase 3: UI Review — N/A
This is a backend-only diff with no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes, so no servers were started.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- Raise a follow-up for missing `joinUrl` seam coverage: a mutation that drops the doubled-`/` collapse survives the REST spec list.
- `RestRequestComposer.scala:24` carries a verbatim `[[buildResolvedRequest]]` scaladoc link. That method stays on the driver, so the link is now dangling. It could become `[[RestApiConnectorDriver.buildResolvedRequest]]` in a later tidy; it was left verbatim under C1.
- `RestRequestComposer.scala:148-150` has three consecutive blank lines left over from the move.
- The driver, at 383 lines, is still over CONTRIBUTING's ~250-line soft budget. This is informational only; the ticket's AC is the 400-line guide.
