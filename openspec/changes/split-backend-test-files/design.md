## Context

Sub-wave 4a (HEL-1972) of HEL-1948. Twelve files over ~400 lines at a6aaa3a54 (re-measure at the start):
`domain/engine/InProcessPipelineEngineSpec` 2,839 (one 2,600-line `"InProcessPipelineEngine" should` block, plus
`"InProcessExecutionBackend"`; it mixes in `HelioRouteTest`, `BeforeAndAfterAll`, `TempDirectorySupport` and starts
EmbeddedPostgres); `PipelineAnalyzeServiceSpec` 1,593 (three blocks: `analyze`, `analyzeNodes`, coverage guard);
`ExpressionEvaluatorSpec` 856 (nine blocks); `SchemaInferenceEngineSpec` 768 (seven blocks); `AnalyzeSchemaWarningsSpec`
569; `InProcessPipelineEngineTreeWalkSpec` 493; `domain/steps/PipelineStepRequiredConfigSpec` 547,
`ConvertFormatStepSpec` 485, `AggregateStepSpec` 414; `domain/connectors/ReadOnlySqlGuardSpec` 434;
`spark/SparkJobSubmitterSpec` 463 (its `"submit" when` block starts EmbeddedPostgres; class-level mutable maps feed
a mock repo); `testsupport/DraftRaceFixture` 406 (not a spec: a fixture used by four `api/routes/pipelines/DraftSave*Spec`).
CI shards backend suites by `backend/project/test-suite-weights.tsv` (LPT, `TestShards.scala`); a suite missing from
the file weighs the median, a stale name is ignored. The 4a suites weigh about 30 s in total (`SparkJobSubmitterSpec`
18.1 s); the others are 1.0-2.4 s each. Precedent: `openspec/changes/archive/2026-11-21-split-claude-client-specs`.

## Goals / Non-Goals

**Goals:** every one of the twelve files, and every file this change creates, at or under 400 lines (aim ~250-350);
the identical multiset of full test names, identical assertions and identical test count, proven by committed
before/after records; the weights file names only suites that exist.

**Non-Goals:** behaviour, flake or production-code changes; files in other packages; `.sql`/`.json` data fixtures.

## Decisions

### D1 Spec split by behaviour group, subjects kept

A spec is split at its top-level `should`/`when` blocks first. A block that is itself over ~350 lines
(`"InProcessPipelineEngine" should`, `"PipelineAnalyzeService.analyze" should`) is split into contiguous runs of tests
that share an op or feature (e.g. per step op, REST/SQL source reads, multi-root/lanes), with the SAME subject string
repeated in each new class, so every ScalaTest full name `<subject> should <title>` is unchanged. Bodies move verbatim:
no assertion, fixture value, timeout or test title changes (C11 flake titles stay byte-identical). Relative order of
tests inside a new class follows the original order. New classes are named `<Original><Group>Spec` in the same package;
the original class name is kept for the largest remaining group (fewer reference changes). Exact boundaries are the
executor's measured call within these rules.

### D2 Shared fixtures move to a support file, never copied

A private helper, value or fake used by two or more of the new classes moves verbatim to one test-only support file in
the same package: an `object` when it is pure, a `trait` when it closes over class state (`ec`, `system`, `mat`, a
`HelioRouteTest` member, a mutable map). Helpers used by one class stay in it. `private` widens only as needed
(`private[engine]` etc.). Duplicating a helper into two files is a defect for the evaluator to flag. Block-scoped
helpers count too. As implemented, `PipelineAnalyzeServiceSpec`'s block-scoped `def nodeStep` and
`val canonicalTypeToRuntimeClass` each ended up used by one class only, so each stays in the one class that uses it.
Support traits import `org.scalatest.*` types (never inline FQNs).

### D3 Lifecycles preserved per class

A class keeps `BeforeAndAfterAll`/EmbeddedPostgres/Spark/`TempDirectorySupport` only if one of its tests uses it, and
then keeps the original setup and teardown verbatim. Every class that builds `engine`/`restEngine`/`typedSystem` keeps
`HelioRouteTest`: `InProcessPipelineEngine` takes its implicit `ExecutionContext` from `RouteTest.executor`, so adding
an `implicit val ec = ExecutionContext.global` (or any other new implicit) to make a split class compile is forbidden.
Class-level mutable state may be split across classes only when no test reads an entry another test wrote (true for
`SparkJobSubmitterSpec`'s `staticPayloads`/`joinRightSources`, keyed by random UUIDs; the executor states this per
case). `SparkJobSubmitterSpec`'s `submit` block stops the JVM-wide `getOrCreate` Spark session, so it stays after
every `submitter`-based test in its class, or goes in its own class. Nested `when`/`should` structure is kept verbatim,
and a dynamically registered test (`foreach { ... => s"..." in ... }`) moves with its whole generating loop and inputs.
Any test that passes only because of an order or shared-state dependency revealed by the split is stopped and raised
as a follow-up triage escalation, not fixed.

### D4 `DraftRaceFixture` keeps its public API

As implemented (the alternative design round 2 accepted): its top-level race value types (`RaceOrder`,
`RaceWriter`, `RaceOutcome`) move to `testsupport/DraftRaceTypes.scala`, in the same package, with no visibility
change, so the four `DraftSave*Spec` consumers change no line. They are in the affected-set run (D5).

