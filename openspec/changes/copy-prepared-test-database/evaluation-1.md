## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: `b0dd211563ea68a5155d492ee5d131b385da9182` against the live-resolved base `6c2a8d73f`. No full suite was run by me.

### Evidence I relied on

- **Reused runs:** the 12 `full-shard-*` records of `624178985`. `gate-run.sh check` said REUSE for shard 3 (run from `backend/`), and
  all 24 log hashes match their records. The logs add up to 16531 succeeded, 0 failed, 26 cancelled. I repeated the
  per-class count diff: only the 15 new testkit tests differ.
- **Own spot check and probe:** a throwaway worktree at HEAD, since removed. One run of `PreparedClusterSpec`,
  `PreparedClusterIsolationSpec` and a probe spec with 17 further planted differences: 9 passed, exit 0. Log:
  `/home/matt/Development/helio/.concertino/scratch/HEL-2301/eval-probe.txt`.
- **Own joins:** census table against `EmptyClusterList` and against every file that calls `start(`; setup, test time and load of
  the discarded timing runs (`/home/matt/Development/helio/.concertino/scratch/HEL-2301/eval-an.py`).
- `check:scala-quality`, `check:openspec` and `check:no-credential-leak`: no failure reported for this change.

### Phase 1: Spec Review — PASS

- **Saving measured:** yes, honestly stated. See point 4 below.
- **A leak between two classes fails a test:** yes. `red-isolation.txt` shows all six marks found when a folder is shared.
- **`CONTRIBUTING.md`:** says how it works and replaces the 110 figure. See note 2 for the new number.
- **C1 to C5 honoured:** test code, `CONTRIBUTING.md` and the change folder only; no test removed; every testkit file is under 400 lines.

Issues: none blocking.

### Phase 2: Code Review — PASS

**1. Can a class pass without testing what it claims?** I found no such class.
- Joined independently, all 117 non-eligible servers sit in a listed file, and every one of the 845 eligible servers made
  exactly one call, `postgres@postgres:166`. The only file with both verdicts is `V98PipelineRootsGuardSpec`, which is listed as mixed.
- The only listed files without a non-eligible record are the four env-gated ones that were read, and the equality spec.
- The 65 distinct `SELECT` shapes seen before a first migration change nothing a later migration depends on.
- Cancelled classes: all 22 checked. None contains `target(`. The six that start a database in a normal run each have an
  eligible record. The verdicts are right, but `census-method.md` describes them wrongly (note 1).
- Guard: red on an unlisted file, a stale entry, a mixed file, a staged migration on a copy and a locale setting.
  `CONTRIBUTING.md` says it cannot see every case, which is accurate.

**2. Is the comparison complete enough for row-level security, and does it go red?** Yes.
- Of my 17 plants, 14 were reported in the right section: policy `USING`, policy roles, RLS disabled, a column grant, a
  schema grant, default privileges, role membership, `CONNECT` on the database, `row_security` for the server and for the database,
  a role password, a table owner, `SECURITY DEFINER` removed, and `EXECUTE` granted on a function.
- One of the other three (`ALTER DEFAULT PRIVILEGES` without a schema) changes nothing, so there was nothing to report.
- The last two are privileges on `pg_catalog` objects, which the dump leaves out. No migration grants or revokes any there.
- `red-equality.txt` shows the main equality case itself failing when the prepared cluster differs.

**3. Old, half-written or unclean folder; leaks.** No path found.
- Nothing is looked up on disk. The folder is published only after the migrate and `requireCleanShutdown`. Offset 16 of
  `pg_control` is the state field. Removing that check turns two tests red.
- A failure during the copy leaves no `epg-lock`, so `cleanUpFailedStart` deletes the folder.
- After my run, which left one copy unclosed on purpose, both that copy and the prepared folder were gone.

**4. Measurement claims.** Honest.
- The first set (net 1.3 s, 0.5%) is reported in bold next to the second set (net 34.9 s, 13.5%), with the load difference as the reason.
- I recomputed the discarded runs that can be parsed. Setup is roughly halved in every one, and they do not contradict the
  result: leaving them out hides nothing unfavourable. The CI saving is stated as not measured.

**5. Test cost.** The four new specs take about 12.1 s in total (6.6, 3.8, 1.3 and 0.4 s) against about 35 s saved in one
shard. Each case covers a separate fault named in the driver brief.

**6. Opt-out edits.** All 74 changed lines outside `testkit/` are exactly `start(` to `startEmpty(`, compared by script.

### Phase 3: UI Review — N/A

Test code and one document only.

### Overall: PASS

### Needed at the base update (not a fault in this change, but the branch cannot merge without it)

`origin/main` is now `c0708b141`. A trial merge gives 13 conflicts:

- **12 listed files are deleted on main.** Accept the deletions and drop their `EmptyClusterList` entries:
  `DatasetRowsReaderBehaviorPreservingSpec`, `PipelineOnlyPanelBindingMigrationSpec`, `SoftenAppearancePresetsMigrationSpec`,
  `SqlSourcesTlsModeGrandfatherMigrationSpec`, `V96...`, `V98PipelineRootsGuardSpec`, `V98PipelineRootsMigrationSupport`,
  `V106...`, `V114...`, `V117...`, `V118...`, `V148...`. The guard fails on any entry that is left behind.
- **`V119MigrationHarness`:** keep `startEmpty`. Main's side of the conflict says `start`.
- **Three new files start a database with no census record:** `SnowflakeSourceRoutesSpec`, `SnowflakeSourceServiceSpec` and
  `BilledReadsFixture`. I read them: each migrates in full as `postgres` straight after the start, so they may use the copy. Add
  them to the "classified by reading" table.
- **V175 is new on main**, so the full suite has to run once on the merged code.

### Non-blocking Suggestions

1. `evidence/census-method.md`, "Cancelled classes": "The others do not start a database" is false for six classes:
   `AlertRuleRepositorySpec`, `DatasetWriteSubmitLatencySpec`, `NodeSnapshotOverwriteRowsWithSpec`,
   `OutputHistoryPayloadPublicRoutesSpec`, `SameHashPreviewRoutesSpec` and `WorkspaceContextServiceConnectorsAndBudgetSpec`.
   Say that they have an eligible census record. Fix this with the base update.
2. `CONTRIBUTING.md`: "393 backend test files" counts `EmbeddedPostgresStartGuard.scala`, where the call is only in a comment, and is
   about ten too high once main is merged. Write a rounded number ("about 380") after the base update.
3. Three folders from the red run of 23:59 are still in `/tmp` (about 84 MB): `epg3011842077490164424`,
   `epg10340986074493352631` and `epg16942404367973830896`. All three are named in `red-build-migrate-and-delete.txt`, where the planted fault
   turned deletion off. The executor should delete exactly these three.
4. `evidence/trial-micro.txt` is 650 KB of raw log; the medians in `trial-analysis.txt` may be enough.
5. From reading, not tested: a SIGTERM during the 1 to 2 s build leaves the prepared folder behind, because its delete hook is
   registered only after the build. The design's risk list names only SIGKILL.
6. The probe files `eval-*` in the scratch folder can go when the ticket closes.
