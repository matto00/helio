## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD db252ac8c56e4d7fc8f6fb8760d78e20feeb4b36 (branch task/split-backend-test-files-wave-4c/hel-1974,
change dir untracked). Artifacts read: ticket.md, proposal.md, design.md, tasks.md, workflow-state.md; precedent
`openspec/changes/archive/2026-12-03-split-infrastructure-test-files/` (design.md D2/D3, skeptic-design-1.md).

### What I verified (with evidence)

- **File list and line counts.** `wc -l` over every `*.scala` in `services/{pipelines,proposals,alerts,auth}` of the
  test tree, filtered to > 400: exactly the fourteen files with exactly the ticket's counts (408 ... 2737).
  `RowCapRunSpec.scala` is 202. Confirmed.
- **Lifecycle.** Every one of the fourteen starts its own DB via `VerifiedEmbeddedPostgres.start(...)` in its own
  `beforeAll` (e.g. `PipelineRunServiceSpec.scala:127-128`, `AuthoringTelemetrySpec.scala:98`). Confirmed.
  `Test / testForkedParallel := false` (`backend/build.sbt:128`), so suites in a fork group run sequentially.
- **Cleaning shape.** `def cleanDb` exists in exactly the six files the design names; none of the other eight has
  one; none uses `beforeEach` except `PipelineRunServiceTerminalOrderingSpec` (`afterEach` at `:70-72`). Confirmed.
  Per-test scan of the six cleaning files (test bodies with no `cleanDb()` call): AlertRuleServiceSpec 0/19,
  AuthServiceSpec 0/32, FireTimeRunConfigGateSpec 0/10, PipelineScheduleServiceSpec 1/27 (`:258`, unknown-id
  NotFound), AutoRunTriggerServiceSpec 2/21 (`:299`, `:401`), AlertEvaluationServiceSpec 12/34 (`:136-200`, pure
  value/comparator tests). D3's per-test rule is conservative and correct either way.
- **Shared-state claims.** `PipelineRunGuardIntegrationSpec.scala:42-45` fresh owner per test (confirmed);
  `PipelineCreateTransactionalSpec.scala:53,100` class-level random `ownerId`/`otherOwnerId` (confirmed);
  `PipelineRunEditorPersistenceSpec.scala:55,144` fixed owner, mid-test grant DELETEs at `:434,:484,:497`
  (confirmed); TerminalOrdering queues `:64-66`, `lazy val observer`/`observerPid` `:135-136`, own `mat` `:52`,
  `afterAll` `:90-94` (confirmed); `PipelineRunServiceSpec` route-testkit avoidance comment `:51-55`, companion
  `object` at `:2700` (confirmed); `AuthoringTelemetrySpec` mixes `HelioRouteTest`/`Eventually`, overrides
  `patienceConfig` `:69`, captures logs via `JsonLogCapture.withCapture` (confirmed). The one global count in
  `PipelineRunServiceSpec` (`countAssertionRows`, `:424-426`) is used only delta-style (`before` ... `shouldBe before`,
  `:503-582`), so it is covered by D3's rule.
- **Longest test body.** Max gap between consecutive test/block starts: 70 lines
  (`PipelineCycleDetectionServiceSpec.scala:480`), next 62 (`PipelineRunServiceSpec.scala:1146`). D4 holds.
- **References (D7 / Context).** `git grep -lw` of all fourteen names, excluding archive and this change: hits match
  the design's list exactly (weights tsv for all; `UpsertSourceConfig.scala`, `PipelineRunPreview.scala:61,126`;
  the named test files; `frontend/.../PipelineDetailPage.insertAtPosition.test.tsx:359`;
  `helio-mcp/src/runPipelineTruncation.test.ts:7,62`; `openspec/specs/pipeline-preview-api/spec.md:53`).
  No `Spec.scala:<line>` pointers exist anywhere, so no line-number pointer goes stale.
- **Guards.** `EmbeddedPostgresStartGuardSpec` exempts by exact path and the specs already go through
  `VerifiedEmbeddedPostgres`, so a support trait calling it is fine; `RlsTestRoleGrantsGuardSpec` excludes by file
  name only its own helper; `RouteTestBaseGuardSpec` keys on `HelioRouteTest.scala`. No allowlist needs new entries.
- **Weights.** All fourteen rows exist in `backend/project/test-suite-weights.tsv`; the file's header already
  documents 4b's `+ max(1.0, measured setup)` refresh, matching D6.
- **Precedent fixes carried.** 4b's three round-1 refutes (DB-row premise, weights formula, oversized body) are
  addressed by D3, D6, D4 respectively.
