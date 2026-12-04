## Context

Sub-wave 4c (HEL-1974). Fourteen files in `backend/src/test/scala/com/helio/services/{pipelines,proposals,alerts,auth}`
are over ~400 lines (list and counts in `ticket.md`, re-measured identical at the base db252ac8c; nothing else in
those four packages is over 400; `RowCapRunSpec` is 202 lines and out of scope). Every one of them starts its own
EmbeddedPostgres in `beforeAll` and closes it in `afterAll`. Precedents: 4a (HEL-1972,
`openspec/changes/archive/2026-12-03-split-backend-test-files/`) and 4b (HEL-1973,
`openspec/changes/archive/2026-12-03-split-infrastructure-test-files/`, evidence and scripts in the main checkout's
`.concertino/runs/HEL-1973/evidence/` incl. `scratch/`). 4b's design gate refuted round 1 on the DB-state premise, the
weights formula and the feasibility of one oversized test body; this design addresses all three up front (D3, D6, D4).

Shapes that matter for the split (measured at the base; the executor re-verifies each before moving tests):

- **Originals with a `cleanDb()` helper**, called from inside individual tests, NOT from a `beforeEach` (counts are
  source `in {` tests, skeptic round 1 measured): `AlertRuleServiceSpec` (19 tests in 5 blocks, every test calls
  `cleanDb()`), `AuthServiceSpec` (32, every test cleans), `FireTimeRunConfigGateSpec` (10, every test cleans),
  `PipelineScheduleServiceSpec` (27 source tests, 28 at runtime via the `for (role <- Seq("editor","viewer"))` loop at
  `:385`; one test does not clean: `:258`, unknown-id NotFound), `AutoRunTriggerServiceSpec` (21; two do not clean:
  `:299`, `:401`), `AlertEvaluationServiceSpec` (34; twelve do not clean: `:136-200`, pure value/comparator tests).
  Those fifteen named tests are the ones in the cleaning files that run on what an earlier test left; D3 judges each
  test on its own.
- **Originals with no cleaning at all** (the DB accumulates across tests): `PipelineRunServiceSpec` (93 source tests
  in 18 top-level blocks, 2,737 lines; a ~400-line class preamble `:47-447` of stub connector, repo/service vars and
  ~20 seeders; plus a companion `object PipelineRunServiceSpec` with two spy classes at `:2700-2737`; its only global
  count, `countAssertionRows()` `:424-426`, is used delta-style `:503-582`),
  `DashboardAuthoringServiceSpec`, `PipelineCycleDetectionServiceSpec`, `PipelineCreateTransactionalSpec` (class-level
  `ownerId`/`otherOwnerId` random UUIDs shared by every test), `AuthoringTelemetrySpec`, `PipelineRunEditorPersistenceSpec`
  (fixed `owner`/`DefaultOwnerId` shared by every test; it DELETEs grants mid-test), `PipelineRunGuardIntegrationSpec`
  (fresh owner per test by design, scaladoc `:40-45`).
- `PipelineRunServiceTerminalOrderingSpec`: `BeforeAndAfterEach` whose `afterEach` releases held locks; class-level
  `ConcurrentLinkedQueue`s of open connections/buses/locks and `lazy val observer`/`observerPid` connections; its own
  `Materializer`.
- `DashboardAuthoringServiceSpec` and `AuthoringTelemetrySpec` mix in `HelioRouteTest` (+ `TempDirectorySupport`;
  telemetry also `JsonProtocols`, `Eventually` and an overridden `patienceConfig`) and derive a typed system from the
  route-test `system`. `PipelineRunServiceSpec` deliberately avoids the route testkit (comment `:52-55`, ambiguous
  implicits) and owns its own `ActorSystem` and `ec`.
- No test body is long: the largest gap between consecutive test/block starts in any of the fourteen files is ~70
  lines (`PipelineCycleDetectionServiceSpec`). No test body needs restructuring.
