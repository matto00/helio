## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD a6aaa3a5434628d069f3dea78f8ea367d15b85fa. This is planning only: no code has been written, and the only untracked path is the change dir.

### What I verified (with evidence)

- **Scope matches the tree.** I ran `find domain spark testsupport -name '*.scala' | xargs wc -l | awk '$1>400'` under `backend/src/test/scala/com/helio`. It returns exactly the twelve files, at 406/414/434/463/485/493/547/569/768/856/1593/2839. These match ticket.md, proposal.md and design.md. Every AC maps to a task:
  - line counts: 1.1 and 3.4
  - names and count kept: 1.2, 1.3, 3.1, 3.2
  - weights and CI timings: 2.9 and 3.6
  - fixtures moved, not copied: 2.7
  - quality and name guards: 3.5
  - every file at or under 400 lines: 3.4
- **Block structure claimed in D1 and Context holds.**
  - `InProcessPipelineEngineSpec` has `"InProcessPipelineEngine" should` at line 142 and `"InProcessExecutionBackend" should` at line 2771. It mixes in `HelioRouteTest`, `BeforeAndAfterAll` and `TempDirectorySupport`.
  - `PipelineAnalyzeServiceSpec` has three blocks, at lines 26, 1194 and 1512.
  - `ExpressionEvaluatorSpec` has nine blocks. `SchemaInferenceEngineSpec` has seven.
  - D2's block-scoped helper citations are exact: `def nodeStep` at line 1196 and `val canonicalTypeToRuntimeClass` at line 1423.
  - EmbeddedPostgres is used only through `liveSqlConfig`, at lines 84-88, 2544, 2558 and 2709.
- **No external code dependency on the classes being split.** I ran `git grep -nw` for all eleven spec names across `backend/src/test` with comment lines filtered out. The only hits are the class declarations themselves. None of the twelve files has a companion `object`, so no other spec imports a helper from them. The other references are comments, scaladoc, `frontend/src/utils/aggregate.ts` and its test, `docs/`, `notes/` and the weights file. D7's whole-repo grep covers all of them.
- **D4 (DraftRaceFixture) is safe.** I grepped the four `DraftSave*Spec` consumers and the other `testsupport` files for the helper names D4 moves (`waitFor`, `gateWaiters`, `blockers`, `waitsOn`, `activeBackends`, `anyWaitsOn`, `heldLocks`, `harnessFail`, `GatedTables`, `HangGuardMs`). There are zero hits. Widening those helpers into a trait therefore cannot collide with, or silently override, a consumer member.
- **The D5 mechanism exists as described.**
  - `TestShards.scala` reads `HELIO_TEST_SHARD_INDEX` and `HELIO_TEST_SHARD_COUNT` (lines 16-25).
  - `build.sbt:219-255` LPT-packs a shard over `test-suite-weights.tsv`, then groups it into up to 8 forked groups.
  - `backend/project/extract-fresh-junit.py` is tracked.
  - MISTAKES.md lines 355-400 give the project-path check and the `Total number of tests run` / `Suites: completed` greps that D5 cites.
  - `backend/target` does not exist in the worktree yet.
- **D5.4 guard referents exist.**
  - `scripts/check-scala-quality.mjs:57` has the `"org.scalatest."` rule.
  - `RouteTestBaseGuardSpec`, `EmbeddedPostgresStartGuardSpec`, `RlsTestRoleGrantsGuardSpec` and `OwnerIdGuardSpec` all exist under `backend/src/test/scala`.
  - `check:test-temp-dir-hygiene` is in `package.json:47`.
- **Parent-id hygiene.** I read HEL-1948's title to learn the parent epic's id, then grepped every file in the change dir for it. The count is 0 in all of them. The branch names HEL-1972.

### Round-1 change requests: are they addressed?

1. **CR1 (records must authenticate their run): addressed.**
   - D5.1 now moves every `backend/target/**/test-reports` aside before each recorded run, and records that it did so.
   - It cross-checks the XML-derived test and suite counts against ScalaTest's own summary in the captured log, and re-runs on any mismatch.
   - It requires MISTAKES.md's own-worktree project-path check on each log.
   - tasks.md promotes this to standing constraint C1.

   Together these close both false-pass paths I raised: lost forked events, which produce a count mismatch, and a stale baseline XML, which can no longer exist because the reports are moved aside first.
2. **CR2 ("scalatest-name guard" identification): addressed.** D5.4 now names HEL-1896's inline-`org.scalatest.` rule in `check:scala-quality` and `RouteTestBaseGuardSpec`, together with the other source-scanning guards. It keeps `ScalaTestSummaryGuard` as a separate run-outcome check.

The round-1 non-blocking notes are also folded in:
- D3 names `HelioRouteTest` and forbids a new implicit `ExecutionContext` (C3).
- The UUID-keyed shared-state criterion is stated, and the `submit` block stays last in its class.
- `ReadOnlySqlGuardSpec` starts at 1.0 per suite.
- The CI refresh covers every touched row.
- The grep runs across the whole repo, including `openspec/specs`.
- D5.3 now has a per-test body check by full name and attributes support-file helpers per original (C2).
- Standing Constraints is filled in.
- The `analyzeNodes` helpers are covered by D2.

### Verdict: CONFIRM

The current artifacts are internally consistent and match the live tree. Every acceptance criterion is traced to a task. The proof method in D5 now authenticates the run it comes from. Nothing remaining is a placeholder or a decision deferred in a way that blocks implementation.

### Non-blocking notes

1. **Sum the summaries in each log (D5.1).** A sharded run splits its suites into up to 8 forked groups (`build.sbt:219-255`). `ScalaTestSummaryGuard.evaluate` takes a `Seq` of summary texts, one per group. So one shard's log can hold several `Tests: succeeded N` / `Suites: completed N` blocks. The cross-check must compare the XML counts against the sum of every summary block in that log, not the first match. Otherwise a correct run reads as a mismatch and the "re-run on mismatch" rule loops forever.
2. **Dynamically registered tests in the per-test body check (D5.3).** Tests generated with `foreach { x => s"... $x" in {...} }` in ReadOnlySqlGuardSpec, AnalyzeSchemaWarningsSpec and ExpressionEvaluatorSpec have no literal title to key the check on. Compare the whole generating loop as one unit, and say so in the evidence rather than leaving it among the "explained differences".
3. **DraftRaceFixture alternative.** The file is only 6 lines over. Moving the top-level `RaceWriter`/`RaceOutcome` case classes (lines 31-82) into their own `testsupport` file would also leave the consumers unchanged, and it needs no visibility widening. D4's helper-trait plan is sound too (no name collisions, verified). Either route is acceptable, provided all four consumers change no line.
4. **Line counts in the PR body.** The ticket asks for the before and after line counts in the PR. Tasks 1.1 and 3.4 commit them as evidence. Make sure the delivery step also copies them into the PR body.
