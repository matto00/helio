## Context

Sub-wave 4d (HEL-1975). Sixteen files in `backend/src/test/scala/com/helio/services/{patchsets,workspace,assistant,sources}`
are over ~400 lines (list and counts in `ticket.md`, re-measured identical at the base 7856c18dc; nothing else in
those four packages is over 400). HEL-1907 (f9c6c10da), which edited the source specs, is an ancestor of the base.
Precedents: 4b (HEL-1973, PR #1357, `openspec/changes/archive/2026-12-03-split-infrastructure-test-files/`) and 4c
(HEL-1974, PR #1360, `openspec/changes/archive/2026-12-03-split-services-test-files/`, evidence there and scripts in
the main checkout's `.concertino/runs/HEL-1974/evidence/scratch/`). Their gates refuted, in order: the DB-state
premise, the weights formula, the feasibility of an oversized test body (4b design), weights priced from STALE CI
reports (4c final round 1) and stale PR-body numbers (4c final round 2). This design addresses all five up front
(D3, D6, D4, D6, D8).

Shapes measured at the base (preamble = lines before the first `should`/`when` block; the executor re-verifies each
before moving tests):

| File | lines | preamble | DB | notes |
|---|---|---|---|---|
| sources/ConnectorCompletionServiceSpec | 409 | 101 | own EmbeddedPostgres | no cleaning |
| patchsets/PatchSetUndoInlineDatasetLaterWorkSpec | 411 | 197 | via `testsupport.AssistantStandingsFixture` | |
| patchsets/PatchSetPreviewWriteParitySpec | 413 | 360 | own, HelioRouteTest | 4 tests, preamble-heavy |
| workspace/WorkspaceSearchServiceSpec | 414 | 204 | own, HelioRouteTest | no cleaning |
| workspace/WorkspaceContextServiceComputeColumnStatsSpec | 438 | 34 | none (pure) | |
| patchsets/RefinementServiceSpec | 444 | 218 | own, HelioRouteTest | |
| workspace/WorkspaceContextServiceApplyBudgetSpec | 447 | 110 | none (pure) | |
| patchsets/PatchSetUndoDatasetLaterWorkSpec | 455 | 162 | via `AssistantStandingsFixture` | |
| sources/FormAndConversationObjectDrainSpec | 464 | 134 | own + TempDirectorySupport | no cleaning |
| workspace/WorkspaceTeardownServiceSpec | 567 | 309 | own, HelioRouteTest | |
| sources/SourceServiceSpec | 626 | 134 | own, HelioRouteTest | `cleanDb()` (TRUNCATE data_sources) |
| patchsets/PatchSetPreviewServiceSpec | 750 | 270 | own, HelioRouteTest | one top-level block |
| assistant/AssistantToolExecutorSpec | 772 | 160 | none found by grep (executor confirms) | |
| sources/DataSourceServiceSpec | 1,104 | 183 | own, HelioRouteTest | `cleanDb()` (TRUNCATE data_sources), 19 blocks |
| workspace/WorkspaceContextServiceSpec | 1,249 | 296 | own, HelioRouteTest | no cleaning, 20 blocks |
| patchsets/PatchSetApplyServiceSpec | 1,346 | 217 | own, HelioRouteTest, JsonProtocols, TempDirectorySupport | one top-level block, 50 tests |

CI shards backend suites by `backend/project/test-suite-weights.tsv` (LPT, `TestShards.scala`; a suite with no row
gets the median weight). 4c's final PR CI (refreshed weights): "Compile and test" legs 307 / 509 / 440 / 492 s
against the 560 s acceptance signal (660 s ci-sbt deadline). Leg 2 had 51 s of headroom, so per-class
EmbeddedPostgres starts are again the main CI risk.

Sibling lane HEL-1961 (branch `bug/bound-default-rest-read-heap/HEL-1961`, checked at 83556e0d2) touches
`services/sources/RowCapReadPathsSpec.scala` (114 lines there, not in this group), `testsupport/PagingRunHarness.scala`
and adds weights rows; it touches none of the sixteen files. The only expected conflict is `test-suite-weights.tsv`,
resolved by keeping both sides' rows.

## Goals / Non-Goals

**Goals:** every one of the sixteen files, and every file this change creates, at or under 400 lines (aim
~250-350); the identical multiset of full test names and of (full name, outcome), identical assertions and identical
test count, proven by committed before/after records; the weights file names only suites that exist, priced with
per-class setup from the PR head's own CI run; each class owns its DB lifecycle.

**Non-Goals:** behaviour, flake or production-code changes (comment pointers in main code are updated, D7, no code);
files in other packages; editing `testsupport/AssistantStandingsFixture` beyond a pointer comment; `.sql`/`.json`
fixtures; any Linear issue other than HEL-1975.

## Decisions

### D1 Spec split by behaviour group, subjects kept

As 4c D1. Where an original needs more than one test class, split at top-level `should`/`when` blocks first; a block
over ~350 lines (notably the single top-level blocks of `PatchSetApplyServiceSpec` and `PatchSetPreviewServiceSpec`)
is split into contiguous runs of tests that share a feature, with the SAME subject string repeated in each new class,
so every full name `<subject> should <title>` is unchanged. Bodies move verbatim (no assertion, fixture value,
timeout or title change; C11 flake titles byte-identical). Relative order of tests inside a new class follows the
original. New classes are `<Original><Group>Spec` in the same package; the original class name is kept for one group
(the largest, unless D3 forces otherwise). Exact boundaries are the executor's measured call within these rules.

### D2 Shared lifecycle and fixtures move to a support trait/object, never copied

**Class-count rule (as 4c D2).** Each extra DB-backed test class costs one EmbeddedPostgres start plus Flyway to
head. So a DB-backed original becomes the FEWEST test classes that fit: first move its class preamble (lifecycle,
vars, stubs, seeders, configs) into support files; then, only if the tests still exceed ~400 lines with the class
header, split the tests into behaviour-group classes. A support trait/object may serve a single remaining test class
when that is what brings the file to <= 400 lines; this meets the AC's "split by behaviour group" (the support file is
the cohesive "setup and fixtures" group), and the PR says so. Pure (no-DB) originals
(`WorkspaceContextServiceComputeColumnStatsSpec`, `WorkspaceContextServiceApplyBudgetSpec`, and
`AssistantToolExecutorSpec` if the executor confirms it starts no database) carry no per-class DB cost and split by
behaviour group freely.

Intended class count (executor may differ by one with a stated reason): one test class each (preamble or fixtures to
support) for `ConnectorCompletionServiceSpec`, `PatchSetUndoInlineDatasetLaterWorkSpec`, `PatchSetPreviewWriteParitySpec`
(preamble 360: support trait carries it), `WorkspaceSearchServiceSpec`, `RefinementServiceSpec`,
`PatchSetUndoDatasetLaterWorkSpec`, `FormAndConversationObjectDrainSpec`, `WorkspaceTeardownServiceSpec`; two each for
`SourceServiceSpec`, `PatchSetPreviewServiceSpec`; about three for `DataSourceServiceSpec`, about three or four for
`WorkspaceContextServiceSpec` and `PatchSetApplyServiceSpec`; pure files as their groups need (two each for the
two workspace pure files, two or three for `AssistantToolExecutorSpec`). Roughly eight to ten extra DB starts in total.
A preamble over ~400 lines is itself split over two or more support files.

A helper, value, stub, seed function or lifecycle moved out of a test class goes verbatim to one support file in the
same package: a `trait` (self-typed or extending `BeforeAndAfterAll`, importing `org.scalatest.*` types, never inline
FQNs) when it owns per-class state, an `object` when it is pure. A helper used only inside one class may stay there
when the class still fits. `private` widens only as needed (`protected`/`private[<pkg>]`). Duplicating a helper into
two files is a defect. A support trait may be shared only between classes from the same original. The two
`AssistantStandingsFixture` originals keep extending that fixture; their own extra helpers go to a per-original
support trait that self-types or extends it, never into the shared fixture.

### D3 DB lifecycle per class, DB-state rule per test

Each new DB-backed class gets its own fresh EmbeddedPostgres (through its support trait or
`AssistantStandingsFixture`), started in its own `beforeAll` and closed in its own `afterAll`, with the original
setup statements in the original order. No class depends on another having run; no JVM-wide shared database. Then:

- **DB-row order rule (applies to EVERY DB-backed original, per test).** A test that does not itself establish the DB
  state it reads (in `SourceServiceSpec`/`DataSourceServiceSpec`, a test with no leading `cleanDb()`; in every other
  DB-backed original, every test) may read rows, grants or counts an earlier test wrote. Such a test stays in the SAME
  class as every earlier test whose writes it can observe, in the original relative order, unless the executor shows
  it cannot observe them (fresh random ids/owners per test, assertions scoped to ids the test itself created, no
  global counts or "list all"/"latest" reads). Watch items: list/search results over a shared owner or workspace
  (`WorkspaceSearchServiceSpec`, `WorkspaceContextServiceSpec`), teardown/drain counts
  (`WorkspaceTeardownServiceSpec`, `FormAndConversationObjectDrainSpec`, object-deletion queues), patch-set apply/undo
  sequences that read what an earlier apply wrote, and data_sources listings in the two source specs (a `cleanDb()`
  TRUNCATEs only `data_sources` CASCADE: a test that cleans may still read other tables earlier tests wrote). Inverse
  risk: on a fresh DB a count can get SMALLER or a "no row" assertion vacuously true; that counts as dependence.
- For each DB-backed original, the executor commits a per-new-class record: which tests now run against a fresh DB
  that previously ran after others, and why none of their assertions depends on earlier rows (cite the per-test
  owner/id or the `cleanDb()` line). Where it cannot show that, the tests stay together.
- `HelioRouteTest` classes keep `HelioRouteTest` (no new implicit `ExecutionContext`/`Materializer`;
  `RouteTestBaseGuardSpec` forbids a direct `RouteTest` mixin). A support trait for them self-types `HelioRouteTest`
  rather than extending it. If inheriting a member makes an implicit ambiguous (4b hit `RouteTest.materializer` vs an
  inherited implicit `mat`), resolve it without changing which value is used (e.g. non-implicit support member
  re-declared implicit in the class, or narrowed visibility) and list each such deviation in the evidence.
- `TempDirectorySupport`, `JsonProtocols` and any overridden `patienceConfig` or log-capture setup move with every
  class that needs them, unchanged.
- Class-level mutable state may be split across classes only when no test reads an entry another test wrote; the
  executor states this per case.
- A test that passes only because of an order or shared-state dependency the split reveals is stopped and raised as
  a follow-up triage escalation, not fixed. Nested `when`/`should` structure is kept verbatim; a dynamically registered
  test moves with its whole loop and inputs.
- **Acceptance signal (D6):** every backend CI leg's "Compile and test" step <= 560 s; if not, first merge back down
  any original that ended with more DB-backed test classes than D2 intends (still <= 400 lines each).

### D4 Oversized test bodies

Every test moves whole. Before splitting, the executor measures the largest single test body (and largest contiguous
block of tests sharing a nested `when`) in each original and records it. A body that cannot fit in a 400-line file with
its class header moves verbatim into `private[<pkg>]` helper objects called in the original order from the same
single test (4b D4), with a concatenation proof in the evidence; the executor names each case. None is expected.

### D5 Proof of an unchanged test set (evidence replaces red-first)

This is a pure refactor: there is no red-first test (lane C12 does not apply; the PR says so). The proof is 4c's D5
procedure, unchanged; records committed as `.txt` under this change's `evidence/` (raw scratch in the main checkout's
`.concertino/scratch/HEL-1975/`; 4c's scripts under `.concertino/runs/HEL-1974/evidence/scratch/` may be copied there
and adapted):
1. Baseline before any file moves (untouched tree at the base): (a) the affected set (the sixteen suites) with
   `testOnly`, recording per-class wall time and `beforeAll` setup time (D6 input); (b) full `sbt testFull` in
   exact-partition shards (`HELIO_TEST_SHARD_INDEX`/`COUNT`, enough shards that each ends well under the 600 s Bash
   timeout; 4c used 8; `nice -n 19`, `-J-Xmx3g`). Record per-suite counts, totals, the sorted multiset of full test
   names and the multiset of (full name, outcome: succeeded / failed / canceled / ignored). Authentication of each run:
   move every `backend/target/**/test-reports` aside before EVERY recorded run (recorded); cross-check XML counts
   against ScalaTest's own summary in the captured log, re-run on mismatch; each log passes MISTAKES.md's own-worktree
   project-path check. A known flake failing is recorded and re-run, never fixed.