- Name-pinned references (`git grep -w`, excluding `openspec/changes/archive`): `test-suite-weights.tsv` for all
  fourteen; scaladoc/comment pointers in `backend/src/main` (`UpsertSourceConfig.scala` -> `PipelineCreateTransactionalSpec`,
  `PipelineRunPreview.scala` -> `PipelineRunServiceSpec`), in other test files (e.g. `AuthServiceSpec`,
  `AlertEvaluationServiceSpec`, `AutoRunTriggerServiceSpec`, `PipelineRunEditorPersistenceSpec`,
  `AuthoringTelemetrySpec`, `PipelineCreateTransactionalSpec`, `PipelineCycleDetectionServiceSpec`,
  `DashboardAuthoringServiceSpec`, `PipelineRunServiceSpec` are named in others), a frontend test, a helio-mcp test,
  and `openspec/specs/pipeline-preview-api/spec.md`.

CI shards backend suites by `backend/project/test-suite-weights.tsv` (LPT, `TestShards.scala`; a suite with no row
gets the median weight). 4b's PR CI: "Compile and test" legs 324 / 428 / 539 / <=531 s against the 560 s acceptance
signal (660 s ci-sbt deadline); leg 3 had 21 s of headroom, so adding per-class EmbeddedPostgres starts here is the
main CI risk.

## Goals / Non-Goals

**Goals:** every one of the fourteen files, and every file this change creates, at or under 400 lines (aim
~250-350); the identical multiset of full test names and of (full name, outcome), identical assertions and identical
test count, proven by committed before/after records; the weights file names only suites that exist, priced with
per-class setup; each class owns its DB lifecycle.

**Non-Goals:** behaviour, flake or production-code changes (comment pointers in main code are updated, D7, no code);
files in other packages; `RowCapRunSpec`; `.sql`/`.json` fixtures.

## Decisions

### D1 Spec split by behaviour group, subjects kept

As 4a/4b D1, with D2's class-count rule deciding how many test classes an original becomes. Where an original needs
more than one test class, split at top-level `should`/`when` blocks first (`PipelineRunServiceSpec` has 18 top-level blocks, e.g.
`:448`, `:609`, `:1255`, `:1693`, `:1963`, `:2270`); a block over ~350 lines (e.g. `:1255-1488`, `:1693-1932`,
`:1963-2212`, `:2270-2604`) is split into contiguous runs of tests that share a feature, with the SAME subject
string repeated in each new class, so every full name `<subject> should <title>` is unchanged. Bodies move verbatim
(no assertion, fixture value, timeout or title change; C11 flake titles byte-identical, including
`AuthoringTelemetrySpec.scala:499`, full name `POST /api/authoring/requests/:id/outcome should accepts 'rejected' and
emits a correlated telemetry line`; the driver brief and `ticket.md` quote it without the quotes around `rejected`,
the source is authoritative). Relative order of tests inside a new class follows
the original. New classes are `<Original><Group>Spec` in the same package; the original class name is kept for one
group (the largest, unless D3 forces otherwise). Exact boundaries are the executor's measured call within these rules.

### D2 Shared lifecycle and fixtures move to a support trait/object, never copied

