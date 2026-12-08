## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 04f3086317c97a3ef9f1cfc1ae51b322e1c3235d (change dir untracked; planning artifacts only).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/name-context-analyze-statements/HEL-2017`.
- **Current spec** (`backend/src/test/scala/com/helio/api/routes/pipelines/PipelineContextAnalyzeQueryCountSpec.scala`, 101 lines):
  count-only `CountingDataSource.wrap(ds, counter)` for `helio_app_test`/`helio_privileged` (l.24-28), `measure()` warm-up
  then reset then measure (l.64-69), `large shouldBe small` (l.81), `<= 16` (l.82); second test l.85-99. Matches design Context.
- **HEL-2003 tools exist as described**: `StatementLog`, recording overload `wrap(ds, counter, log, pool)`
  (`testsupport/CountingDataSource.scala`), `Observed`, `StatementLabel.of` / `problems(observed, expected, exact)`
  (`testsupport/StatementLabel.scala` l.69-77: unexpected always, `missing expected statement <l> (it no longer runs)`
  only when `exact`, multiset). D1's reuse-unchanged plan is feasible with no helper change.
- **Pattern parity with `OutputHistoryQueryCountSpec`**: pools named `app`/`priv`, `log.clear()` beside counter reset,
  `lastObserved = log.snapshot()`, `assertStatements` helper, `Bound = list.size`, exact on deterministic paths,
  sub-multiset only where a branch skips with the reason stated. The plan mirrors it exactly.
- **Exact match justified (D3)**: `PipelineContextAnalyzeReads.contextAnalyzeForOwner` (main l.32-71) is a strictly
  sequential for-comprehension: `listSummaries`, `listByPipelineInternalBatch`, `rootIdsOfBatch`,
  `listRootDataSourceIdsInternalBatch`, `findByIdsOwned`, `findByIdsInternal`; the per-pipeline `project` is map-backed
  (no DB). No data-dependent branch for a same-shape seed, so the statement multiset should be identical at 10 and
  200; labels strip the IN-list (table + projection only), so batch width cannot move a label. Exact is right, and
  D3's "differs between 10 and 200 = finding, never widen" matches the driver note.
- **Mutation 2 proves "missing"**: D5(c) correctly requires a production-path suppression (not deleting a list
  entry, which would produce "unexpected"), and `problems(..., exact = true)` emits the missing line. Sound.
- **Other test / DashboardListStatementCountSpec unchanged**: D1/D3 touch only the first test and the wrap; second
  test stays byte-identical (it uses no counters, so recording there is inert); `DashboardListStatementCountSpec`
  (count-only overload, own `wrapPool`) is out of the file set and task 5.1 confirms via `git diff`.
- **AC coverage**: AC1 -> 3.1; AC2 -> D4/3.1; AC3 -> 4.1; AC4 -> 4.2; AC5 -> D1/3.1/5.1. Out-of-scope
  `ProvenanceServiceSpec` excluded. No contract/schema change; test-only `--skip-specs` is correct.
- No placeholders/TBDs blocking implementation.

### Verdict: CONFIRM

### Non-blocking notes

1. **Mutation 2 target choice vs assertion order.** The size checks `contextItems(userA) should have size 10/200`
   (l.76, l.79) run BEFORE `large shouldBe small` and the planned named-list assertions. A suppression that changes the
   response (e.g. an empty substitute that makes `project` throw, so the pipeline is omitted) fails on the size check
   and never prints the `missing expected statement` line, which would not satisfy AC4. Pick a statement whose
   omission leaves 10/200 items (or confirm the red output literally contains `missing expected statement <label>`,
   as task 4.2 already requires). Do not reorder or weaken the size checks to make the mutation land.
2. **Session auth is stubbed.** `TwoUserRlsApiFixture.sessionRepo` (l.78-81) answers `findValidSession` from an
   in-memory map, so the design's "session authentication statements are counted" claim is likely wrong; expect the
   list to be the route's reads plus `set_config` per context transaction. Observation-first (D2) handles this, but
   comments must name what actually issues each statement, not the assumed auth path.
3. **DB target.** The fixture builds pools on "this spec's embedded Postgres" (`newPool` comment); verify which DB
   the spec actually uses before exporting the lane `DATABASE_URL`, per lane constraint C14 ("verify the form the
   test config accepts").
4. Empty-set short-circuits: if `findByIdsOwned`/`findByIdsInternal` skip the DB on an empty id set, they still run
   for this seed (roots, upsert target and the `ref` secondary are non-empty), so exact match holds; just don't seed
   a variant where a set is empty.
5. `tasks.md` has an empty `## Standing Constraints` header; harmless.
