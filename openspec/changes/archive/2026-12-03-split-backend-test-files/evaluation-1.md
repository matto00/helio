## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `d8be92f1637f0eefcc1d42acb31ce54d7f321f65` (four commits b72fef316..d8be92f16 on base
`a6aaa3a5434628d069f3dea78f8ea367d15b85fa`, resolved live with `resolve-review-base.sh`). The working tree was clean,
and HEAD was unchanged from the start to the end of the review. I re-derived every claim below myself. The
executor's evidence was used only as the comparison target. My raw outputs are in the main checkout's
`.concertino/scratch/HEL-1948/eval-1/`.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- **AC coverage.** All twelve files are split, every resulting file is ≤ 400 lines, the full-name multiset and the
  count are unchanged (verified below), the weights file is updated (first pass), shared fixtures were moved rather
  than copied, and the guards are green. The PR-body items (line counts, title, "Closes HEL-1972", "Part of
  HEL-1948") and task 3.6 (refreshing the weights from CI) are post-PR delivery steps and are still open, as
  expected.
- **Scope.** Apart from the 12 splits, the diff contains only one-line comment or scaladoc pointer edits (4 main
  files, 10 test files, `docs/live-draft-preview.md`) and the weights file. I read every `-`/`+` line of the pointer
  edits. Each one is a comment that renames the referenced spec. No code changed.
- **Constraints.**
  - C1: I followed the procedure myself (results in Phase 2).
  - C2: I re-derived the per-test check independently.
  - C3: every class that builds the `InProcessPipelineEngineSpecSupport` engine mixes in `HelioRouteTest`, and the
    trait's self-type enforces it. `ec` stays a non-implicit `protected val`, as the base's `private val` was.
    `InProcessPipelineEngineConnectorsSpec` builds `typedSystem` with `HelioRouteTest`. The TreeWalk classes never
    had `HelioRouteTest` (base line 21 has its own `implicit val ec`), and that is unchanged. No new implicit
    `ExecutionContext` exists anywhere: the non-test line multiset is identical (below).
- **Parent-epic id.** Zero hits in the diff, in all four commit messages, and in every file of the change dir. The
  branch names HEL-1972. No `claude.ai` link appears in any commit.
- **Planning artifacts.** design.md D4 describes moving the private lock-probe helpers. The implementation instead
  moved the top-level `RaceOrder`/`RaceWriter`/`RaceOutcome` types into `DraftRaceTypes.scala`. This is the
  alternative that skeptic-design-2 (non-blocking note 3) explicitly accepted, and files-modified.md records it. The
  four consumers changed no line, and `sealed trait RaceOrder` kept its case objects in the same file. Not blocking:
  see suggestions.

### Phase 2: Code Review — PASS
Issues: none blocking.

**Gates, run fresh by me in WORKTREE_PATH:**
- **Affected set plus five guard specs**, with `testOnly` of 44 suites + 5 guards. I moved `test-reports` aside
  first (the directory did not exist after the move). The run exited 0.
  - The log reports "Total number of tests run: 1393", "Suites: completed 49, aborted 0" and
    `hel1468-guard failed=0 aborted=0 unreadable=0`.
  - The fresh XML has 49 suites, 1393 testcases and 0 failures/errors. 1358 of those testcases are in the 44
    affected suites.
  - The sorted affected names are byte-identical to `evidence/baseline-affected-names.txt`
    (sha256 50dc3d04...c688).
  - Per-suite counts match `redistribution-table.txt` exactly.
- **Full `sbt testFull`** as 8 exact-partition shards (`HELIO_TEST_SHARD_COUNT=8`, `nice -n 19`, `-J-Xmx3g`). I moved
  `test-reports` aside before every shard. All 8 shards exited 0, with wall times of 177-240 s.
  - Per shard (tests run / suites): 724/75, 1276/115, 1547/118, 1707/119, 1271/119, 1582/119, 1604/119, 1974/120.
    The canceled counts were 1 in shard 1, 3 in shard 6 and 1 in shard 7.
  - Totals from the XML: 904 suites, 11,690 testcases, 0 failures/errors. This equals the log sums: 11,685 run plus
    5 canceled.
  - The sorted full-name list is byte-identical to `evidence/baseline-full-names.txt` (sha256 83851bcf...2a34, the
    same hash the executor recorded).
  - Each log loads this worktree's project exactly once, and no foreign worktree path appears.
  - This independently corroborates the executor's after-run. Its after logs also name the new suites (for example,
    `InProcessPipelineEngineConnectorsSpec` appears in `after-s0.log` and in no `base-s*.log`), so they come from
    the split tree. That rests on log content, not on mtimes.
- **Static checks.** `npm run check:scala-quality` reports "clean (313 soft warning(s))", and
  `npm run check:test-temp-dir-hygiene` reports clean. The guard specs all pass: RouteTestBaseGuardSpec 4/4,
  EmbeddedPostgresStartGuardSpec 9/9, RlsTestRoleGrantsGuardSpec 8/8, OwnerIdGuardSpec 6/6 and
  ScalaTestSummaryGuardSpec 8/8.

**Verbatim (C2), independently re-derived** with my own parser (`eval-1/verbatim.py`), comparing `git show
a6aaa3a54:` of the 12 originals against all 52 after files (the 12 originals plus 40 new files):
- **Test bodies.** Every `"<title>" in`/`ignore` registration is keyed by its container chain plus its title, and
  its body is normalized for indentation only. There are 805 static registrations before and 805 after, with **0
  mismatches**. Dynamic `foreach`/registrar loops are covered as literal text.
