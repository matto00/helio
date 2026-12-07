## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `3b111d66404ca85c38e7c4263a18bf7daf36557c` (cycle-2 commit on top of 431ef8d83) against the live-resolved base
`32b6a5dfc6e09b9b0ba60c1e1b01c373d1cd6d24`. Fresh-run evidence:
`/home/matt/Development/helio/.concertino/runs/HEL-1864/evidence/.concertino/scratch/HEL-1864/eval/eval-cycle2-gates-and-mutations.txt`.

### Phase 1: Spec Review — PASS

Cycle-1 change requests, each verified rather than taken from the executor's report:

1. **CR1 (D6 (a)(iv)) — fixed.** `SourceConfigEditSpec.scala` is byte-identical to base (`git diff 32b6a5dfc HEAD` is empty). Its case now lives in the new
   `services/sources/SqlTlsModeEditSpec.scala`. The edited existing backend test files (`git diff --diff-filter=M --name-only`) are exactly the 24 mapped
   targets of `tls-fixture-files.txt`; `SqlTestTls.scala` is the one added helper. The set equality holds.
2. **CR2 (D6 (a)(iii)) — fixed.** `SqlConnectionPoolSpec.scala` versus base is now only the `SqlTestTls` import and the S1 wrap at :36. The tlsMode pool
   case moved to the new `domain/connectors/SqlTlsPoolSpec.scala`.
3. **CR3 (D4 surfaces) — fixed.**
   - The new `api/routes/sources/SqlTlsRoutesSpec.scala` tests these over HTTP: connection test `error`, create `fetchError`, config-PATCH
     `fetchError`, sample `422`, dry run `422`, step preview `422` and Output preview `422`.
   - The new `api/routes/pipelines/SqlTlsAnalyzeProposalRoutesSpec.scala` tests analyze-proposal `422`.
   - Each assertion compares against the exact `SqlTls.RefusedMessage`, source-named where D4 requires it.
   - Each fails for the right reason under mutation (see Phase 2).
4. **CR4 (MCP `add_root`) — fixed.**
   - Two tests in `sqlTls.test.ts`: the insecure root forwards `tlsMode` and carries the named `tlsWarning`; a verify root carries none.
   - The `add_root` tool description mentions `tlsWarning`.
   - Design D5 and the `sql-connection-tls` spec delta record the scope.
5. **CR5 (fixture map rows 14/15) — fixed.**
   - Rows 14/15 now carry the verbatim failures, attributed to evaluation-1.md.
   - They were not re-captured by the executor. I captured them myself in cycle 1 from a real red run (`eval-d6-reproduction-cycle1.txt`), so the text
     is self-authenticated by that run.
6. **CR6 (tasks.md) — fixed.** 3.4 and 5.3 are checked, citing evaluation-1.md Phase 3 as the source of the in-browser check.
7. **CR7 (comment order) — fixed.** In `SourceDetailPanel.tsx` the HEL-1901 comment sits directly above the `pagingWarning` block again.

Also verified: the cycle-1 non-blocking `tlsWarning.ts:12` doc comment is corrected.

### Phase 2: Code Review — PASS

**Gates, run fresh at HEAD in WORKTREE_PATH.**
- Backend: the owner-ruled command `HELIO_TEST_SHARD_INDEX=I HELIO_TEST_SHARD_COUNT=8 nice -n 19 sbt -J-Xmx3g testFull`, with the lane DB, all 8 legs.
  - Tests run per leg: 989 / 1514 / 1360 / 2127 / 1493 / 1705 / 1572 / 1502.
  - 0 failed and 0 aborted in every leg.
  - Cancels are only gated measurement cases.
  - The counts equal the executor's `green-7`.
  - Leg 1's first invocation printed nothing through my grep filter; I re-ran it and it passed. This happened in cycle 1 too, and is not a code finding.
- `npm run lint`: 0 warnings. `format:check`: clean. Frontend typecheck: passes.
- `npm test` (3 workers, lane DB): root 128/128 suites, 1309 tests (+2 for `add_root`); frontend 1109/1109 suites, 11449 tests. This is my own unfiltered
  pass, so it replaces the executor's filtered hook output as the jest evidence.
- Frontend build, helio-mcp typecheck and build: all pass.
- `check:schemas`, `scala-quality`, `openspec`, `spec-structure`, `test-temp-dir-hygiene`, `no-credential-leak`, `tokens`: all pass.

**Mutation checks.** These ran in a throwaway `git worktree add --detach` of HEAD, removed afterwards.
- **A — engine carrier and `isLimitError` removed.** I removed the `fetchPooled` TLS arm and the `isLimitError` equality.
  - Sample: `502 Bad Gateway was not equal to 422`.
  - Dry run, step preview and Output preview: `"Pipeline execution failed"` instead of the source-named message.
  - Analyze-proposal: `502`.
  - `SqlTlsRunStatusSpec`: 6 of 6 fail.
  - Connection test, create and PATCH stay green, as expected.
- **B — `failureMessage` and `SqlConnectionProbe` TLS arms removed.**
  - Connection test: `"SQL connection failed"`.
  - Create and PATCH: `"SQL execution failed"`.
  - Analyze-proposal: `502`.
  - Engine surfaces stay green, as expected.
- **C — `tlsMode` made a shaping key, and dropped from the pool fingerprint.**
  - `SqlTlsModeEditSpec` "no read" fails with a refusal `fetchError`. This proves the tuning-only test is not vacuous: patching to verify against the
    non-TLS embedded Postgres would have been refused had any read happened.
  - `SqlTlsPoolSpec` fails with `"1001" was equal to "1001"`. This is C17's guard.

Every new spec is failable by the carrier it claims to prove.

**Other checks.**
- No new or grown file passes about 400 lines. `SqlTlsRoutesSpec` is 106 lines; `sqlTls.test.ts` is 261.
- The new specs use only loopback fakes (C15).
- No production code changed in cycle 2.

### Phase 3: UI Review — PASS

The only cycle-2 frontend change moves a JSX comment in `SourceDetailPanel.tsx`. It has no rendering effect, and the build and the full jest suite pass.
The evaluation-1 in-browser results therefore still apply: both themes, all four breakpoints, keyboard, and no console errors. I started no servers this
cycle. The two cycle-1 UI notes (the warning shows twice while settings are open; the panel warning sits flush under Save/Cancel) are untouched by this
diff and go to the final skeptic, as the orchestrator directed.

### Overall: PASS

### Non-blocking Suggestions
- **`red-3-insecure-probe.txt` still names "MY new SqlConnectionPoolSpec case".** This is not a defect: it accurately records where the case lived when
  that probe ran. A one-line cycle-2 note (the case now lives in `SqlTlsPoolSpec.scala`) would spare a future reader the confusion.
- **`green-7` and `red-2` are filtered summaries, not raw leg output.** This is not blocking, because each cycle's evaluator re-ran the legs. Raw output
  would make the evidence self-authenticating.
- **`SqlTlsRoutesSpec` puts the dry run, step preview and Output preview in one test case.** Under mutation A the first assertion stops the case, so the
  two preview assertions are not each shown failing on their own. The shared carrier makes this low risk. Splitting the case into three would make each
  surface's proof independent.