**Class-count rule (governs over 4b D2's "helpers used by one class stay in it").** Each extra test class costs one
EmbeddedPostgres start plus Flyway to head, and 4b's slowest CI leg had 21 s of headroom (539 of 560 s). So an
original becomes the FEWEST test classes that fit: first move its class preamble (lifecycle, vars, stubs, seeders,
rules, configs) into support files; then, only if the tests themselves still exceed ~400 lines with the class header,
split the tests into behaviour-group classes (D1). A support trait/object may therefore serve a single remaining test
class when that is what brings the file to <= 400 lines. This satisfies the ticket's "split specs by behaviour group"
AC: the support file is the cohesive "setup and fixtures" group and the tests stay grouped as they are; the AC's
purpose (cohesive files under the limit, every name kept) is met with less CI cost, and the PR says so.
Intended class count (preamble = lines before the first `should` block; executor may differ by one with a reason):
`PipelineRunGuardIntegrationSpec` (219/408), `AlertRuleServiceSpec` (124/410), `AuthServiceSpec` (125/441),
`PipelineScheduleServiceSpec` (113/441), `FireTimeRunConfigGateSpec` (226/456), `AlertEvaluationServiceSpec`
(135/494), `AutoRunTriggerServiceSpec` (142/496), `PipelineRunEditorPersistenceSpec` (223/528),
`AuthoringTelemetrySpec` (229/535), `PipelineRunServiceTerminalOrderingSpec` (420/642): one test class each.
`PipelineCreateTransactionalSpec` (114/734), `PipelineCycleDetectionServiceSpec` (129/815),
`DashboardAuthoringServiceSpec` (281/932): two each. `PipelineRunServiceSpec` (448/2,737, ~2,250 test lines): about
seven. Total about 23 test classes for 14 today: about nine extra DB starts (4b measured 1.0-2.2 s `beforeAll` for
head-migrating classes), spread by LPT over four legs. A preamble over ~400 lines (`PipelineRunServiceSpec`,
`PipelineRunServiceTerminalOrderingSpec`) is itself split over two or more support files, each <= 400 lines (e.g. a
lifecycle trait plus a pure fixtures/seeders object).

As 4b D2 otherwise. A helper, value, stub, seed function or lifecycle moved out of a test class goes verbatim to one
support file in the same package: a `trait` (self-typed or extending `BeforeAndAfterAll`,
importing `org.scalatest.*` types, never inline FQNs) when it owns per-class state (`embeddedPostgres`, `db`, `ctx`,
repos, services, `beforeAll`/`afterAll`, `cleanDb`), an `object` when it is pure (URLs, JSON rows, configs, rules).
A helper used only inside one test body's region may stay in its test class when the class still fits. `private` widens only as needed (`protected`/`private[pipelines]` etc.).
Duplicating a helper into two files is a defect. `object PipelineRunServiceSpec`'s spies stay reachable under their
current name or move to a support object referenced from every user (the executor names which). A support trait may
be shared only between classes from the same original.

### D3 DB lifecycle per class, DB-state rule per test

Each new class gets its own fresh EmbeddedPostgres (through its support trait), started in its own `beforeAll` and
closed in its own `afterAll`, with the original setup statements in the original order. No class depends on another
having run; no class shares a database with another (no JVM-wide singletons). Then:

- **DB-row order rule (applies to EVERY original, per test).** A test that does not itself establish the DB state it
  reads (a test with no leading `cleanDb()` in the six cleaning files, and every test in the eight non-cleaning
  files) may read rows, grants or counts an earlier test wrote. Such a test stays in the SAME class as every earlier
  test whose writes it can observe, in the original relative order, unless the executor shows it cannot observe them
  (fresh random ids/owners per test, assertions scoped to ids the test itself created, no global counts). Specific
  watch items: any count or list over a shared owner (`PipelineRunEditorPersistenceSpec`'s fixed owner,
  `PipelineCreateTransactionalSpec`'s class-level `ownerId`/`otherOwnerId`, `PipelineRunServiceSpec`'s `dummyUser`),
  the guard/rate-window and concurrency-cap tables (`pipeline_run_rate_window`, non-terminal `pipeline_runs`), and
  history/telemetry lookups that are "latest" rather than "by id". Note the inverse risk too: moving a test to a fresh
  DB can make a count it asserts SMALLER or a "no row" assertion vacuously true; that counts as dependence.
- For each of the fourteen originals, the executor commits a per-new-class record: which tests now run against a
  fresh DB that previously ran after others, and why none of their assertions depends on earlier rows (cite the
  per-test owner/id or the `cleanDb()` line). Where it cannot show that, the tests stay together.
- `PipelineRunServiceTerminalOrderingSpec`: each new class keeps `BeforeAndAfterEach` with the same `afterEach` lock
  release, its own connection/bus/lock queues, its own `lazy val observer`, and the same `afterAll` drain; these move
  into its support trait, not copied.
- `HelioRouteTest` classes keep `HelioRouteTest` (no new implicit `ExecutionContext`/`Materializer`;
  `RouteTestBaseGuardSpec` forbids a direct `RouteTest` mixin). A support trait for them self-types `HelioRouteTest`
  rather than extending it. If inheriting a member makes an implicit ambiguous (4b hit `RouteTest.materializer` vs an
  inherited implicit `mat`), resolve it without changing which value is used (e.g. make the support member non-implicit
  and re-declare it implicit in the class, or narrow its visibility) and list each such deviation in the evidence.
- `AuthoringTelemetrySpec`'s overridden `patienceConfig` and any log-capture appender setup move with every class that
  needs them, unchanged.
- Class-level mutable state (vars, queues, lazy connections) may be split across classes only when no test reads an
  entry another test wrote; the executor states this per case.
- A test that passes only because of an order or shared-state dependency the split reveals is stopped and raised as
  a follow-up triage escalation, not fixed. Nested `when`/`should` structure is kept verbatim; a dynamically
  registered test moves with its whole loop and inputs.
- **Class count.** Governed by D2's class-count rule (fewest test classes; preamble to support files first).
  Acceptance signal (D6): every backend CI leg's "Compile and test" step <= 560 s; if not, first look for an original
  that ended with more test classes than D2's intended count and merge back down (still <= 400 lines each) before
  anything else.
- **C4 record starting points.** In the cleaning files only Schedule `:258`, AutoRun `:299`/`:401` and AlertEvaluation
  `:136-200` do not clean; every test in the eight non-cleaning files is in scope. `PipelineRunServiceSpec`'s
  `countAssertionRows()` checks are delta-style: on a fresh DB their `before` is 0, still meaningful (no rows written);
  the record states it.

### D4 No restructured test bodies

Every test moves whole. The longest gap between test starts is ~70 lines, so no file needs a 4b-style
`FlywayNonSuperuserMigrationSpec` body split. If the executor finds otherwise (a body that cannot fit in a 400-line
file with its class setup), it moves the body verbatim into `private[<pkg>]` helper objects called in the original
order from the same single test, with 4b D4's concatenation proof; it names the case in the evidence.

### D5 Proof of an unchanged test set (evidence replaces red-first)

This is a pure refactor: there is no red-first test (lane C12 does not apply; the PR says so). The proof is 4b's D5
procedure, unchanged; records committed as `.txt` under this change's `evidence/` (raw scratch in the main checkout's
`.concertino/scratch/HEL-1974/`; 4b's scripts under `.concertino/runs/HEL-1973/evidence/scratch/` may be copied there
and adapted):
1. Baseline before any file moves (on an untouched tree at the base): (a) the affected set (the fourteen suites) with
   `testOnly`, recording per-class wall time (setup-cost input for D6); (b) full `sbt testFull` in exact-partition
   shards (`HELIO_TEST_SHARD_INDEX`/`COUNT`, enough shards that each ends well under the 600 s Bash timeout; 4b used 8;
   `nice -n 19`, `-J-Xmx3g`). Record per-suite counts, totals, the sorted multiset of full test names and the multiset
   of (full name, outcome: succeeded / failed / canceled / ignored).
   Authentication of each run: move every `backend/target/**/test-reports` aside before EVERY recorded run (recorded
   with the listing); cross-check XML suite/test counts against ScalaTest's own summary in the captured log (canceled
   tests accounted for), re-run on mismatch; each log passes MISTAKES.md's own-worktree project-path check. A known
   flake (lane C11) failing in a run is recorded and re-run, never fixed.