- **Non-test lines.** The global multiset of trimmed non-blank lines outside test bodies, ignoring
  package/import/class-header/brace/comment lines and `private`/`protected`, is 842 before and 842 after, with **0
  differences in either direction**. This proves that no helper is duplicated across files (D2) and that nothing
  was lost.
- **The check can fail.** Mutating one assertion and one fixture value in a scratch copy produced exactly one body
  mismatch and one ±line pair.

**Line counts.** Every file this change creates is ≤ 400 lines; the largest is
`InProcessPipelineEngineConnectorsSpec.scala` at 398. Every one of the 12 originals is now ≤ 305 lines.

**Weights.**
- All 44 affected suites have a row.
- No row this change added or kept for 4a is stale.
- The ten replaced rows were removed; ReadOnlySqlGuardSpec had no row before.
- The SparkJobSubmitter rows sum to the original plus 1.0, as D6 specifies.
- Three pre-existing stale-looking rows are not from this change (see suggestions).

**Rulings requested by the orchestrator:**
1. **`nodeStep` / `canonicalTypeToRuntimeClass` staying in their single class: COMPLIANT.**
   - `nodeStep` is referenced only in `PipelineAnalyzeServiceNodesSpec`, and `canonicalTypeToRuntimeClass` only in
     `PipelineAnalyzeServiceGroupByCoverageSpec` (grep of every engine spec).
   - D2's governing rule is "used by two or more → support file; used by one class → stays". The D2 sentence about
     moving them "if the analyzeNodes block is split" assumed both halves would need them. Neither helper is
     shared, so moving them would contradict the main rule.
   - The non-test multiset check shows neither helper is duplicated.
2. **The four over-400 files with one-line comment edits (`PipelineStep.scala` 424, `PipelineStepConfigCodecSpec`
   485, `PipelineAnalyzeRoutesSpec` 731, `PipelineRunServiceSpec` 2,737): COMPLIANT.**
   - Their line counts are identical before and after, and the edits are comment-only renames.
   - CONTRIBUTING.md line 24 says "over-limit files a PR does not grow are the file-length cleanup epic's backlog".
     The split obligation applies only to files a change pushes past ~400, or grows while already over it.
   - `docs/live-draft-preview.md` (802 lines, unchanged count) is a doc, not a source file.
   - `test-suite-weights.tsv` (831 → 862 lines) is a data registry consumed whole by `TestShards.scala`, not a source
     file. The ~400-line source rule does not apply to it.

**Other checks:**
- **Lifecycle (D3).**
  - `testForkedParallel := false` (build.sbt:128), so suites in one forked JVM run sequentially.
  - `SparkJobSubmitter.spark` is a `lazy val` (main line 37), and `SparkJobSubmitterSubmitSpec` builds and stops its
    own submitters. Splitting `submit` into its own class therefore cannot stop a session under another running
    suite.
  - `staticPayloads` is per instance and keyed by UUID.
- **Imports.** No explicit import in the split files is unused. A crude scan flagged only `DurationInt` (an implicit
  conversion; every file that imports it uses `.seconds`/`.millis`) and `Failure`/`Success` in DraftRaceFixture,
  which the base also flags. The split also dropped several imports that were unused in the base.
- **D7 references.** The pointer edits were checked against their targets:
  - `ExpressionEvaluatorFunctionsSpec.scala:38-46` covers the same `round` lines as the base's 637-645.
  - The `joinKey` test is still in `PipelineStepRequiredConfigSpec`.
  - `validateTolerant` and the agreement GUARD are still in `ExpressionEvaluatorSpec`.
  - The TreeWalk AC1 cases are still in `InProcessPipelineEngineTreeWalkSpec`.

### Phase 3: UI Review — N/A
No file matches `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. I started no dev servers.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `openspec/changes/split-backend-test-files/design.md` D4: before archiving, say that the race value types moved to
  `DraftRaceTypes.scala`, the skeptic-accepted alternative, instead of the lock-probe helpers. In D2, reword the
  `nodeStep`/`canonicalTypeToRuntimeClass` sentence to "each stays in the one class that uses it", so the archived
  design matches the code.
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineTreeWalkSpec.scala:15` still says "the
  pre-existing 2600+ line `InProcessPipelineEngineSpec`", which is no longer true (it is 305 lines). Change it to
  "the `InProcessPipelineEngine*Spec` family".
- There is a double space in `with HelioRouteTest  with` in the class headers of
  `InProcessPipelineEngine{Spec:12, DatePivotSpec:12, RowOpsSpec:12, StringOpsSpec:21, UnionLookupSpec:19,
  WindowJoinSpec:19}.scala`.
- `backend/src/test/scala/com/helio/domain/model/PipelineStepSpec.scala:13` says `[[InProcessPipelineEngineSpec]]`
  for "per-step behavior", which is now spread over nine classes. Consider `InProcessPipelineEngine*Spec`.
  `notes/comment-corpus-analysis.md:160` cites `InProcessPipelineEngineSpec.scala:1337`. It is a historical note,
  and leaving it is reasonable.
- Each `InProcessPipelineEngine*Spec` carries `import com.helio.domain.engine.InProcessPipelineEngine`, which is
  redundant in the same package. It was copied from the base, so it is harmless.
- Pre-existing and not caused by this change: `test-suite-weights.tsv` has rows for
  `com.helio.domain.connectors.RestApiConnectorSpec`, `SqlConnectorSpec` and
  `com.helio.services.insights.InsightRenderServiceSpec`. No class of those names exists; the connector specs are
  `*DriverSpec`. A later weights regeneration should drop them.