### D5 Proof of an unchanged test set (evidence replaces red-first)

This is a pure refactor, so there is no red-first test; the proof is these records, committed as `.txt` under
`evidence/` (raw scratch in the main checkout's `.concertino/scratch/HEL-1948/`, C13):
1. Baseline before any file moves: (a) the affected set (the twelve files' suites plus the four `DraftSave*Spec`) run
   with `testOnly`; (b) the full `sbt testFull` run in exact-partition shards (`HELIO_TEST_SHARD_INDEX`/`COUNT`, a
   count high enough that each shard ends under the 600 s Bash timeout; `nice -n 19`, `-J-Xmx3g`). Record per-suite
   counts, totals, and the sorted list of full test names (the JUnit testcase `name`, i.e. `<subject> [when ..] should
   <title>`, without class name).
   Records must authenticate the run they come from (sbt 2.0.9 can lose a forked group's test events, which also feed
   the JUnit XML listener, MISTAKES.md/HEL-1468; and a suite not rewritten keeps a stale XML):
   - Before EVERY recorded run, move every `backend/target/**/test-reports` directory aside into scratch (or delete
     it), and record that this was done, with the directory listing before the run.
   - For every recorded run (each shard and each affected-set run), capture the full sbt log and cross-check the
     XML-derived test and suite counts against ScalaTest's own summary in that log (`Tests: succeeded N, failed 0,
     ...`, `Suites: completed N, aborted 0`, `Total number of tests run: N`). Any mismatch means re-run, never accept.
   - Each cited log passes MISTAKES.md's own-worktree project-path check (paths in the log are this worktree's).
2. After the split: the same two runs, with the same shard count and the same procedure. The sorted full-name
   multiset diff against the baseline is empty (committed), the totals are equal, and a redistribution table maps
   each old suite to its new suites with counts. Only sums are compared across shards (new suites change membership).
3. Verbatim checks, committed with every remaining difference explained line by line:
   - Per test: for every test title, the body text of the `"<title>" in { ... }` (or `when`/`should` nested) block
     in the new files, normalised for indentation only, equals the original's body for the same full name.
   - Per original file: the sorted multiset of trimmed non-blank lines outside test bodies (helpers, fixtures,
     lifecycle) of the original versus its new files plus the support-file helpers attributed to that original,
     ignoring `package`/`import`/class-header/brace-only lines and `private` widening.
4. "The scalatest-name guard" is not defined in any ticket. Its plausible referents, each shown green:
   - HEL-1896's inline-`org.scalatest.` name rule inside `scripts/check-scala-quality.mjs` (`npm run
     check:scala-quality`, also in the pre-commit hook); the new support traits are where an inline
     `org.scalatest.Suite` self-type would be written, so they must import it.
   - `RouteTestBaseGuardSpec` (rejects a direct `ScalatestRouteTest`/`RouteTest` mixin; relevant to a HelioRouteTest
     support trait), plus the other source-scanning guard specs (`EmbeddedPostgresStartGuardSpec`,
     `RlsTestRoleGrantsGuardSpec`, `OwnerIdGuardSpec`) and `check:test-temp-dir-hygiene`; they run in `testFull` and
     the hook. The evidence names each and its result.
   Separately, the ScalaTest summary/failure guard (`ScalaTestSummaryGuard`, a run-outcome guard) reports no failure.

### D6 Weights file

`test-suite-weights.tsv` removes every replaced suite name and adds each new one. First commit: each original weight
minus 1.0 apportioned by test-count share, plus 1.0 per new suite (per-class EmbeddedPostgres/Spark setup measured
locally and added to the classes that carry it). `ReadOnlySqlGuardSpec` has no row today (median weight), so its new
suites start at 1.0 each. After the PR's first green CI, EVERY row this change touches (new suites and kept-name
originals whose test count shrank) is replaced with that run's JUnit time (+1.0 s) extracted with
`extract-fresh-junit.py`, and a `#` comment line states which rows were updated from which run. The PR records the four backend shard step times from its CI and the effect on HEL-1936
(expected: small; 4a weighs ~30 s of the total).

### D7 Name-pinned references

`git grep -w` each original class/file name across the WHOLE repo (not only the examples: weights file,
`.github/workflows`, `scripts/`, `MISTAKES.md`, `CONTRIBUTING.md`, `docs/`, `openspec/specs`, `backend/src/main`
scaladoc, `frontend/src/utils/aggregate.ts` and `aggregate.test.ts`), excluding `openspec/changes/archive`. A reference that points at a test that moved is updated to
the new file in this change; one that names the original class for a test still in it is left.

## Risks / Trade-offs

- More classes with EmbeddedPostgres/Spark setup add CI time; measured in D5/D6 and kept to the classes that need it.
- HEL-1907 runs concurrently on data-source specs (other packages); a merge-from-main conflict is resolved by
  re-applying the split on top of their change, never by dropping it.
- A split can expose order-dependent tests (D3); those go to follow-up triage.

## Planner Notes

- Self-approved: suite naming `<Original><Group>Spec` and keeping the original name for the largest group.
- Self-approved: initial weights by test-count share, then CI-measured (D6), instead of a full regeneration from three
  runs (regeneration needs three CI runs of the final tree; the changed rows are a small share of the file).
- The branch, PR and commits name HEL-1972 only; the parent epic's id is never written.
