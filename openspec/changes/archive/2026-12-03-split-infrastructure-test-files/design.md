## Context

Sub-wave 4b (HEL-1973). Thirteen files in `backend/src/test/scala/com/helio/infrastructure/persistence/` are over
~400 lines (list and counts in `ticket.md`, re-measured identical at the base 0af9138a6). Every one of them starts its
own EmbeddedPostgres via `VerifiedEmbeddedPostgres.start`. Shapes that matter for the split:

- Per-class `beforeAll`/`afterAll` DB lifecycle with `cleanDb()` between tests: `RlsOwnerTablesSpec` (privileged +
  `helio_app_test` app pool, `TempDirectorySupport`), `RlsSharingAwareTablesSpec`, `RlsPrivilegedDmlSpec`,
  `DataSourceRepositorySpec`, `AlertEventRepositorySpec`.
- Per-class `beforeAll`/`afterAll` DB lifecycle with NO cleaning between tests (the DB accumulates rows across tests;
  `PipelineRunRepositorySpec.scala:577-587` says so and relies on rows from earlier tests): `ConnectorRepositorySpec`
  (also a per-class master-key `testEnv` and its own `typedSystem`), `PipelineRunRepositorySpec`,
  `PipelineStepRepositorySpliceSpec`.
- `HelioRouteTest` + `BeforeAndAfterAll` + `TempDirectorySupport`, non-superuser migration role:
  `V100ZeroRootGuardNonSuperuserSpec`, `DataSourceReferenceGuardNonSuperuserSpec`.
- Migration-at-a-version specs: `V94OutputsMigrationSpec` (a ~170-line `beforeAll`, `:128-297`: migrate to V93 as the
  `postgres` superuser, load the scrubbed pg_dump fixture, capture pre-migration state, migrate to V118, then set up
  roles and pools). Its tests are NOT read-only: the RLS block (`:958-1068`) inserts `hel904-rls-output-1` (`:961`)
  that later tests (`:982`, `:1052`) read, drops and re-creates RLS policies (`:984`/`:991`, `:1018`/`:1025`) and
  inserts grants (`:1042`/`:1059`); `:577-629` mutates the real 20-step pipeline.
  `V98PipelineRootsMigrationSpec` (`BeforeAndAfterEach`, migrate to V97 per test; tests at `:226`, `:338`, `:377`
  start their own extra EmbeddedPostgres inline).
- `FlywayNonSuperuserMigrationSpec`: ONE test whose body is ~405 lines (`:92-497`) (its own inline EmbeddedPostgres, migrate to V93,
  pg_dump seed, migrate to V118 then latest, RLS assertions). It cannot be split by moving whole tests.

CI shards backend suites by `backend/project/test-suite-weights.tsv` (LPT, `TestShards.scala`). Sub-wave 4a
(HEL-1972, 7b35f39db) is the confirmed precedent: `openspec/changes/archive/2026-12-03-split-backend-test-files/` and
its evidence in the main checkout's `.concertino/runs/HEL-1948/evidence/` (scratch scripts `run.sh`, `analyze.py`,
`verbatim.py`, `weights.py`, `redistrib.py`). Note: 4a's only new testsupport file is `testsupport/DraftRaceTypes.scala`
(race value types), which nothing here needs; 4a's other shared helpers are package-local support files in `domain`.
So "reuse 4a's helpers" means reuse its method and scripts; reuse an existing `testsupport`/`testkit` helper only
where one already matches exactly (e.g. `VerifiedEmbeddedPostgres`, `TempDirectorySupport`, `HelioRouteTest`).

## Goals / Non-Goals

**Goals:** every one of the thirteen files, and every file this change creates, at or under 400 lines (aim
~250-350); the identical multiset of full test names, identical assertions and identical test count, proven by
committed before/after records; the weights file names only suites that exist; each class owns its DB lifecycle.

**Non-Goals:** behaviour, flake or production-code changes; files in other packages; `.sql`/`.json` fixtures.

## Decisions

### D1 Spec split by behaviour group, subjects kept

As 4a D1. Split at top-level `should`/`when` blocks first; a block over ~350 lines (e.g. `"DataSourceRepository"
should`, `"PipelineRunRepository" should`, `"RLS on dataset_rows" should`) is split into contiguous runs of tests that
share a feature, with the SAME subject string repeated in each new class, so every full name `<subject> should
<title>` is unchanged. Bodies move verbatim (no assertion, fixture value, timeout or title change; C11 flake titles
byte-identical). Relative order of tests inside a new class follows the original. New classes are
`<Original><Group>Spec` in the same package; the original class name is kept for the largest remaining group.
Exact boundaries are the executor's measured call within these rules.

### D2 Shared lifecycle and fixtures move to a support trait/object, never copied

