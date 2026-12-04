## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `a6fda59f987af6d15968361f5c2dc74d6b3864bd` (clean tree) against base `7856c18dc` (resolved live with
`resolve-review-base.sh`). Commits: d0e7292ff (baseline records), 2b5aab7aa (splits), a6fda59f9 (proof). Spawn-cwd guard: READY.
All evaluator scripts, logs and XML are in the main checkout's `.concertino/scratch/HEL-1975/eval/`. They were written from scratch
and do not reuse the executor's `verbatim.py`, `gen.py`, `mkclass2.py` or `analyze.py`.

### Phase 1: Spec Review — PASS
Issues: none blocking.
- The 16 files listed in ticket.md are split, and every resulting file is at or under 400 lines (see Phase 2, item 7).
- No test title changed. No assertion, fixture value or timeout changed. The full-name multiset is unchanged (Phase 2, items 1 and 2).
- The design's per-original class counts are met: 10 extra DB-backed classes, within D2's "roughly eight to ten". Pure originals: 2 extra classes.
- Tasks 1.x to 3.x are done and match the diff. Tasks 4.1 to 4.3 are open: the weights refresh from the PR's CI, the leg times
  and the PR-body re-derivation all come after the draft PR, so they are out of scope this cycle as briefed. They stay owed to the
  final gate (C5, C8, D5.5).
- No spec delta, schema, API or production behaviour is touched. The only change in `backend/src/main` is a one-line comment
  pointer in `RefinementEditShape.scala:82`.
- Standing constraints C1 to C8 are honoured for everything in scope this cycle. C5 and the CI half of C8 are pending (task 4.x).

### Phase 2: Code Review — PASS
Gates (backend only: no `frontend/**` change, so the npm frontend gates do not apply). I ran each one myself at HEAD
`a6fda59f9`, with `nice -n 19 sbt -J-Xmx3g -batch`, in the foreground, after moving every `backend/target/**/test-reports` aside
before each run. Every run's log and XML were cross-checked against each other:
- **Affected set**: `testOnly` over the 28 suites plus `RouteTestBaseGuardSpec`. Result: 29 suites, 474 tests, 0 failed. The XML
  matches the log and the project paths are this worktree's own. Excluding the 4 guard tests, the 470 full names equal
  `evidence/baseline-affected-names.txt` exactly (C-locale sorted diff is empty).
- **Full `testFull`**: 8 exact-partition shards (`HELIO_TEST_SHARD_INDEX=0..7`, `COUNT=8`), each shard 184 to 275 s, every one
  under the 600 s timeout. Result: 11,727 testcases (11,722 run, 5 canceled), 0 failed, 0 aborted, and every shard's XML matches its
  log. The sorted full-name multiset equals `evidence/baseline-full-names.txt` and `evidence/after-full-names.txt` exactly. The 5
  CANCELED marker lines equal `baseline-full-canceled-lines.txt`. No known flake fired. The guards inside the run are green:
  RouteTestBaseGuardSpec 4, EmbeddedPostgresStartGuardSpec 9, RlsTestRoleGrantsGuardSpec 8, OwnerIdGuardSpec 6,
  ScalaTestSummaryGuardSpec 8.
- `npm run check:scala-quality`: clean (337 soft warnings, 0 errors).
- `npm run check:test-temp-dir-hygiene`: clean.

The eight points from the brief:

1. **Generated files proven verbatim, independently.** `ev_verbatim.py` reads both trees with `git show` (BASE `7856c18dc`, HEAD)
   and works from scratch. Its Scala scanner masks comments and strings, matches braces, and builds full test names from the nested
   `should`/`when`/`in` scopes. The results:
   - **Per test, by full name and trimmed body**: 397 of 397 static and interpolated test registrations are identical. This total
     counts the dynamic registrations inside loops, and each loop moved whole with its inputs. In every new class the tests run in
     the same relative order as in the original.
   - **Per original, the trimmed line multiset**: I compared each original against the union of its new spec and support files.
     Visibility modifiers (`private`/`protected`) and imports were ignored here and checked separately. Every remaining difference
     is one of these: a class or trait declaration line, the new doc comments, a re-opened subject line (`"PatchSetApplyService.apply"
     should {` x3, `"PatchSetPreviewService.preview" should {`, `"computeColumnStats" should {`) or closing braces. No code line was
     added or lost.
   - **Imports**: no new file imports any name its original did not import (`ev_imports.py`, 0 extras). So no new implicit enters
     scope through an import, for example `journaledEditFormat`, `spray.json._` or `adapter._`.
