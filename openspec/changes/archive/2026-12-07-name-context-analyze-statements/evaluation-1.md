## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: c0ebee06c68e1585558e2c353e06c2d207fdc2f8. Base resolved live: 04f3086317c97a3ef9f1cfc1ae51b322e1c3235d.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (named list, cap = list size): `ContextAnalyzeStatements` (9 `pool:label` entries, PipelineContextAnalyzeQueryCountSpec.scala:32-42). Each entry has one comment. `ContextAnalyzeBound = ContextAnalyzeStatements.size` (line 43). `<= 16` is replaced by `<= ContextAnalyzeBound` (line 113). The exact multiset (`exact = true`) is asserted at both 10 and 200 pipelines (lines 111-112).
- C2 (comments name the code that issues the statement): I checked every entry against the source.
  - `PipelineRepository.listSummaries` runs `withUserContext`, which issues `set_config`. Inside that context it runs `summaryQuery` (pipelines x roots x data_sources) and then `rootsByPipelineId` (`allRootsQuery`, pipeline_roots x data_sources). That accounts for 3 app statements.
  - `PipelineStepRepository.listByPipelineInternalBatch` (whole-row steps), `PipelineStepTopologyOps.rootIdsOfBatch` (pipeline_id, id, root_id) and `PipelineLookupOps.listRootDataSourceIdsInternalBatch` (pipeline_id, id, data_source_id) all run through `withSystemContext`. That accounts for 3 priv statements and no set_config.
  - `DataSourceReadOps.findByIdsOwned` runs `withUserContext`, so it issues set_config plus a row select (2 app statements). `findByIdsInternal` runs in system context (1 priv statement).
  - The order and pools match `PipelineContextAnalyzeReads.contextAnalyzeForOwner`. No statement is attributed to auth, and the observed run shows no auth statement, which is consistent with C2.
- AC2: `large shouldBe small` is verbatim (line 110) and still comes before the named-list assertions.
- AC3/AC4 (mutations): see the Phase 2 evidence notes.
- AC5: the second test is byte-identical to origin/main (4ede941cc). I compared that test's text from both commits with `cmp`, and they match. `git diff origin/main HEAD -- DashboardListStatementCountSpec.scala` is empty. No commit between base and origin/main touches either file or the testsupport helpers.
- D3 finding check: the observed label multisets at 10 and 200 pipelines are identical in my own run. Each has the same 9 statements in the same order, and the counts are app=5 priv=4 in both cases.
- Scope: the only non-openspec file in the diff is the spec file. There is no production code, and `CountingDataSource`, `StatementLabel` and `StatementLog` are unchanged.
- C1: in the spec, the `contextItems ... should have size` checks (lines 104 and 108) run before `assertStatements`. So a mutation whose output contains "missing expected statement" has necessarily already passed the 10/200 item checks. The size checks are not reordered or weakened.
- Planning-artifact accuracy: tasks.md 2.1 says "commit the red output as `.txt`" and is checked. The red run was not committed. It is kept only as `.concertino/runs/HEL-2017/evidence/red-empty-list.txt` (see the process notes). This is non-blocking.

### Phase 2: Code Review — PASS
Gates I ran myself in WORKTREE_PATH, with no pipes on the test run:
- `nice -n 19 sbt -J-Xmx3g "testOnly PipelineContextAnalyzeQueryCountSpec DashboardListStatementCountSpec OutputHistoryQueryCountSpec StatementLabelSpec"`, with DATABASE_URL set to the lane DB `helio_hel2017`. Result: Tests succeeded 23, failed 0, "All tests passed." The `[HEL-2017 observed]` lines show 9 statements at each size, and their labels exactly match the list.
- DB claim: I confirmed `TwoUserRlsApiFixture` starts its own zonky `EmbeddedPostgres` (`VerifiedEmbeddedPostgres.start`, lines 125-130). The spec does not use the shared dev DB.
- `npm run check:scala-quality`: clean. The changed file has no warning (132 lines).
- The working tree is clean (`git status --short` is empty). No mutation residue.

Review:
- The code follows the HEL-2003 `OutputHistoryQueryCountSpec` pattern: the recording `wrap` overload with pools `app`/`priv`, and a `log.clear()` at the counter-reset point followed by a snapshot after the measured request. The `assertStatements` helper uses `StatementLabel.problems(..., exact = true)` and `withClue`. The `// scalastyle:off println` usage mirrors the sibling.
- The two `app:set_config` entries are kept as a multiset with distinct comments, as D2 requires. A hidden `set_config` collapse is therefore not possible.
- No dead code. Typing is sound.

Mutation evidence (AC3/AC4). I did not re-run the mutations. The evaluator role forbids modifying code. Instead I verified the claims as far as possible without editing:
- Mutation 1 (a second `listByPipelineInternalBatch` call) would add one more `priv:select pipeline_steps(row)`. With the list holding exactly one such entry, `problems` reports exactly one "unexpected statement priv:select pipeline_steps(row) (SQL: ...)". The "should treat a repeated label as a multiset" and "should name an unexpected statement" cases in `StatementLabelSpec` cover this, and I ran them green.
- Mutation 2 (`rootIdsOfBatch` replaced by an empty map) removes the only `priv:select pipeline_steps(pipeline_id,id,root_id)`. `rootIdOfStep` only feeds `NodeStepInput.rootId`, so the projection still yields an item per pipeline. Because the size checks come first, a red result naming "missing expected statement ... (it no longer runs)" can only happen after 10/200 items were returned. That matches the recorded evidence and satisfies C1. The "should name a missing statement on an exact check" case covers the message, and I ran it green.
- Weakness: the evidence files are hand-written summaries that quote the failure lines, not raw sbt output. The quoted messages match `StatementLabel.problems`' format exactly, and the red-run file's 9 statements match my own observed run.

### Phase 3: UI Review — N/A
Backend test-only change. No frontend, route, schema or openspec/specs file changed.

### Overall: PASS

### Process notes (recorded, not verdict-changing)
- The red run was not committed before implementation. This deviates from lane constraint C12 and tasks.md 2.1. The red output exists as durable evidence (`/home/matt/Development/helio/.concertino/runs/HEL-2017/evidence/red-empty-list.txt`), and its contents are self-authenticating: the 9 unexpected statements equal the final list. Its timing relative to implementation is not provable from the artifacts. No mtime-ordering claim is accepted here.
- One executor test run used a `| tail` pipe, which breaks the lane's "no pipes on test runs" rule. It has no effect on this verdict, because my own unpiped run is the gate evidence.

### Non-blocking Suggestions
- tasks.md 2.1: change the text to say the red run is kept as `.concertino/runs/HEL-2017/evidence/red-empty-list.txt` and was not committed, so the checked box matches what happened.
- PipelineContextAnalyzeQueryCountSpec.scala:38: that entry's comment column is out of line with its neighbours, because the string is longer. This is cosmetic.