2. After the split: the same two runs, same shard count, same procedure. The sorted full-name multiset diff against
   the baseline is empty (committed), totals equal, the (name, outcome) multiset diff is empty (or every difference is
   a recorded known flake re-run green), and a redistribution table maps each old suite to its new suites with counts.
3. Verbatim checks, every remaining difference explained line by line: per test (body by full name, indentation-
   normalised) and per original file (multiset of trimmed non-blank non-test lines vs new files plus attributed
   support-file lines, ignoring package/import/class-header/brace-only lines and visibility widening).
4. Guards green, each named with its result: `npm run check:scala-quality` (inline-`org.scalatest.` rule), the
   scalatest-name guard, `RouteTestBaseGuardSpec`, `EmbeddedPostgresStartGuardSpec`, `RlsTestRoleGrantsGuardSpec`,
   `OwnerIdGuardSpec`, `check:test-temp-dir-hygiene`, the `ScalaTestSummaryGuard`, and the pre-commit hook.
5. Final gate also compares the CI JUnit artifacts (full test names) of a base-commit CI run and the PR's CI run,
   counting only reports each run produced (suite `timestamp` within the run; 4b found artifact zips also hold
   restored stale reports).

### D6 Weights file

`test-suite-weights.tsv`: remove every replaced suite name, add each new one. First pass: the original weight split
by runtime test-count share (JUnit testcases, so loop-generated tests count), plus the locally measured per-class setup cost for every new class. JUnit `time` excludes
`beforeAll`/`afterAll` (`backend/project/gen-test-suite-weights.py:7`), so after the PR's first green CI EVERY row
this change touches is replaced with that run's fresh JUnit time + max(1.0 s, measured per-class setup), where the
setup cost is the locally measured `beforeAll` time of that class (recorded in the evidence), using 4b's extraction
method, with a `#` comment naming the run and the formula. The PR records the four backend legs' "Compile and test"
step times (4b: 324-539 s), checks each is <= 560 s (D3's acceptance signal), and notes the effect on HEL-1936.
CI runs only on `pull_request`, so the PR is opened as a draft before the final gate to get that run (said in the PR);
if a push creates no run, close and reopen the PR once.

### D7 Name-pinned references

`git grep -w` each original class/file name across the WHOLE repo (weights file, `.github/workflows`, `scripts/`,
`MISTAKES.md`, `CONTRIBUTING.md`, `docs/`, `openspec/specs`, `backend/src/main` and `backend/src/test` scaladoc and
comments, `frontend/`, `helio-mcp/`), excluding `openspec/changes/archive`. A pointer to a test that moved is updated to
its new class in this change; one naming the original class for a test still in it is left. Comment-only edits in
main code, frontend and helio-mcp change no behaviour. An `openspec/specs` line edit is a pointer fix, not a
requirement change (no delta). Never edit a Flyway migration file (checksummed). The hit list and action per hit is
committed as evidence.

## Risks / Trade-offs

- More classes each starting EmbeddedPostgres add CI time on legs already near the 560 s signal (4b leg 3: 539 s):
  measured (D5/D6), mitigated by few classes per original and accurate weights; if a leg exceeds 560 s, D3's class-count
  rule applies first.
- The frontend wave 3c lane may change files near ours; a merge-from-main conflict in `test-suite-weights.tsv` is
  resolved by re-applying this change's rows on top, never by dropping theirs.
- A split can expose order-dependent tests (D3); those go to follow-up triage.

## Planner Notes

- Self-approved: `<Original><Group>Spec` naming; original name kept for one group.
- Self-approved: no test body restructure (D4), with a named fallback.
- Self-approved: weights by test-count share then CI-measured plus setup (as 4b's corrected D6).
- The branch, PR and commits name HEL-1974 only; the parent cleanup epic's id is never written.