2. After the split: the same two runs, same shard count, same procedure. Sorted full-name multiset diff empty
   (committed), totals equal, (name, outcome) diff empty (or every difference a recorded known flake re-run green),
   and a redistribution table mapping each old suite to its new suites with counts.
3. Verbatim checks, every remaining difference explained: per test (body by full name, indentation-normalised) and
   per original file (multiset of trimmed non-blank non-test lines vs new files plus attributed support-file lines,
   ignoring package/import/class-header/brace-only lines and visibility widening). If the executor generates split
   files with scripts reading base blobs (`git show`), it names that in the evidence and the PR, and the evaluator
   re-proves the output verbatim independently.
4. Guards green, each named with its result: `npm run check:scala-quality`, the scalatest-name guard,
   `RouteTestBaseGuardSpec`, `EmbeddedPostgresStartGuardSpec`, `RlsTestRoleGrantsGuardSpec`, `OwnerIdGuardSpec`,
   `check:test-temp-dir-hygiene`, the `ScalaTestSummaryGuard`, and the pre-commit hook.
5. Final gate also compares the CI JUnit artifacts (full test names) of a base-tree CI run and the PR's CI run,
   counting only reports each run produced (per shard artifact, suite `timestamp` inside that attempt's own job
   window; a same-day filter is not enough).

