## Context

Sub-wave 4f (HEL-1977), the last wave-4 sub-wave. Eight files under `backend/src/test/scala/com/helio/api/routes/`
(`pipelines/*` and `sources/DataSourceRoutesSpec`) are over ~400 lines (list in `ticket.md`, re-measured identical at
the base 1dcda84e7). They are the ONLY tracked Scala files under `backend/src/test` over 400 at the base, so this PR
can close the wave-4 parent (HEL-1948) if every result ends at or under 400. Precedents: 4d (HEL-1975, PR #1361,
`openspec/changes/archive/2026-12-04-split-patchsets-workspace-test-files/`) and 4e (HEL-1976, PR #1365,
`openspec/changes/archive/2026-12-04-split-api-routes-test-files/`, whose `design.md` D1-D8 this design reuses almost
verbatim, and whose `evidence/split-method.txt`, `verbatim-check.txt`, `ci-weights-refresh.txt` and per-class
`per-class-setup-times.txt` are the templates). Their scripts are in the main checkout's
`.concertino/runs/HEL-1976/evidence/scratch/` (e.g. `verbatim.py`) and may be copied to
`.concertino/scratch/HEL-1977/` and adapted. Earlier gates refuted, in order: the DB-state premise, the weights
formula, the feasibility of an oversized test body, weights priced from STALE CI reports, stale PR-body numbers, and
(4e auditor STALE) a merge-from-main that changed the weights file after the reviews. This design addresses all six up
front (D3, D6, D4, D6, D8, D9).

Shapes measured at the base by the orchestrator (preamble = lines before the first top-level `should`/`when` block;
"cleans" = calls of the class's own DB-cleaning helper; all eight start their own EmbeddedPostgres and mix in
`HelioRouteTest` with `JsonProtocols` and `BeforeAndAfterAll`; the executor re-verifies each before moving tests):

| File | lines | preamble | cleaning helper | clean calls | tests (approx) | top-level blocks |
|---|---|---|---|---|---|---|
| PipelineRootRoutesSpec | 424 | 146 | none | 0 | 15 | 2 |
| PipelineAclSpec | 442 | 160 | none | 0 | 25 | 11 |
| PipelineAnalyzeProposalRoutesSpec | 705 | 180 | `cleanAll()` | 16 | 19 | 2 (first ~504 lines) |
| PipelineAnalyzeRoutesSpec | 731 | 126 | `cleanPipelines()` (DELETE pipeline_steps, pipelines) | 26 | 28 | 3 (first ~490 lines) |
| PipelineRunRoutesSpec | 1,261 | 255 | none | 0 | 54 | 1 (~1,005 lines) |
| OutputRoutesSpec | 2,159 | 210 | none | 0 | 107 | 28 |
| PipelineStepRoutesSpec | 2,163 | 258 | `cleanSteps()` (DELETE pipeline_steps only) | 82 | 93 | 2 (first ~1,724 lines) |
| DataSourceRoutesSpec | 2,870 | 405 | `cleanDb()` (TRUNCATE data_sources CASCADE) | 126 | 152 | ~30 |

Notable: four originals never clean (every test there falls under the D3 rule); `PipelineStepRoutesSpec`'s
`cleanSteps()` deletes only `pipeline_steps`, so pipelines and sources written by earlier tests survive it;
`DataSourceRoutesSpec`'s preamble alone is ~405 lines (so it is split over two or more support files);
`PipelineRunRoutesSpec` and `PipelineStepRoutesSpec` each have one top-level block far over 400 lines that must be
split into contiguous runs under the SAME subject string. OutputRoutesSpec's at-base content includes HEL-1951's
chartOptions edits; HEL-1951's new `OutputChartOptionsStoredRowsSpec`/`OutputChartOptionsWriteSurfacesSpec` are already
under 400 and are not touched.

CI shards backend suites by `backend/project/test-suite-weights.tsv` (LPT, `TestShards.scala`; a suite with no row
gets the median weight). 4e's final head: backend "Compile and test" legs 503 / 456 / 350 / 486 s (slowest ~57 s under
the 560 s signal, 660 s ci-sbt deadline). This wave adds per-class EmbeddedPostgres starts (roughly 20-25), so CI time
is the main risk and is measured (D6).