A helper, value, seed function or lifecycle used by two or more new classes from the same original moves verbatim to
one support file in the same package: a `trait` (self-typed or extending `BeforeAndAfterAll`, importing
`org.scalatest.*` types, never inline FQNs) when it owns per-class state (`embeddedPostgres`, `db`, repos,
`beforeAll`/`afterAll`/`cleanDb`), an `object` when it is pure (constants, SQL strings, id literals). Helpers used by
one class stay in it. `private` widens only as needed (`protected`/`private[persistence]`). Duplicating a helper into
two files is a defect. Where two different originals already share an identical lifecycle, a single shared trait is
allowed only if both originals' setup is byte-identical; otherwise keep one support trait per original.

### D3 DB lifecycle per class, no order dependence

Each new class gets its own fresh EmbeddedPostgres (through its support trait), started in its own `beforeAll` and
closed in its own `afterAll`, with the original setup statements in the original order (roles, grants, Flyway
location/target, app/privileged pools, seed). No class may depend on another class having run, and no class may
share a database with another class (no JVM-wide singletons). Specifically:
- **DB-row order rule.** In every original that does not clean the DB between tests (`ConnectorRepositorySpec`,
  `PipelineRunRepositorySpec`, `PipelineStepRepositorySpliceSpec`, `V94OutputsMigrationSpec`,
  `V100ZeroRootGuardNonSuperuserSpec`, `DataSourceReferenceGuardNonSuperuserSpec`), a test that reads DB
  rows or DB state (rows, policies, grants, mutated pipelines) another test wrote stays in the SAME class as that
  writer, in the original relative order. Known cases: `V94OutputsMigrationSpec`'s RLS block (`:958-1068`, ~112 lines)
  stays whole in one class; the `:577-629` pipeline-mutating tests stay together and after any test of that class that
  reads the pipeline before mutation; `V100ZeroRootGuardNonSuperuserSpec`'s "post-mutation sanity" test (`:403`) stays
  in the same class as, and after, tests 3.7 and 3.7a (`:362`, `:387`). For each of these six originals the executor records, per new class, which
  tests now run against a fresh DB and why none of their assertions depends on rows an earlier test of the original
  wrote (e.g. any count over `systemUser`'s runs in `PipelineRunRepositorySpec`); where it cannot show that, the
  tests stay in one class. This record is committed with the evidence.
- `V94OutputsMigrationSpec`: the whole `beforeAll` (V93 as superuser, pg_dump load, pre-migration capture, V118, roles
  and pools) moves into a `V94OutputsMigrationFixture` trait that every split class mixes in, so each class re-runs it
  on its own DB. Use as few V94 classes as the 400-line limit allows. Acceptance signal (D6): every backend CI leg's
  "Compile and test" step <= 560 s; if not, reduce the number of DB-starting classes (still <= 400 lines each) before
  anything else.
- `V98PipelineRootsMigrationSpec`: keep `BeforeAndAfterEach` per class; inline extra EmbeddedPostgres instances move
  with their tests.
- `HelioRouteTest` classes keep `HelioRouteTest` (no new implicit `ExecutionContext`; `RouteTestBaseGuardSpec`
  forbids a direct `RouteTest` mixin). A support trait for them self-types `HelioRouteTest` rather than extending it.
- Every class that sets up the `helio_app_test` role keeps the grants `RlsTestRoleGrantsGuardSpec` checks for.
- Class-level mutable state may be split across classes only when no test reads an entry another test wrote; the
  executor states this per case. A test that passes only because of an order or shared-state dependency the split
  reveals is stopped and raised as a follow-up triage escalation, not fixed.
Nested `when`/`should` structure is kept verbatim; a dynamically registered test moves with its whole loop and inputs.

### D4 `FlywayNonSuperuserMigrationSpec`: the one restructured test body

Its single test stays a single test with the same full name, in the same class. Its ~405-line body (`:92-497`) is cut
at its existing `// ──` section comments (`:96`, `:118`, `:129`, `:277`) into named helper methods (e.g. role setup,
migrate-to-V93, pg_dump seed, migrate-to-V118 then latest, RLS assertions), each holding a contiguous run of the
original statements verbatim, in order. The helpers live in `private[persistence]` support objects in the same
package, spread over as many files as needed so that EVERY file, the spec included, is <= 400 lines (some sections may
stay in the spec). Values passed between sections (e.g. the five `var`s at `:206-210` assigned in the seed section and
read after the migration) become parameters/return values; no new logic, no reordering, and the same `try/finally`
closes the same EmbeddedPostgres. The test body becomes the ordered calls. Proof: the concatenation of the helper
bodies, normalised for indentation and the added parameter/return plumbing, equals the original body; every remaining
difference is listed and explained in the verbatim record. The class scaladoc (`:9-76`, including its rule against
reordering or simplifying the V98 comparison) stays on the spec class, with an added pointer to the helper that now
holds the pipeline-count comparison; the comments inside moved sections move with them.

### D5 Proof of an unchanged test set (evidence replaces red-first)

This is a pure refactor: there is no red-first test (C12). The proof is 4a's D5 procedure, unchanged, with records
committed as `.txt` under this change's `evidence/` (raw scratch in the main checkout's `.concertino/scratch/HEL-1973/`,
C13; 4a's scripts under `.concertino/runs/HEL-1948/evidence/scratch/` may be copied there and adapted):
1. Baseline before any file moves (on an untouched tree at the base): (a) the affected set (the thirteen suites)
   with `testOnly`; (b) full `sbt testFull` in exact-partition shards (`HELIO_TEST_SHARD_INDEX`/`COUNT`, enough shards
   that each ends under the 600 s Bash timeout; 4a used 8, max 249 s; `nice -n 19`, `-J-Xmx3g`). Record per-suite
   counts, totals and the sorted multiset of full test names (JUnit testcase `name`, without class name).
   Authentication of each run, as 4a: move every `backend/target/**/test-reports` aside before EVERY recorded run
   (recorded with the listing); cross-check XML suite/test counts against ScalaTest's own summary in the captured log
   (canceled tests accounted for), re-run on mismatch; each log passes MISTAKES.md's own-worktree project-path check.
2. After the split: the same two runs, same shard count, same procedure. The sorted full-name multiset diff against
   the baseline is empty (committed), totals equal, and a redistribution table maps each old suite to its new suites
   with counts. The same comparison is also made on the multiset of (full name, outcome: succeeded / canceled /
   ignored), so a moved test that now cancels or is ignored is caught.
3. Verbatim checks, every remaining difference explained line by line: per test (body by full name, indentation-
   normalised) and per original file (multiset of trimmed non-blank non-test lines vs new files plus attributed
   support-file lines, ignoring package/import/class-header/brace-only lines and visibility widening). D4's test is
   checked by its own rule.
4. Guards green, each named with its result: `npm run check:scala-quality` (HEL-1896 inline-`org.scalatest.` rule),
   `RouteTestBaseGuardSpec`, `EmbeddedPostgresStartGuardSpec`, `RlsTestRoleGrantsGuardSpec`, `OwnerIdGuardSpec`,
   `check:test-temp-dir-hygiene`, the `ScalaTestSummaryGuard`, and the pre-commit hook.
5. Final gate also compares the CI JUnit artifacts (full test names) of a base-commit CI run and the PR's CI run.

### D6 Weights file

`test-suite-weights.tsv`: remove every replaced suite name, add each new one. First pass: the original weight split
by test-count share, plus the locally measured per-class setup cost (EmbeddedPostgres start, Flyway, pg_dump load)
for every class that carries it. JUnit `time` excludes `beforeAll`/`afterAll` (`backend/project/gen-test-suite-weights.py:7`),
so after the PR's first green CI, EVERY row this change touches is replaced with that run's JUnit time + max(1.0,
measured per-class setup), where the setup cost is the locally measured `beforeAll` time of that class (recorded in
the evidence), using 4a's extraction script, with a `#` comment naming the run and the formula. The PR records the
four backend legs' "Compile and test" step times (4a baseline 396-487 s), checks each is <= 560 s (D3's acceptance
signal), and notes the effect on HEL-1936 (added per-class setup time is the expected cost).