### D6 Weights file

`test-suite-weights.tsv`: remove every replaced suite name, add each new one. First pass: the original weight split
by runtime test-count share plus the locally measured per-class setup for every new class. JUnit `time` excludes
`beforeAll`/`afterAll`, so after the PR's CI is green on the head that will be reviewed, EVERY row this change touches
is replaced with THAT run's fresh JUnit time + max(1.0 s, measured per-class setup), with a `#` comment naming the run
and the formula. Freshness is judged per shard artifact against that attempt's own job start/end (4c's stale-report
defect), each suite must have exactly one fresh report (checked and recorded), and the committed
`evidence/ci-weights-refresh.txt` lists, per row, the JUnit value, its report timestamp, shard/attempt and the setup
term. The evaluator recomputes every row independently from the same run's artifacts before PASS. A weights refresh
push itself triggers a new CI run; the final head's run is the one whose leg times are reported (D8), and the rows
stay priced from the run they name.

CI runs only on `pull_request`, so the PR is opened as a draft before the final gate (said in the PR); if a push
creates no run, close and reopen the PR once. The PR records the four backend legs' "Compile and test" step times,
checks each is <= 560 s, and notes the effect on HEL-1936.

### D7 Name-pinned references

`git grep -w` each original class/file name across the WHOLE repo (weights file, `.github/workflows`, `scripts/`,
`MISTAKES.md`, `CONTRIBUTING.md`, `docs/`, `openspec/specs`, `backend/src/main` and `backend/src/test` scaladoc and
comments, `frontend/`, `helio-mcp/`, tests that read a file by name), excluding `openspec/changes/archive`. A pointer
to a test that moved is updated to its new class; one naming the original class for a test still in it is left.
Comment-only edits outside the four packages change no behaviour and must not grow any file past 400 lines. An
`openspec/specs` line edit is a pointer fix, not a requirement change (no delta). Never edit a Flyway migration file
(checksummed). The hit list, the action per hit, and every file touched outside `backend/src/test` are committed as
evidence and listed in the PR.