Sibling lane HEL-1961 (parked, branch `bug/bound-default-rest-read-heap/HEL-1961`, checked at 83556e0d2) touches
`pipelines/DraftPreviewHeapSpec.scala`, `domain/connectors/DefaultRead*`, `services/pipelines/DefaultReadRunLimitsSpec`,
`services/sources/RowCapReadPathsSpec`, `testsupport/PagingRunHarness.scala` and the weights file; none of the eight
files. The only expected conflict is `test-suite-weights.tsv`, resolved by keeping both sides' rows.

## Goals / Non-Goals

**Goals:** every one of the eight files, and every file this change creates, at or under 400 lines (aim ~250-350);
the identical multiset of full test names and of (full name, outcome), identical assertions and identical test count,
proven by committed before/after records; the weights file names only suites that exist, priced with per-class setup
from the PR head's own CI run; each class owns its DB lifecycle; a committed whole-tree measurement at the final head
that decides whether the PR closes HEL-1948.

**Non-Goals:** behaviour, flake or production-code changes (comment pointers in main code are updated, D7, no code);
files in other packages; shared `testsupport`/`testkit` helpers beyond a pointer comment; `.sql`/`.json` fixtures;
Flyway migrations; hand re-partitioning of CI shards; any Linear issue other than HEL-1977 (HEL-1948 is closed only by
the PR's "Closes" keyword, never by hand).

## Decisions

### D1 Spec split by behaviour group, subjects kept

As 4e D1. Split at top-level `should`/`when` blocks first; a block over ~350 lines (`PipelineRunRoutesSpec`'s
`"PipelineRun routes (composed)"`, `PipelineStepRoutesSpec`'s `"PipelineStepRoutes"`, the first blocks of the two
analyze specs, and any large `DataSourceRoutesSpec` block) is split into contiguous runs of tests that share a feature,
with the SAME subject string repeated in each new class, so every full name `<subject> should <title>` is unchanged.
Bodies move verbatim (no assertion, fixture value, timeout or title change; C11 flake titles byte-identical). Relative
order of tests inside a new class follows the original. New classes are `<Original><Group>Spec` in the same package;
the original class name is kept for one group (the largest, unless D3 forces otherwise). Exact boundaries are the
executor's measured call within these rules, recorded with line ranges.

### D2 Shared lifecycle and fixtures move to support traits/objects, never copied

**Class-count rule (as 4c/4d/4e D2).** Each extra DB-backed test class costs one EmbeddedPostgres start plus Flyway to
head. An original becomes the FEWEST test classes that fit: first move its class preamble (lifecycle, vars, stubs,
seeders, route builders, assertion helpers) into support files; then, only if the tests still exceed ~400 lines with
the class header, split the tests into behaviour-group classes. A support trait may serve a single remaining test
class when that is what brings the file to <= 400 lines; the PR says so.

Intended class count (the executor may differ by one per original with a stated reason): one test class each
(preamble to support) for `PipelineRootRoutesSpec` and `PipelineAclSpec`; two each for
`PipelineAnalyzeProposalRoutesSpec` and `PipelineAnalyzeRoutesSpec`; about three or four for `PipelineRunRoutesSpec`;
about six for `OutputRoutesSpec` and for `PipelineStepRoutesSpec`; about eight for `DataSourceRoutesSpec` (preamble
over two support files). Roughly 20-25 extra DB starts in total; measured per class (D5/D6).

A helper, value, stub, seed function or lifecycle moved out of a test class goes verbatim to one support file in the
same package: a `trait` when it owns per-class state, an `object` when it is pure (importing `org.scalatest.*` types,
never inline FQNs). A helper used only inside one class may stay there when the class still fits. `private` widens only
as needed (`protected`/`private[<pkg>]`). Duplicating a helper into two files is a defect. A support trait may be
shared only between classes from the same original. A preamble over ~400 lines is itself split over two or more
support files (layered traits).

### D3 DB lifecycle per class, DB-state rule per test

Each new DB-backed class gets its own fresh EmbeddedPostgres (through its support trait), started in its own
`beforeAll` and closed in its own `afterAll`, with the original setup statements in the original order. No class
depends on another having run; no JVM-wide shared database. Then:

- **DB-row order rule (EVERY original, per test).** A test that does not itself establish the DB state it reads (in
  the cleaning originals, a test with no leading clean, or a test reading a table its clean does not reach; in the
  four non-cleaning originals, every test) may read rows, grants, runs, snapshots or counts an earlier test wrote. Such
  a test stays in the SAME class as every earlier test whose writes it can observe, in the original relative order,
  unless the executor shows it cannot observe them (fresh random ids/owners per test, assertions scoped to ids the
  test itself created, no global counts or "list all"/"latest" reads, an unknown-id 404 no earlier write can turn into
  a hit). Watch items: `GET /pipelines`, `GET /outputs` (lean paginated list), `GET /api/data-sources` and
  `/references` list reads and any pagination/total count; run-history and "latest run" reads in
  `PipelineRunRoutesSpec`; `cleanSteps()` leaving pipelines/sources in `PipelineStepRoutesSpec`; `cleanDb()`'s
  CASCADE reach in `DataSourceRoutesSpec` (dataset rows, schema, references reach it; unrelated tables may not); the
  `NodeSnapshotRepository`/`safe_numeric` blocks in `OutputRoutesSpec` that hit the DB directly;
  `PipelineAnalyzeProposalRoutesSpec`'s `cleanAll()` (deletes pipeline_steps, pipelines AND data_sources) and its
  whole-table `dataSourceCount()`/`pipelineCount()` helpers (a test using them without a leading `cleanAll()` stays
  with its predecessors); `PipelineStepRoutesSpec` tests that read pipelines/sources by a non-random id or as a list;
  `OutputRoutesSpec`'s shared `owner` behind `GET /outputs`. (Design gate round 1 confirmed
  `scripts/check-node-root-encoding.mjs` reads no spec file: its line-79 mention is a comment.) Inverse risk: on a
  fresh DB a count can get SMALLER or a "no row" assertion vacuously true; that counts as dependence.
