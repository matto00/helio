## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 6eb42b72afcd07ce0a6ef5701d5492750a420e4a against the live-resolved base 1dcda84e72c55c7dcbc7a61da67f11cf2c89e8e2
(commits 89dbce40f baseline evidence, 26aff9d6e split, 6eb42b72a evidence/tasks/files-modified). No UI change: Phase 3 N/A.
Evaluator scratch (my own scripts, logs, XML): main checkout `.concertino/scratch/HEL-1977/eval1-*`.

### Phase 1: Spec Review — FAIL (one wrong pointer edit; evidence wording)

- ACs addressed for this cycle: before/after line counts recorded, split by behaviour group with subjects kept, test count
  unchanged (502 affected / 11,758 full), weights first pass, guards green, every file <= 400. Tasks 4.1-4.3 (CI weights refresh,
  leg times, final-head re-derivation) are open by design and are not part of this cycle.
- No scope creep: outside `backend/src/test` the diff touches only the weights file, two main-code scaladoc comments
  (`PipelineRunLatestRoutes.scala`, `PipelineRunPreview.scala`) and one `openspec/specs/pipeline-preview-api/spec.md` line
  (a pointer fix, no requirement change). No Flyway migration touched.
- Constraints C1-C10: honoured, except D7/C7 accuracy of one pointer (Change Request 1) and two inaccurate sentences in committed
  evidence (Change Request 2).
- D7 pointer check, each edited pointer verified against where the cited test now lives:
  - Correct: PipelineRunLatestRoutes (`makeRoutes` is in PipelineRunRoutesSupport), PipelineRunPreview x2 and the spec.md line
    (`last_run_status` preview tests are in OutputRoutesOpsListPreviewSpec), MultiRootIsolationSpec (multi-root ambiguity block is
    in OutputRoutesOpsListPreviewSpec:283), PipelineRunServiceTreeWalkSpec ("created AFTER its node already ran" is in
    OutputRoutesRowsSortSpec), OutputFilterCapabilitySpec, PipelineRepositoryRunTransactionallyRlsSpec, HookRoutesSpec:153,
    PipelineRunServiceSeedSupport:264, ComputeStepSpec, ExpressionEvaluatorSpec, PipelineStepConfigCodecSpec (the
    unsupported-value analyze validators all moved to PipelineAnalyzeRoutesValidatorsSpec).
  - WRONG: `backend/src/test/scala/com/helio/services/pipelines/PipelineCreateTransactionalSupport.scala:79` now says the six
    cross-owner join/union/lookup POST/PATCH tests are `PipelineStepRoutesJoinUnionLookupSpec.scala`'s. Only five are there
    (JoinUnionLookupSpec:79, 204, 235, 260, 335); the sixth, "PATCH lookup step config to cross-user reference-source returns 404
    and leaves config unchanged", is `PipelineStepRoutesReorderSpec.scala:43`. Before this PR the pointer was accurate (all six in
    PipelineStepRoutesSpec); this PR made it false.
- Left references (name-references.txt "LEFT" list) re-grepped with `git grep -w` per original name: the list is complete and
  each left hit is either a class that still exists and holds what is cited, a comment inside a moved verbatim body, or historical.

### Phase 2: Code Review — PASS