### D8 PR body and evidence are re-derived from the final head

Every number in the PR body (before/after line counts, the number of files with pointer edits, the head CI run id and
the four leg times, the JUnit suite/test counts) and every committed evidence file that states head-dependent facts
(line counts, weights refresh) is re-derived from the FINAL head after the last commit, not carried from an earlier
cycle. The final gate checks them against that head.

## Risks / Trade-offs

- More DB-backed classes add CI time on legs with ~50 s headroom: measured (D5/D6), mitigated by few classes per
  original and accurate weights; if a leg exceeds 560 s, D3's merge-down rule applies first.
- HEL-1961 adds weights rows and touches `PagingRunHarness`; a `test-suite-weights.tsv` merge conflict is resolved by
  keeping both sides' rows; neither lane touches the other's spec files.
- A split can expose order-dependent tests (D3); those go to follow-up triage.
- `RowCapReadPathsSpec` "extract its head of rows inside the permit ..." is a known leg-0 race (fix folded into
  HEL-1961); its failure on this PR's CI is a known flake under lane C11 (one rerun), not a finding.

## Planner Notes

- Self-approved: `<Original><Group>Spec` naming; original name kept for one group.
- Self-approved: D2 fewest-classes rule (preamble to support first), as 4c.
- Self-approved: weights by test-count share, then refreshed from the final-head-adjacent PR CI run plus setup.
- HEL-1948's "fold in any open split ticket" AC: out of this lane's authority (driver: change no Linear issue other
  than HEL-1975); any such ticket noticed is reported in the PR, not closed.
- The branch, PR and commits name HEL-1975 only; the parent cleanup epic's id is never written.