- For each original, the executor commits a per-new-class record: which tests now run against a fresh DB that
  previously ran after others, what DB state the first tests of each new class now see, and why none of their
  assertions depends on earlier rows (cite the per-test owner/id or the clean line). Where it cannot show that, the
  tests stay together. If keeping a dependent run together would force one class over ~400 lines, the executor raises
  an ESCALATION; it never picks a side between the DB rule and the line limit.
- `HelioRouteTest` classes keep `HelioRouteTest` (no new implicit `ExecutionContext`/`Materializer`;
  `RouteTestBaseGuardSpec` forbids a direct `RouteTest` mixin). If an inherited member makes an implicit ambiguous (4b,
  4d and 4e hit `RouteTest.materializer` vs an inherited implicit), resolve it without changing which value is used;
  the confirmed 4d/4e resolution is a support trait that EXTENDS `HelioRouteTest` instead of self-typing it. Each such
  deviation is named in the evidence and the PR.
- `TempDirectorySupport`, `JsonProtocols`, `Eventually` and any overridden `patienceConfig`, log capture or stubbed
  service moves with every class that needs it, unchanged.
- Class-level mutable state (vars, captured-call buffers, stub counters) may be split across classes only when no test
  reads an entry another test wrote; stated per case.
- A test that passes only because of an order or shared-state dependency the split reveals is stopped and raised as a
  follow-up triage escalation, not fixed. Nested structure is kept verbatim; a dynamically registered test moves with
  its whole loop and inputs.
- **Acceptance signal (D6):** every backend CI leg's "Compile and test" step <= 560 s. If a leg exceeds it, the PR
  states the numbers and the orchestrator raises it at the final gate; first check whether any original ended with
  more DB-backed classes than D2 intends (still <= 400 lines each) and merge those down. Shards are never
  re-partitioned by hand (HEL-1936 owns the re-measure).

### D4 Oversized test bodies