Gates (my own fresh runs at HEAD, not the executor's report):
- `sbt testOnly` of the 29 new/kept test classes (`nice -n 19`, `-J-Xmx3g`, test-reports moved aside first, recorded in
  `eval1-reports-before.txt`): exit 0, 98 s, "Total number of tests run: 502, Suites: completed 29, aborted 0, succeeded 502,
  failed 0, canceled 0"; XML 29 suites / 502 testcases, suite timestamps 10:42:21-10:43:49 today (this run); log project paths are
  this worktree's own. My XML full-name multiset equals the executor's base-affected XML (`xml/base-affected`, 8 suites) exactly:
  diff empty both ways. The testOnly also compiled the whole test tree (pointer-edited files included).
- Guard specs fresh: RouteTestBaseGuardSpec, EmbeddedPostgresStartGuardSpec, RlsTestRoleGrantsGuardSpec, OwnerIdGuardSpec,
  ScalaTestSummaryGuardSpec: 5 suites, 35 tests, all succeeded. `[hel1468-guard] ScalaTest summary: failed=0 aborted=0` in the
  affected run.
- `npm run check:scala-quality`: clean (375 soft warnings, pre-existing). `check:test-temp-dir-hygiene`: clean.
  `check:openspec`: clean. `check:spec-structure`: passed. `check:node-root-encoding`: clean.
- "scalatest-name guard": confirmed there is no separate script. `git grep -i scalatest` over scripts/.husky/.github/backend/project
  finds only ScalaTestSummaryGuard / ScalaTestFailureGuard, ci-sbt and the scala-quality FQN list. Same result as 4e.
- I did not re-run the full `testFull` (8 shards). The changes outside the 29 classes are comments only, and I re-derived the
  executor's full-run records myself (below).

Verbatim proof, re-done independently (my own tokenizer `eval1-verbatim.py`, not gen4.py/verbatim.py: it masks strings, nested
comments and char literals, finds WordSpec registrations, builds full names from the enclosing should/when literals and extracts
bodies by brace matching; it reads base blobs with `git show 1dcda84e7:` and HEAD files from the worktree):
- Per test, body by full name, indentation-normalised: 493 of 493 registration sites identical, the full-name multiset equal for
  every original, and the relative test order inside every new class follows the original.
- Per original, multiset of trimmed non-blank non-test lines (package/import/brace-only ignored, `private`/`protected` visibility
  normalised): nothing is missing except the original class-declaration tail lines (`with BeforeAndAfterAll [with ...] {`) and
  the `// Tests` comment in PipelineAnalyzeRoutesSpec (both named in split-method.txt). Extra lines are only new class/trait
  headers, the HEL-1977 doc comments and the reopened subject lines (`"PipelineStepRoutes" should {` x5,
  `"PipelineRun routes (composed)" should {` x2, plus one each for analyze-proposal, analyze, the two Output subjects and three
  DataSource subjects), all byte-identical to the originals' subject literals.
- Class-body-local imports: per-original multiset hashes are identical base vs new. Top-level wildcard imports (spray.json._,
  adapter._, domain.model._, Directives._, model._, api._) are kept in every new file.

Test-set records (C1/C6), re-derived from the executor's raw XML and logs rather than trusted:
- My parse of `xml/base-s0..7` vs `xml/after-s0..7`: 11,758 / 11,758 testcases, 969 / 990 suites (+21 = the 21 extra classes,
  no suite removed, no duplicate suite report), full-name multiset diff empty, failure/error/skipped none on either side.
  `xml/base-affected` vs `xml/after-affected`: 502 / 502, diff empty.
- Every shard log's ScalaTest summary matches the recorded counts; every log names only this worktree's project path.
- Canceled markers: the sorted `!!! CANCELED !!!` lines across base and after logs hash identically (5 each, the HELIO_MEASURE
  and heap-measure report-only tests).
- The `aside/<tag>` dirs hold more XML than one run in places (e.g. after-s2: 249), which means some tags were re-run and the
  move nested earlier dirs. The records use `xml/<tag>` (copied after each run), whose per-tag counts equal that tag's log
  summary, so this does not affect authenticity.

C4 DB-state record, riskiest claims spot-checked in source:
- Root, Acl: single class each, order unchanged. Nothing moved across a DB boundary.
- Output `GET /outputs` with shared `owner` (OutputRoutesOpsListPreviewSpec:127-200): each test creates its own rows and asserts
  `contain allOf` / `find(_.id == ...)` / `find(_.name == ...)` / size 1 at limit=1 over its own three. On a fresh DB none can be
  vacuous (each needs its own row present). Fewer prior rows only removes the original's exposure to default-page truncation.
- Run: the only count is `pipeline_runs WHERE pipeline_id = pid` (PersistenceSpec:199). No `GET /pipelines` list read.
- PipelineStepRoutesSpec `cleanSteps()` = `DELETE FROM pipeline_steps` only (Support:66-69); `seedPipeline()` mints random
  uuids. The first test of each new Step class is cleanSteps+seedPipeline or a literal unknown-id 404 (JoinUnionLookupSpec:40).
- AnalyzeProposal `dataSourceCount()`/`pipelineCount()`/`pipelineStepCount()`: used only in the first-class test at base line 189
  (now Spec:51-74), which starts with `cleanAll()`. The ValidationSpec tests without `cleanAll()` (base 428, 458) send bodies
  rejected before any DB read.
- DataSource: the tests without a leading `cleanDb()` are unknown-id 404s, infer/test routes and the SQL guard loop. The two
  "updatedAt matches" tests call `cleanDb()` on their first code line.
- No class-level mutable state is shared across tests in the support traits (only `backfillFutures`, keyed by per-test Output id).

D2/C3:
- Every class-level member defined in more than one new file was already duplicated across the eight originals at the base
  (same 29 names, same multiplicity pattern). The split adds no duplication.
- Each support trait is used only by classes from its own original. The other files naming PipelineRunRoutesSupport /
  OutputRoutesSupport mention it in comments only.
- Every test class still mixes in `HelioRouteTest`. The supports `extends HelioRouteTest with BeforeAndAfterAll` with a self-type
  (the 4d/4e resolution, named in split-method.txt). The only implicit vals are the moved `typedSystem` and method-local
  `implicit val ec`, all verbatim. No new implicit ExecutionContext or Materializer.

Weights first pass:
- The eight originals' rows are replaced. All 29 class names are present (PipelineAclSpec's row is unchanged at 1.933, which is
  what the stated formula gives: 0.933 x 1 + max(1.0, 1.0)).