2. **The after-proof ran on an uncommitted tree.** The scratch timestamps confirm it: every after-* run finished between 01:17 and
   01:58, and the split commit is 02:01. I did not rely on those runs. I re-ran the affected set and all 8 shards on the committed
   HEAD, with the results above. The committed after-* name evidence matches what HEAD actually runs.
3. **D3 deviation (support traits `extends HelioRouteTest with BeforeAndAfterAll`).** No implicit value changed:
   - Each `typedSystem`/`mat`/`ec` line is byte-identical to the base apart from `private` becoming `protected` (item 1's multiset).
   - No implicit `ExecutionContext`/`Materializer` was added; only the existing lines moved.
   - The deviation is behaviour-preserving. Because the support trait extends HelioRouteTest, `mat` is defined in a subclass of
     `RouteTest`, so Scala 2.13's derivation rule picks it over `RouteTest.materializer`, which is exactly what the original
     in-class member did.
   - Linearisation is unchanged for the classes: HelioRouteTest and BeforeAndAfterAll are already earlier in each class's mixin
     list, and the support trait is mixed in last. Its `beforeAll`/`afterAll` override therefore stays outermost, as the class
     body's own override was before.
   - RouteTestBaseGuardSpec is green (4/4) in both of my runs.
4. **"Outer reference cannot be checked at run time" warnings: not a violation, and not new.** The base run's log
   (`scratch/HEL-1975/base-affected.log`) shows the same warning on the same `private final case class` declarations at base:
   - `PatchSetPreviewWriteParitySpec.scala:188, 211, 212` (Graph/Scenario/Entry)
   - `WorkspaceSearchServiceSpec.scala:146`, `WorkspaceTeardownServiceSpec.scala:203`, `WorkspaceContextServiceSpec.scala:233` (SeededPipeline)

   That is 6 warnings at base. After the split there are still 6: 5 in `compile2.log`, plus `WorkspaceContextServiceSupport.scala:214`
   in `compile3.log`. The same lines now read `protected final case class`. So the warnings moved with the code and were not
   introduced.

   The build is not `-Werror`, and `check:scala-quality` (the repo's Scala lint) is clean. The "fix it now" rule covers lint and
   scan findings, and a relocated, pre-existing compiler warning on verbatim-moved code is neither. Clearing it would mean changing
   the moved declarations, which conflicts with C2/C7 (verbatim moves). It is not a change request. The evidence wording is wrong,
   though; see the suggestions.
5. **C4 DB-state record: the spot-checked claims hold.**
   - **WorkspaceContextServiceSpec**: "4.2 owner-scoping" (exact `Vector("a-source")`/`b-source` and the counts) is still the second
     test of the first class, after 4.1, which writes nothing.
   - The 6.3 joinHints test (`SchemaValiditySpec:252-272`) creates both A's and B's `order_id` outputs inside the test. So
     `respB.joinHints shouldBe empty` still has A's data present and is not vacuous on a fresh DB.
   - `connectors should have length 1` is preceded only by its own `connectorRepo.create`.
   - "omit another user's Connectors" writes userB and reads userEmpty.
   - The budget test uses `freshUser()`.
   - **WorkspaceSearchServiceSpec, WorkspaceTeardownServiceSpec and FormAndConversationObjectDrainSpec** are single-class splits:
     one database and an unchanged test order, so their teardown/drain counts are unaffected.
   - **Patch-set apply/undo**: every list or read in the three new apply classes is scoped to the test's own pipeline or
     application id (`listByPipelineInternal(PipelineId(pipeline.id))`, `findById(own id)`). The 5.1c journal-retention test applies
     21 of its own edits and asserts that its own first id is pruned and its own last id survives, so it holds on a fresh DB. Both
     LaterWork undo specs are single-class.
   - **Sources**: a scripted check of the HEAD test bodies agrees with the record. All 64 DataSourceService tests open with
     `cleanDb()`. In SourceServiceInferAndRefreshSpec, the 4 tests without it are the infer tests, which read no table:
     `SELECT 1 ...`, a nonexistent table, and a stubbed connector.
6. **Weights (first pass)**:
   - No original suite name was removed; every original class is kept for one group.
   - All 12 new suites have a row, and none of the 28 is missing.
   - All 28 rows are within 0.06 s of my recomputation of `(base - 1.0) * testShare + max(1.0, setup)`. The gap is rounding: the
     recorded setup values carry one decimal.
   - The 28 per-class `testOnly` measurement runs (`scratch/HEL-1975/w-*.log/.result.txt`) exist, each with exit 0.
   - The CI refresh (C5) is still owed.
7. **Name-pinned references (D7)**: I re-ran the whole-repo `git grep -w` for the 16 names, excluding `openspec/changes/archive`
   and this change. It found 88 hits. Every updated pointer resolves to where the named test or helper now lives:
   - `PatchSetPreviewServiceGuardsSpec` (joinKey proof)
   - `SourceServiceInferAndRefreshSpec` (the HEL-599/1015 preview test)
   - `PatchSetApplyServicePipelineStepSpec:288` (empty join secondaryInput)
   - `AssistantToolExecutorGateSpec:37` (untested inline rest_api)
   - `SourceServiceSupport.sqlConfig:82`
   - `DataSourceServiceSupport` (isBlocked override, LocalFileSystem)
   - `WorkspaceTeardownServiceSupport` (dual-role harness)
   - `AssistantToolExecutorSupport` (null defaults)

   The hits left unchanged name a class that still exists and still holds the named test, or that mixes in the named harness. The
   `ConditionalFormatsWriteSpec:113` title is correctly left byte-identical.

   Files touched outside `backend/src/test`: `backend/project/test-suite-weights.tsv` and `RefinementEditShape.scala` (comment
   only). No Flyway migration is touched (0 `db/migration` paths in the diff).

   Every new or touched file in the four packages is at or under 400 lines; `line-counts-after.txt` matches HEAD for all 49 entries.
   Three touched files outside the packages were already over 400 lines and did not grow (one comment line swapped in each):
   AuditMutationInstrumentationSpec 1229, PipelineAnalyzeProposalRoutesSpec 705, DataSourceRoutesSpec 2870. They belong to their
   own waves.
8. **Epic id**: the parent of HEL-1948 (looked up in Linear) has 0 occurrences in the commit messages, the added diff lines, the
   branch name and the change directory.

Checklist: canonical quality is clean (no inline FQNs, and the scala-quality check passes). No helper is duplicated by this change.
The LaterWork pair's near-parallel lifecycle was already present at base and is disclosed. Support traits are shared only between
classes of the same original. Type safety, security and error handling are unchanged (test-only moves). There is no dead code and
no premature abstraction, and the change is behaviour-preserving as shown above.

### Phase 3: UI Review — N/A
No trigger path changed (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). No dev servers were started.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `evidence/split-method.txt` "COMPILER WARNING (new, harmless)" is wrong on two counts:
  - The warnings are not new. The same 6 warnings exist at base on the same declarations (`base-affected.log`).
  - It names 5 sites and misses `WorkspaceContextServiceSupport.scala:214`.

  When task 4.3 re-derives the evidence, reword it to "6 pre-existing warnings relocated with their declarations (base sites ...)".
- `evidence/after-proof-summary.txt` says "tree = the commit that adds this file". The runs actually ran on the uncommitted
  working tree before 2b5aab7aa. They are now corroborated at HEAD by this evaluation's re-run, so this costs nothing, but the
  sentence should say so.
- Pointer consistency (optional): a few "X's dual-pool harness / identical setup" mentions still name the original class:
  - `PatchSetPreviewServiceSpec.scala:32`, `WorkspaceContextServiceSpec.scala:27`, `RefinementServiceSpec.scala:27`
  - `WorkspaceContextServiceAgentContextSpec.scala:58,81`

  Analogous mentions were moved to `*Support`: `ResourceTaggingSpec:48`, `AuditMutationInstrumentationSpec:87`. Both forms
  resolve, because the class still mixes in the harness. Aligning them is optional.