Every test moves whole. Before splitting, the executor measures the largest single test body (and largest contiguous
block sharing a nested `when`) in each original and records it. A body that cannot fit in a 400-line file with its
class header moves verbatim into `private[<pkg>]` helper objects called in the original order from the same single
test, with a concatenation proof in the evidence; the executor names each case. None is expected.

### D5 Proof of an unchanged test set (evidence replaces red-first)

This is a pure refactor: there is no red-first test (lane C12 does not apply; this evidence replaces it, and the PR
says so). The proof is 4e's D5 procedure, unchanged; records committed as `.txt` under this change's `evidence/` (raw
scratch in the main checkout's `.concertino/scratch/HEL-1977/`):
1. Baseline before any file moves (untouched tree at the base): (a) the affected set (the eight suites) with
   `testOnly`, recording per-class wall time and `beforeAll` setup time (D6 input); (b) full `sbt testFull` in
   exact-partition shards (`HELIO_TEST_SHARD_INDEX`/`COUNT`, enough shards that each ends well under the 600 s Bash
   timeout; 4e used 8; `nice -n 19`, `-J-Xmx3g`). Record per-suite counts, totals, the sorted multiset of full test
   names and the multiset of (full name, outcome: succeeded / failed / canceled / ignored). Authentication of each run:
   move every `backend/target/**/test-reports` aside before EVERY recorded run (recorded); cross-check XML counts
   against ScalaTest's own summary in the captured log, re-run on mismatch; each log passes MISTAKES.md's own-worktree
   project-path check. A known flake failing is recorded and re-run, never fixed.
2. After the split: the same two runs, same shard count, same procedure. Sorted full-name multiset diff empty
   (committed), totals equal, (name, outcome) diff empty (or every difference a recorded known flake re-run green), and
   a redistribution table mapping each old suite to its new suites with counts.
3. Verbatim checks, every remaining difference explained: per test (body by full name, indentation-normalised) and per
   original file (multiset of trimmed non-blank non-test lines vs new files plus attributed support-file lines,
   ignoring package/import/class-header/brace-only lines and visibility widening). If the executor generates split
   files with scripts reading base blobs (`git show`), it names that in the evidence and the PR, and the evaluator
   re-proves the output verbatim independently.
4. Guards green, each named with its result: `npm run check:scala-quality`, the scalatest-name guard,
   `RouteTestBaseGuardSpec`, `EmbeddedPostgresStartGuardSpec`, `RlsTestRoleGrantsGuardSpec`, `OwnerIdGuardSpec`,
   `check:test-temp-dir-hygiene`, the `ScalaTestSummaryGuard`, and the pre-commit hook.
5. The final gate also compares the CI JUnit artifacts (full test names) of a base-tree CI run and the PR's CI run,
   counting only reports each run produced (per shard artifact, suite `timestamp` inside that attempt's own job
   window).

### D6 Weights file

`test-suite-weights.tsv`: remove every replaced suite name, add each new one. First pass: the original weight split by
runtime test-count share plus the locally measured per-class setup for every new class. JUnit `time` excludes
`beforeAll`/`afterAll`, so after the PR's CI is green on the head that will be reviewed, EVERY row this change touches
is replaced with THAT run's fresh JUnit time + max(1.0 s, measured per-class setup), with a `#` comment naming the run
and the formula (appended like the 4a-4e comments). Freshness is judged per shard artifact against that attempt's own
job start/end, each suite must have exactly one fresh report (checked and recorded), and the committed
`evidence/ci-weights-refresh.txt` lists, per row, the JUnit value, its report timestamp, shard/attempt and the setup
term. The evaluator recomputes every row independently from the same run's artifacts BEFORE the final gate. A weights
refresh push itself triggers a new CI run; the final head's run is the one whose leg times are reported (D8), and the
rows stay priced from the run they name.

CI runs only on `pull_request`, so the PR is opened as a draft before the final gate (said in the PR); if a push
creates no run, close and reopen the PR once. The PR records the four backend legs' "Compile and test" step times
against the 660 s deadline and the 560 s signal, and notes the effect on HEL-1936.

### D7 Name-pinned references

`git grep -w` each original class/file name across the WHOLE repo (weights file, `.github/workflows`, `scripts/`,
`MISTAKES.md`, `CONTRIBUTING.md`, `docs/`, `notes/`, `openspec/specs`, `backend/src/main` and `backend/src/test`
scaladoc and comments, `frontend/`, `e2e/`, `helio-mcp/`, tests that read a file by name), excluding
`openspec/changes/archive`. Known hits at the base include main-code scaladoc in
`api/routes/pipelines/PipelineRunLatestRoutes.scala` and `services/pipelines/PipelineRunPreview.scala`,
`scripts/check-node-root-encoding.mjs` (check whether it READS a spec file by path: if so, the path it reads must
still exist and contain what it scans for, and that is not a comment-only edit), `notes/comment-corpus-analysis.md`,
`openspec/specs/pipeline-preview-api/spec.md`, and comments in about twenty other specs. A pointer to a test that
moved is updated to its new class; one naming the original class for a test still in it is left. Historical notes
(`notes/`) describing the past are left unless they name a path a tool reads. Comment-only edits outside the eight
files change no behaviour and must not grow any file past 400 lines. An `openspec/specs` line edit is a pointer fix,
not a requirement change (no delta). Never edit a Flyway migration file (checksummed). The hit list, the action per
hit, and every file touched outside `backend/src/test` are committed as evidence and listed in the PR.

### D8 PR body and evidence are re-derived from the final head

Every number in the PR body (before/after line counts, the number of files with pointer edits, the head CI run id and
the four leg times, the JUnit suite/test counts) and every committed evidence file that states head-dependent facts
(line counts, weights refresh, the whole-tree over-400 measurement) is re-derived from the FINAL head after the last
commit, not carried from an earlier cycle. The final gate checks them against that head.

**Closing the wave-4 parent.** At the final head, `git ls-files 'backend/src/test/**.scala' | xargs wc -l` filtered to
> 400 is committed as `evidence/over-400-final.txt`. Empty: the PR body says "Closes HEL-1977" and "Closes HEL-1948".
Not empty: "Part of HEL-1948", the remaining files listed, and HEL-1948 is not closed. The parent cleanup epic's id is
never written anywhere.

### D9 Merge from main before the final reviews (4e auditor STALE)

Before the evaluator's final weights recompute and before the final-gate skeptic, the branch merges `origin/main`
(keeping both sides' weights rows; a `test-suite-weights.tsv` conflict is resolved by union, never by dropping a row);
right before Delivery the orchestrator checks again, and if main moved and touched a file the reviews depend on
(weights file, any of the new files' packages), only the role(s) the auditor will need are re-run against the new
head.

## Risks / Trade-offs

- About 20-25 extra DB-backed classes add CI time on legs that ran 350-503 s in 4e: measured (D5/D6), mitigated by the
  fewest-classes rule and accurate weights; a leg over 560 s is reported and raised at the final gate (D3).
- Four originals never clean: the D3 record is the main correctness risk; a run that cannot be split under the line
  limit is escalated (C9), not forced.
- HEL-1961 adds weights rows; a conflict is resolved by keeping both sides' rows (D9).
- A split can expose order-dependent tests (D3); those go to follow-up triage.
- `RowCapReadPathsSpec` "extract its head of rows inside the permit ..." is a known race (fix folded into HEL-1961);
  its failure on this PR's CI is a known flake under lane C11 (one rerun). `RowCapRunSpec`'s permit test is NOT a
  flake any more (HEL-1971); a failure there is a finding.

## Planner Notes

- Self-approved: `<Original><Group>Spec` naming; original name kept for one group.
- Self-approved: D2 fewest-classes rule, as 4c/4d/4e.
- Self-approved: D8 conditional close of HEL-1948 via the PR body keyword only (driver brief).
- HEL-1948's "fold in any open split ticket" AC: out of this lane's authority (change no Linear issue other than
  HEL-1977 by hand); any such ticket noticed is reported in the PR, not closed.
- The branch, PR and commits name HEL-1977 (and HEL-1948 only in the PR body's close line); the parent cleanup epic's
  id is never written.