- No other row changed (diff shows one `#` comment plus these rows).
- Spot recomputes are consistent with "(orig - 1.0) x test share + max(1.0, setup)": Root 0.8 + 2.13 = 2.93,
  DataSourceRoutesSpec 40.355 x 23/161 + 1.3 = 7.07 (recorded 7.094, setup is rounded in the table).

Line counts:
- Every touched or new Scala file is <= 400 (largest 393). `git ls-files 'backend/src/test/**.scala' | xargs wc -l` over 400
  is empty at HEAD, matching over-400-final.txt. Each line-counts-after.txt entry equals `wc -l` at HEAD.
- The only touched file over 400 is the data file test-suite-weights.tsv (927 -> 949 lines), not source code.

Epic id: the parent epic id (HEL-1948's title prefix) has 0 hits in `git diff base...HEAD`, the three commit messages, the branch
name, the PR title/body/comments, and the change's evidence files.

### Phase 3: UI Review — N/A

There are no frontend/**, ApiRoutes.scala, schemas/** or requirement changes. The openspec/specs edit is a one-line test-name
pointer.

### Overall: FAIL

### Change Requests

1. `backend/src/test/scala/com/helio/services/pipelines/PipelineCreateTransactionalSupport.scala:79-80`: the pointer this PR
   wrote is false. It says `PipelineStepRoutesJoinUnionLookupSpec.scala's six POST/PATCH tests`, but that class holds five of
   them. The sixth ("PATCH lookup step config to cross-user reference-source returns 404 and leaves config unchanged") is in
   `PipelineStepRoutesReorderSpec.scala:43`. Make the comment name both classes, for example "(the six POST/PATCH tests in
   PipelineStepRoutesJoinUnionLookupSpec.scala and PipelineStepRoutesReorderSpec.scala)". Then update the matching line in
   `evidence/name-references.txt`. Comment-only; keep the file <= 400.
2. Correct two inaccurate statements about the dynamic tests in committed evidence. DataSourceRoutesSpec has two `for` loops:
   the HEL-1252 reference-kind loop (one literal, 4 runtime tests, each starting with `cleanDb()`, now
   `DataSourceRoutesDeleteInferSpec.scala:96-103`) and the SQL-guard loop (3 literals, 9 runtime tests, no `cleanDb()`).
   The 493 static count includes all 4 loop literals: 493 - 4 + 13 = 502.
   - `evidence/split-method.txt` ("The nine dynamic tests (the guard-rejected SQL loop ...) ... 493 + 9 = 502"): state both
     loops and the arithmetic above, and say both loops moved whole with their inputs.
   - `evidence/c4-fresh-db-record.txt` (DataSourceRoutesSpec paragraph, "plus the 9 dynamic ones, which do not"): the 4
     reference-kind tests do begin with `cleanDb()`; only the 9 SQL-guard tests do not.

### Non-blocking Suggestions

- Follow-up triage, all pre-existing and left verbatim correctly per C7. These are candidates for the orchestrator's follow-up
  list, not for this PR.
  - `OutputRoutesSortFilterSpec.scala:267`: the comment's `testOnly *OutputRoutesSpec -- -z "task 7.1"` example now selects nothing.
  - `PipelineCapabilitiesRoutesSpec.scala:42,45,52` cites a "triad" comment and the RLS setup in `OutputRoutesSpec`. The triad
    comment was already absent at the base, and the RLS setup now lives in `OutputRoutesSupport`.
  - `PipelineRunRoutesSupport.scala:147` keeps an inline `java.awt.image.BufferedImage` FQN carried verbatim from the base;
    check:scala-quality's prefix list does not cover `java.awt.`.
- `import spray.json._` appears twice in each of the three PipelineAnalyzeRoutes* files. The generator copied the base file's
  existing duplicate. It is harmless but could be dropped.
- Evaluator housekeeping: I moved the worktree's `backend/target/.../test-reports` aside before each of my two runs (to
  `.concertino/scratch/HEL-1977/eval1-aside/1` and `eval1-aside2/1`). The executor's recorded runs are unaffected, because their
  XML was already copied to `xml/<tag>`.