### D7 Name-pinned references

`git grep -w` each original class/file name across the WHOLE repo (weights file, `.github/workflows`, `scripts/`,
`MISTAKES.md`, `CONTRIBUTING.md`, `docs/`, `openspec/specs`, `backend/src/main` and `backend/src/test` scaladoc and
comments such as `FlywayNonSuperuserMigrationSpec`'s pointer to `V94OutputsMigrationSpec`), excluding
`openspec/changes/archive`. A reference to a test that moved is updated to its new file in this change; one naming
the original class for a test still in it is left. The list of hits and actions is committed as evidence.

## Risks / Trade-offs

- More classes each starting EmbeddedPostgres, and V94 classes each reloading the pg_dump fixture, add CI time:
  measured (D5/D6), mitigated by keeping V94 classes few and the weights accurate.
- Other lanes (frontend wave 3c) may change `test-suite-weights.tsv`; a merge-from-main conflict is resolved by
  re-applying this change's rows on top, never by dropping theirs.
- A split can expose order-dependent tests (D3); those go to follow-up triage.

## Planner Notes

- Self-approved: `<Original><Group>Spec` naming; original name kept for the largest group.
- Self-approved: D4 restructures exactly one test body (no other way to bring that file under the limit without
  changing its test name or count); its proof rule is stated.
- Self-approved: weights by test-count share then CI-measured (as 4a).
- Open split tickets for these files: none known to the planner (no tool to search Linear here); the executor reports
  any `git grep`/doc pointer to one, and any found is listed in an escalation for the driver, never closed by us.
- The branch, PR and commits name HEL-1973 only; the parent cleanup epic's id is never written.
