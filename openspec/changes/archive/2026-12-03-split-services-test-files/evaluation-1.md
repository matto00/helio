## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 8602879ecdc5c8a4306e78ac7349ee7c23f7c249 against the live-resolved base db252ac8c56e4d7fc8f6fb8760d78e20feeb4b36
(commits 5cde93ed5 baseline evidence, 8602879ec split).

### Phase 1: Spec Review — PASS
Issues: none blocking.
- All 14 listed originals are split. Every touched or new Scala file in the four packages is 400 lines or fewer (largest:
  AlertEvaluationServiceSpec 382, AutoRunTriggerServiceSpec 379, PipelineCycleDetectionServiceApiSpec 378,
  PipelineRunServiceLaneAwarePreviewSpec 378; I re-measured them with `wc -l`). Three pointer-only files remain over 400
  (OutputRoutesSpec 2159, PipelineRunRoutesSpec 1261, RefinementServiceSpec 444). Each has the same line count as at the
  base (a one-line comment edit), so this PR does not grow them. They belong to other sub-waves.
- The design gives 23 classes for the 14 originals, and that is what exists. The class count follows D2.
- Tasks 1.1-3.5 are done. Task 3.6 (refresh weights from CI) is pending on purpose, as the brief says.
- No Flyway migration is touched (`git diff --name-only | grep -i migration` gives nothing). There are no production code
  changes apart from comment pointers in `PipelineRunPreview.scala`.
- The parent cleanup epic's id does not appear in the diff, the commit messages or the branch name (zero hits).
- CONSTRAINTS C1-C7 are honoured, as the evidence below shows. C5's CI half is still pending (task 3.6).

### Phase 2: Code Review — FAIL
Fresh gate evidence (my own runs, in the worktree):
- `nice -n 19 sbt -J-Xmx3g -batch "testOnly <23 classes + 5 guard specs>"`, with all class names in ONE argument string
  and the old test-reports moved aside first: exit 0, 409 tests, 28 suites, 0 failed/canceled. Fresh XML has timestamps
  from this run.
- From that XML, the multiset of full names for the 23 classes is 374 names. It is IDENTICAL to the committed
  `evidence/baseline-affected-names.txt` (nothing only-in-baseline, nothing only-in-fresh). That baseline file is
  byte-identical to the copy committed in 5cde93ed5, before the split. Per-suite counts match `after-affected-persuite.txt`.
- Guards: RouteTestBaseGuardSpec 4/4, EmbeddedPostgresStartGuardSpec 9/9, RlsTestRoleGrantsGuardSpec 8/8,
  OwnerIdGuardSpec 6/6 and ScalaTestSummaryGuardSpec 8/8 all pass. `npm run check:scala-quality` is clean (327 soft
  warnings, none new in scope). `npm run check:test-temp-dir-hygiene` is clean.