- **Epic id hygiene.** A grep of every `HEL-` id in the change dir finds only 1926, 1936, 1948, 1972, 1973, 1974.

### Verdict: REFUTE

The design is close and its rules are sound; three things need fixing before execution: an internal contradiction
with direct CI-time consequences, and factual claims that are wrong (one of them inside a "byte-identical"
constraint).

### Change Requests

1. **Resolve the D2 vs D3 contradiction on helper-only extraction, explicitly, per file.**
   D2 says "Helpers used by one class stay in it" (a support file only when two or more new classes use it). D3's
   class-count rule says "use as few classes per original as the 400-line limit allows", and its fallback
   "moving pure helpers out to support objects" is exactly what D2 forbids for a single class. The two readings give
   different class counts. Measured preambles (line of the first `should` block): PipelineRunGuardIntegrationSpec
   219 of 408, AlertRuleServiceSpec 124 of 410, AuthServiceSpec 125 of 441, PipelineScheduleServiceSpec 113 of 441,
   FireTimeRunConfigGateSpec 226 of 456, AlertEvaluationServiceSpec 135 of 494, AutoRunTriggerServiceSpec 142 of 496,
   PipelineRunEditorPersistenceSpec 223 of 528, AuthoringTelemetrySpec 229 of 535. Each of these nine fits in ONE
   class once its setup moves to a support file; read D2 literally, each needs two DB-starting classes, i.e. about
   nine extra EmbeddedPostgres + Flyway starts (4b measured about 5-6 s each) against the 21 s headroom the design
   itself cites for leg 3 (539 s vs 560 s). State which rule governs: either (a) a support trait/object may serve a
   single remaining class when that is what brings the file to <= 400 lines (and say whether that satisfies the
   ticket's "split specs by behaviour group" AC, or why the AC wording requires behaviour-group classes anyway), or
   (b) behaviour-group classes always, with D3's fallback reworded so it no longer contradicts D2. Then give the
   intended class count per original (or a bound) so the CI-time risk is estimated up front, not discovered on the
   first PR CI run.

2. **Correct the test counts and block counts in Context and D1.** The "(N tests, M `cleanDb()` calls)" figures count
   `should` blocks as tests and the `def cleanDb()` line as a call: AlertRuleServiceSpec is 19 tests + 5 blocks
   (not 24 tests) with 19 calls; AuthServiceSpec 32 tests (not 36), 33 calls; PipelineScheduleServiceSpec 27 source
   tests (28 at runtime: the `for (role <- Seq("editor","viewer"))` loop at `:385`), 26 calls; FireTimeRunConfigGateSpec
   10 tests (not 15), 10 calls; AlertEvaluationServiceSpec 34 (not 39), 22 calls; AutoRunTriggerServiceSpec 21 (not
   25), 19 calls; PipelineRunServiceSpec 93 source tests (not 111). D1's "PipelineRunServiceSpec has 21 top-level
   blocks" is 18 (`:448` ... `:2605`). Also correct the sentence "some tests in these files run on whatever the
   previous test left": it is false for AlertRuleServiceSpec, AuthServiceSpec and FireTimeRunConfigGateSpec (every test
   calls `cleanDb()`); list the actual non-cleaning tests (Schedule `:258`; AutoRun `:299`, `:401`; AlertEvaluation
   `:136-200`) so the executor's C4 record starts from correct ground truth.

3. **Quote the known-flake title byte-exactly.** ticket.md and D1 cite `AuthoringTelemetrySpec` "accepts rejected
   and emits a correlated telemetry line". The real title is `accepts 'rejected' and emits a correlated telemetry
   line` (`AuthoringTelemetrySpec.scala:499`), full name `POST /api/authoring/requests/:id/outcome should accepts
   'rejected' and emits a correlated telemetry line`. The design requires byte-identical titles and C11 matches
   flakes on title, so a mis-quoted title in the design means a grep or exact match for the flake finds nothing. Fix
   it in design.md (ticket.md is the ticket's own text; note the discrepancy in design.md rather than editing it, if
   ticket.md is meant to mirror Linear).

### Non-blocking notes

- `PipelineRunServiceSpec`'s class-level preamble is about 400 lines (`:47-447`: stub connector, 10 repo/service
  vars, about 20 seeders, rules and configs). D2's "support trait + support object" must itself split into at least
  two files each <= 400 lines; the Goals line covers this, but naming it in D2 saves the executor a cycle.
- `countAssertionRows()` assertions (`:503-582`) become `before == 0` on a fresh DB; still meaningful (no rows
  written), but the C4 record should state it.
- D6's first-pass split "by test-count share" should use runtime counts (dynamic tests from loops), not source
  `in {` lines.
