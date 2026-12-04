## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 18da9afa3b24aa375499a456fe8644258fee3cff against the live-resolved base 0af9138a626a05653548bd65d6ca39599180be42.
My scratch scripts and logs are in `/home/matt/Development/helio/.concertino/scratch/HEL-1973/eval1/`.

### Phase 1: Spec Review — FAIL

Most of the review passes:

- The 13 originals are split into 31 spec classes, 12 support traits and 3 D4 helper objects.
- Every touched or new file under the infrastructure test tree is 400 lines or less.
- The four files outside it that got comment edits (`PipelineStepRepository.scala`, `DataSourceRepository.scala`,
  `DataSourceRoutesSpec.scala`, `PipelineRunGuardIntegrationSpec.scala`) were already over 400 lines. I checked each
  one's line count at base and at HEAD, and none of them grew.
- Tasks 1.x to 3.5 are done. Task 3.6 is open by design, because it needs the PR's first CI run.
- There is no scope creep, and the only production-file edits are comment-only.
- C1-C6 are honored, with one gap under D7, described below.

**Issue: D7 / AC "Name-pinned references to moved specs are updated in the same PR" is incomplete for
`DataSourceRepositorySpec`.** `evidence/name-references.txt` has no "Left" entry for `DataSourceRepositorySpec`, and two
references to tests that moved are still not updated:

- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsOwnerTablesDatasetRowOpsSpec.scala:129-130` cites
  `DataSourceRepositorySpec`'s "listRows returns the source's rows regardless of which AuthenticatedUser drives the
  DBIO context" test `(DataSourceRepositorySpec.scala:682)`. That test now lives in
  `DataSourceRepositoryListRowsAndSchemaSpec.scala:125`.
- `backend/src/test/scala/com/helio/domain/engine/DatasetSchemaMigrationSpec.scala:13` still says persistence-level
  schema-migration behaviour is covered in `DataSourceRepositorySpec`. The executor already changed the same claim at
  `:337` of the same file to `DataSourceRepositoryListRowsAndSchemaSpec`, so these two lines now disagree.

### Phase 2: Code Review — PASS

Gates I ran myself:

- **Affected set and guards.** I ran
  `nice -n 19 sbt -J-Xmx3g -batch -Dsbt.server.autostart=false "testOnly <31 split classes> + 5 guard specs"`. It
  exited 0 in 76 s: 347 tests run, 347 succeeded, 0 failed, 0 canceled, 36 suites, 0 aborted. The log's project paths
  are this worktree's.
- **Names from that run.** I took the full test names from the run's fresh JUnit XML and sorted them with
  `LC_ALL=C`. The multiset diff against `evidence/baseline-affected-names.txt` (312 names) is empty. That baseline file
  was committed in 0cbdaf62b, before the split commit.
- **`npm run check:scala-quality`:** clean (317 soft warnings, all pre-existing).
- **`npm run check:test-temp-dir-hygiene`:** clean.
- **Full `sbt testFull`:** I did not re-run it in 8 shards. Outside the affected suites the diff changes only comments
  and the weights file. Instead I checked the executor's raw shard logs: they sum to 11,722 tests run plus 5 canceled,
  which is 11,727. I also ran `cmp` on the committed `baseline-full-names.txt` and `after-full-names.txt` (identical),
  and on the two canceled-line files (identical). This full run must still be repeated at the final gate and in CI.

Independent static checks (scripts in the scratch dir):

- **`titles.py`.** For each of the 13 originals, the multiset of test-registration titles at base equals the union over
  its new classes. Inside each new class, the tests keep the original's relative order. All 13 pass.
- **`lines.py`.** I compared the multiset of trimmed non-blank lines in the 15 base files against the 49 new or changed
  files. The only differences are:
  - `private` changed to `protected` (with matching counts, so no helper is duplicated: D2 holds);
  - new class and trait headers, and "Part of the split" scaladoc lines;
  - the repeated subject strings (`"DataSourceRepository" should {` x2, `"PipelineRunRepository" should {` x2,
    `"RLS on dataset_rows" should {` x2);
  - the D4 plumbing;
  - the D7 comment edits.

  No assertion, fixture value or timeout line differs.
- **`d4.py`.** I inlined each D4 helper body at its call site in `FlywayNonSuperuserMigrationSpec` and diffed the
  result against the original test body, ignoring whitespace. The only differences are the
  `FlywayPreMigrationState(...)` return and the `import pre._` plumbing. Statement order and the
  `try/finally` structure are unchanged.

Executor question 1 (V100 `implicit val mat` changed to `val mat`): this preserves behaviour.

- In the original, the class-local implicit won over `RouteTest.materializer` by the derived-class specificity rule.
- Once the val moves into a self-typed trait that does not derive from `RouteTest`, the two implicits become ambiguous.
  Dropping `implicit` is the smallest fix.
- `DataSourceService`'s `Materializer` parameter is `@annotation.unused` (`DataSourceService.scala:72`), so which
  instance is passed cannot change behaviour.
- Both values come from `SystemMaterializer` on the same classic system anyway, so they are the same instance.
- `DataSourceReferenceGuardNonSuperuserSpec` already relied on `RouteTest`'s materializer at base.
- No new implicit `ExecutionContext` was added (C3).

Executor question 2: the comment-only edits in the over-400-line files are fine, because none of them grew. Leaving
`V98__pipeline_roots.sql` unedited is correct, since it is a checksummed migration.

C3 and C4: every class starts its own `VerifiedEmbeddedPostgres` through its support trait's `beforeAll`/`afterAll`.

- **`V94OutputsMigrationFixture`:** each V94 class re-runs the whole `beforeAll`.
- **V100:** the mutation tests 3.7 and 3.7a and the post-mutation sanity test stay together, in order.
- **V94 RLS block:** it stays whole, as the last block of `V94OutputsMigrationDataAndRlsSpec`.
- **PipelineRun concurrency-cap tests:** they use fresh owners. The base comment at `:576-587` confirms they never read
  the accumulated `systemUser` rows.
- **`evidence/c4-fresh-db-record.txt`:** its per-class reasoning is consistent with the code.

### Phase 3: UI Review — N/A

There are no changes under `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`.

### Overall: FAIL

### Change Requests

1. In `backend/src/test/scala/com/helio/infrastructure/persistence/RlsOwnerTablesDatasetRowOpsSpec.scala:129-130`:
   - Change `` `DataSourceRepositorySpec`'s "listRows returns ..." test (DataSourceRepositorySpec.scala:682) `` to
     name `DataSourceRepositoryListRowsAndSchemaSpec`.
   - Drop the line number, or correct it to `DataSourceRepositoryListRowsAndSchemaSpec.scala:125`.

   This is a comment line inside a moved test body. List the edit as an explained D7 difference in
   `evidence/verbatim-check.txt`.
2. In `backend/src/test/scala/com/helio/domain/engine/DatasetSchemaMigrationSpec.scala:13`, change
   `DataSourceRepositorySpec` to `DataSourceRepositoryListRowsAndSchemaSpec`. This makes it match the edit already made
   at `:337` of the same file.
3. Re-run `git grep -w` for all 13 original names and complete `evidence/name-references.txt`:
   - Add a `DataSourceRepositorySpec` entry: the two updates above, plus the hits left alone with their reasons
     (`DataSourceSpec.scala:15` repository round-trip, `DatasetRowsReaderBehaviorPreservingSpec.scala:28`,
     `AlertRuleRepositorySpec.scala:246`; all general and still true of the remaining class).
   - Confirm that no other original has an unlisted hit.

   After these comment-only edits, re-run `check:scala-quality` and the affected `testOnly`. The name multiset must stay
   identical, because no test title changes.

### Non-blocking Suggestions

- `V100ZeroRootGuardSupport.scala:28`: `protected val mat` is no longer read anywhere. Keeping it is behaviour-neutral
  and preserves the original eager initialization. If you keep it, add a one-line comment saying why it exists and is
  not implicit, so nobody "fixes" it back into an ambiguity.
- `PipelineRunRepositoryConcurrencyCapSpec.scala:22-31`: the moved comment says "this file's PRE-EXISTING tests". Those
  tests now live in `PipelineRunRepositorySpec`. It was moved verbatim, so this is optional.