- Independent verbatim audit (my own script, not the executor's). For each original I compared the multiset of trimmed,
  non-blank, non-import lines at the base with the multiset over its new spec and support files, with `private`/`protected`
  normalised away. The only differences are new class/trait headers, `package` lines, HEL-1974 scaladoc, and the two
  reopened subject lines ("PipelineService.create (single-call transactional shape)" and "Concurrent edge-adding writes").
  Those subject lines leave the full test names unchanged, which the runtime name multiset confirms. No original line is
  missing. My audit agrees with `evidence/verbatim-check.txt`.
- Byte-for-byte spot checks: the known-flake test `accepts 'rejected' and emits a correlated telemetry line` and
  `closure-guard: all-Outputs arm ...` (PreviewOutputsSpec) are both identical to the base.
- Lifecycle: every support trait owns `embeddedPostgres`/`db` as per-instance `var`s, set in its own `beforeAll`
  (`VerifiedEmbeddedPostgres.start`) and closed in its own `afterAll`. There is no `object` holding a DB and no JVM-wide
  singleton. TerminalOrdering's `afterEach` lock release and its queues are in LockSupport, which HarnessSupport extends;
  they are not copied. The HelioRouteTest traits use a self-type with `HelioRouteTest` and add no new implicit
  EC/Materializer. `typedSystem` went from `private implicit` to `protected implicit`, same value, and the local
  `implicit val ec = routeEc` is unchanged.
- C4 sample: `dummyUser` (00000000-...-0001) is inserted by migrations (V10/V32/V41), so it exists in every fresh DB, and
  no test writes it. `PipelineRunServiceLifecycleSupport` wires no run guard, so the rate-window and concurrency-cap
  concerns do not apply. `countAssertionRows` is used only in AssertionPersistenceSpec, delta-style. In
  PipelineCreateTransactional, `seedUser()` runs in the shared `beforeAll`, so both classes have `ownerId`. `otherOwnerId`
  is a per-instance random UUID, and its only non-idempotent use, `newForeignSource()`, is called once
  (PipelineCreateTransactionalSpec.scala:314), in the first class. The record holds up.
- Weights: each of the 23 suites has exactly one row, and the tsv has no duplicate names. The first-pass rows carry a
  header comment naming the formula.
- Name pointers: I checked each updated target. "does not mutate last_run_status/last_run_at" is in PreviewOutputsSpec.
  The HEL-888 GUARD test is in PersistedTruncationSpec. The `stepRowCounts` value asserts are in LaneAwarePreviewSpec.
  `seedDsWithData` is in SeedSupport. `seedWriterPipeline` is in CycleDetectionServiceSupport. The API-level and
  duplicateStep blocks are in CycleDetectionServiceApiSpec. `FakeClaudeTransport` is in DashboardAuthoringServiceSupport.
  `new DbContext(db, db)` is in AuthoringTelemetrySupport. All correct.

Issues:
1. [mechanical, dead code] `backend/src/test/scala/com/helio/services/pipelines/PipelineRunServiceSpec.scala:24-25` and
   `:27-28` hold the same import block twice:
   `import scala.concurrent.{Await, ExecutionContext, Future}` / `import com.helio.domain.steps.SecondaryInput`.
   The base had these imports only once (lines 40-41). The duplicate most likely comes from the generation script.
   `Await` is also no longer used anywhere in this file (0 non-import uses), because `await` now lives in the support trait.
   No other touched file has duplicated import lines.
2. [mechanical, stale pointer, D7] `PipelineRunGuardIntegrationSupport.scala:70` (`PipelineRunServiceSpec.seedGrantee`) and
   `:85` (`PipelineRunServiceSpec`'s own `seedDsWithData`/`seedPipeline(dsId)`) point at helpers that this PR moved to
   `PipelineRunServiceSeedSupport` (`seedGrantee` is at SeedSupport:249, `seedDsWithData` at :66). The same kind of
   pointer in `OutputRoutesSpec:2036` was updated to `PipelineRunServiceSeedSupport.seedDsWithData`. Leaving these two
   because they sit "inside moved code, kept verbatim" is inconsistent with that fix. A comment-pointer edit is allowed
   under C2, provided it is explained in the verbatim evidence, as the other pointer fixes were.

### Phase 3: UI Review — N/A
The trigger `openspec/specs/**` technically matches: `openspec/specs/pipeline-preview-api/spec.md:53` has a one-word
comment-pointer change. That text has no runtime or UI effect, no frontend file changed, and the orchestrator said not to
start dev servers. I started no servers.

### Overall: FAIL

### Change Requests
1. `backend/src/test/scala/com/helio/services/pipelines/PipelineRunServiceSpec.scala:27-28`: delete the duplicate
   `import scala.concurrent.{Await, ExecutionContext, Future}` and `import com.helio.domain.steps.SecondaryInput`
   lines. On the remaining line 24, drop `Await` if it stays unused, giving `import scala.concurrent.{ExecutionContext, Future}`.
   Recompile, re-run the `PipelineRunServiceSpec` testOnly, and add a one-line note in `evidence/verbatim-check.txt`
   (import-only change).
2. `backend/src/test/scala/com/helio/services/pipelines/PipelineRunGuardIntegrationSupport.scala:70` and `:85`: change
   `PipelineRunServiceSpec.seedGrantee` to `PipelineRunServiceSeedSupport.seedGrantee`, and change
   "`PipelineRunServiceSpec`'s own `seedDsWithData`/`seedPipeline(dsId)`" to "`PipelineRunServiceSeedSupport`'s own
   ...". Move the corresponding entry in `evidence/name-references.txt` from LEFT AS IS to UPDATED, and add the two
   changed comment lines to the verbatim explanation.

### Non-blocking Suggestions
- Six new class scaladocs (AssertionPersistence, LaneAwarePreview, PersistedTruncation, PreviewOutputs, SourceExecution,
  TreeWalk) say "the former `PipelineRunServiceSpec`". That class still exists, so "of `PipelineRunServiceSpec`" (as the
  CycleDetection and DashboardAuthoring siblings word it) would be accurate.
- Executor deviation 1: the split files were generated by scripts in scratch (reading base blobs via `git show`) and
  copied in with `cp`, instead of separate Write/Edit calls. This is a process deviation from the lane command-shape rule,
  so name it in the PR. My independent audit shows the output is verbatim (identical runtime name multiset, line multisets
  match apart from headers and docs, spot-checked bodies byte-identical), so it is not a code finding. Its one visible
  artifact is Change Request 1.
- Executor deviation 2 (a scratch `rm` refused and not retried): this follows lane rule C11 and needs no action. Leave the
  scratch as it is.
