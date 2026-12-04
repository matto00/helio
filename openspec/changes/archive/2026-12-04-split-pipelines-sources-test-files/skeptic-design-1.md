## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 1dcda84e72c55c7dcbc7a61da67f11cf2c89e8e2 (the base; the change dir is untracked planning only).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/split-pipelines-sources-test-files/HEL-1977`.

### What I verified (with evidence)

- **Over-400 set and totals.** `git ls-files 'backend/src/test/**.scala' | xargs wc -l` filtered to >400 returns
  exactly the eight files, at 424 / 442 / 705 / 731 / 1261 / 2159 / 2163 / 2870 (sum 10,755). No other tracked Scala
  file under `backend/src/test` is over 400. The ticket and design claims hold. (Non-Scala `.sql`/`.json` fixtures are
  over 400. They are out of scope, both by the AC's "Scala file" wording and by the proposal's non-goals.)
- **Shape table.** Preamble = the line before the first top-level block. I measured it with
  `grep -nE '^  "..." (should|when) \{'`: Root 146 (first block at 147), Acl 160 (161), AnalyzeProposal 180 (181),
  Analyze 126 (127), Run 255 (256), Output 210 (211), Step 258 (259), DataSource 405 (406). All match.
  - Top-level block counts are 2 / 11 / 2 / 3 / 1 / 28 / 2 / 31 (the design says "~30" for DataSource).
  - Large blocks: AnalyzeProposal 181-684 (504 lines), Analyze 127-616 (490), Run 256-1261 (~1005),
    Step 259-1982 (1724). All match.
  - Test counts (`" in {`) are 15 / 25 / 19 / 28 / 54 / 107 / 93 / 152, matching the design. No `ignore` tests.
- **Cleaning helpers and their reach.**
  - `cleanAll()` (AnalyzeProposal:84) deletes from pipeline_steps, pipelines and data_sources.
  - `cleanPipelines()` (Analyze:77) deletes from pipeline_steps and pipelines.
  - `cleanSteps()` (Step:71) deletes from pipeline_steps only.
  - `cleanDb()` (DataSource:173) runs `TRUNCATE data_sources RESTART IDENTITY CASCADE`.
  - Call counts excluding the def are 16 / 26 / 82 / 126, matching the design.
  - Root, Acl, Run and Output contain no DELETE FROM, TRUNCATE or clean helper. The case-insensitive "clean" hits in
    Run and Output are `updateRunTerminal` calls and a `"clean-out"` output name. The "four never clean" claim holds.
- **Name-pinned references** (`git grep -lw <name>`, excluding `openspec/changes/archive`):
  - Main code: `PipelineRunLatestRoutes.scala` and `PipelineRunPreview.scala`.
  - Docs and scripts: `openspec/specs/pipeline-preview-api/spec.md`, `notes/comment-corpus-analysis.md`
    (a PipelineAcl line reference) and `scripts/check-node-root-encoding.mjs`.
  - Tests: about 18 distinct other test files.
  - Nothing in `frontend/`, `e2e/`, `helio-mcp/` or `.github/`. No path-string reference to
    `routes/(pipelines|sources)/*Spec`.
  - The design's list is accurate.
- **check-node-root-encoding.mjs does NOT read a spec file by path.** Its `TARGET_FILES` (lines 48-53) are four
  main-code persistence files (`OutputRepository`, `NodeSnapshotRepository`, `NodeSnapshotFilterSql`,
  `BinaryRefRepository`). The `PipelineRunRoutesSpec` hit is only the comment on line 79. An edit there is
  comment-only and optional (D7's "pointer to a moved test" rule applies).
- **Weights rows** exist for all eight originals (`test-suite-weights.tsv` lines 193, 195, 197, 198, 215, 221, 228,
  266; DataSourceRoutesSpec 41.355 s). D6's remove-and-add plan is applicable.
- **Oversized bodies (D4).** The largest gap between consecutive test/block starts per file is ≤ 104 lines. No single
  test body comes close to 400, so D4's "none expected" holds.
- **The DB-row order rule is executable for the non-cleaning originals.** I spot-checked PipelineRunRoutesSpec's
  single 1005-line block:
  - Each test builds its own `PipelineRunCache` and seeds fresh `UUID.randomUUID()` sources and pipelines.
  - "runs/latest" and `listByPipeline` reads are scoped to the test's own `pid`.
  - The "unknown pipeline" test is a literal `nonexistent` id.
  - `dummyUser` is a fixed id, but I found no owner-wide list or count read in that file.

  Contiguous splits under the same subject are therefore plausible, with per-test justification. OutputRoutesSpec's
  `GET /outputs` (owner-scoped, `offset/limit`) uses a shared `owner`, so earlier tests' outputs are visible. The
  design already names this list read as a watch item, and C9 escalation covers a dependent run that would not fit.
  The rule is stated per test, defines "cannot observe" concretely, treats the inverse case (fresh DB makes a count
  smaller or vacuous) as dependence, and requires a committed per-class record plus escalation instead of a unilateral
  choice. I judge it sound.
- **AC coverage.**

  | AC | Covered by |
  |---|---|
  | Re-measure and record line counts | tasks 1.1, 3.4, 4.3 |
  | Split by behaviour group, names and counts kept | D1, D5, tasks 3.1/3.2 |
  | Weights and shard timings | D6, tasks 2.10, 4.1, 4.2 |
  | Shared fixtures in helpers; quality and name guards | D2, task 3.5 |
  | Every file ≤ 400 lines | task 3.4 |
  | Conditional close of the parent | D8, `over-400-final.txt` |

  No AC is uncovered and I found no scope drift. There are no placeholders or TBDs. Exact group boundaries are left to
  the executor, but under stated rules with a recorded acceptance signal, which is acceptable for a mechanical split.
- **Precedents exist.** The 4e archive (design, evidence templates) and
  `.concertino/runs/HEL-1976/evidence/scratch/` are both present.
- **Epic id.** The parent epic's id does not appear in ticket.md, proposal.md, design.md or tasks.md.

### Verdict: CONFIRM

### Non-blocking notes
- The shape table does not state `cleanAll()`'s reach (it also deletes `data_sources`). AnalyzeProposal also has the
  global `dataSourceCount()`/`pipelineCount()` helpers, which read whole-table counts. Any test using them without a
  leading `cleanAll()` must stay with its predecessors. Add both as explicit D3 watch items in the executor's record.
- D7 can now record as settled that `check-node-root-encoding.mjs` reads no spec file (TARGET_FILES are main-code
  only). Its line-79 mention is a comment.
- PipelineStepRoutesSpec: `cleanSteps()` leaves pipelines and data_sources in place. Tests that seed with a fresh
  `seedPipeline()` UUID are independent. Any test that reads pipelines or sources by a non-random id, or as a list, is
  not.
- The Risks section's "(C9)" refers to tasks.md's C9 (escalation), not the lane-constraints C9 (session link). This
  is only a wording ambiguity.
