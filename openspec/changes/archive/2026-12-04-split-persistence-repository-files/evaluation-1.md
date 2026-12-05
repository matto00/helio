## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 259d7768742a21c3482bcd4c54693665672806e8 (base af2a9bbeaa4202f63c9ce7df8748910acccf4d63, resolved live
with resolve-review-base.sh). All evidence below is my own fresh run. My scripts and outputs are under
`/home/matt/Development/helio/.concertino/scratch/HEL-1982/eval1/`: `evalcheck.py`, `bytecode_refs.py`,
`run3.txt`, `bytecode2.txt`, `lam-*.txt`, `shard0-5.log`, `my-after-outcomes.txt` and `unused-imports.txt`.

### Phase 1: Spec Review — PASS
Issues: none blocking.
- AC1, line counts: the six originals are now 346 / 339 / 276 / 307 / 337 / 299 lines. The 21 new trait files run
  from 75 to 289 lines. Every touched or new file is at or under 400 lines.
- AC2, structure only: proven independently in Phase 2 by the chunk-multiset check, SQL/token totals, the bytecode
  reference check and the full test suite.
- AC3, call sites: `git diff af2a9bbea...HEAD -- backend/src/test frontend e2e` is empty. No importer changed and
  no companion FQN moved, because the companion objects are byte-identical.
- AC4, proof: re-run by me (Phase 2).
- Tasks 1.x to 3.x are marked done and match the tree. Section 4 (merge from main, epic-id grep, naming the e2e
  specs) is correctly still open. Those are delivery-phase tasks.
- CONSTRAINTS C1 to C8 are honoured, with one exception: C1/C2/C3 say nothing about file-level imports, but the
  dead imports in Change Request 1 are a code-quality finding, not a constraint breach.
- C8 claim verified myself. `RestSourceConstructionSiteSpec.scala:98-102` matches `excludedRehydrationFile` (the
  path) and `excludedRehydrationText`, which is the trimmed `RestSource(id, row.name, ...)` construction line. It
  never matches the `rowToDomain` declaration. `rowToDomain` stays in `DataSourceRepository.scala` (now line 62;
  its `RestSource(...)` line is 83), so widening it to `private[sources]` is invisible to the spec, and the spec
  passes in my shard run.
- The pinned NodeSnapshot members `overwriteRowsActionRendering` (`private[persistence]`), `listRows` and
  `nodeFilterFragment` (`private def`) stay in `NodeSnapshotRepository.scala` with their declaration text
  unchanged. No other file references `nodeFilterFragment` (only a comment in `NodeSnapshotFilterSql.scala:9`).

### Phase 2: Code Review — FAIL
Gates (fresh, in WORKTREE_PATH, lane DB `helio_hel1982`, `sbt -J-Xmx3g`, `nice -n 19`):
- `sbt testFull`, 6 exact-partition shards (`HELIO_TEST_SHARD_COUNT=6`, each 261-346 s, all exit 0):
  144/1337, 166/1852 (4 canceled), 170/2271, 170/2595, 170/1829, 170/1869 (1 canceled). That totals 990 suites and
  11758 tests, all passing in JUnit. My JUnit-derived (suite :: test :: outcome) list is byte-identical under
  `LC_ALL=C sort` to the committed `evidence/tests-before-outcomes.txt`. The canceled counts match the executor's
  before and after counts per shard.
- `check:scala-quality` clean; `check:node-root-encoding` clean (6 files);
  `check:node-root-encoding:selftest` all pass; `check:schemas` in sync; `check:openspec` clean. No `frontend/**`
  changes, so the frontend gates do not apply.

Independent structural proof. This is my own checker, written without reading the executor's `check_split.py`:
- `evalcheck.py` splits every class and trait body into top-level chunks (a member plus its leading
  scaladoc/comments). It compares the base chunk multiset against the after chunk multiset, after normalising
  only a `private[pkg] ` to `private ` on a declaration line.
  - Chunk counts are equal with 0 missing and 0 extra for every group: NodeSnapshot 16, Output 25, Pipeline 45,
    PipelineRun 46, DataSource 60, PipelineStep 53.
  - Text outside the class body (file header, file-level imports, companion object) is byte-identical in all six
    originals.
  - Each trait is `private[pkg] trait X { self: Repo => }`. Its first statement is exactly the base class-body
    import, its file-level imports are a verbatim subset of the base's, it has no `implicit`, and it holds only
    `def` members.
  - Widening matches cross-file references in both directions. The 39 new widenings equal
    `evidence/modifier-changes.txt`.
  - Per-group token totals match: `withUserContext` 0/9/18/0/... and `withSystemContext` 12/9/23/... all equal,
    as are `.transactionally`, `pg_advisory`, `forUpdate`, `sql"`, `sqlu"`, `db.run`, `DBIO.seq` and
    `lockForDeletion`. The full SQL-literal multisets are equal.
  - Red runs: the checker goes red on seven mutations of a scratch copy. They were one SQL character, one
    `withUserContext` changed to `withSystemContext`, an added `ExecutionContext.Implicits.global` import, a
    spurious `private[pipelines]`, a `val` in a trait, a dropped member, and a companion-object edit.
    (`run3.txt` and the console transcript record this.)
- `bytecode_refs.py` is stronger than the javap signature check. It compiled the base in a detached scratch
  worktree (since removed) and ran `javap -c -p` on each class, its companion and its traits. It then compared,
  per group, the multiset of every external Method/Field/class reference, string constant and invokedynamic site,
  with the group's own classes normalised.
  - Result: identical for all six groups, apart from one per-class `lambdaDeserialize` bootstrap per new trait.
    No different implicit (JsonFormat, column type, SetParameter) and no different overload was picked anywhere.
  - Single residual: 5 lambda sites in PipelineStepRepository (`rootIdsOf`, `rootIdsOfBatch`,
    `cycleCheckForUpsertAction`, `findUpsertWriteEdges` x2) now capture `this`. Each encloses a `{ case ... }`
    partial-function class. Its constructor takes the repository as outer in both trees and it has no outer
    field. scalac passes null for that unused outer inside a class but `$this` inside a trait. Semantics are
    identical (an allocation-level difference only), so this is not a split mistake.

Cohesion: acceptable. The groups follow behaviour clusters (Lookup/Write/RunState, Insert/Cap/Lifecycle/Read,
Upsert/Write/Splice/Reorder/Delete/Topology, Read/Write/WriteBack/Append/Row/Schema). Minor naming nits are listed
under suggestions.

Issues:
1. **Dead imports introduced by the split (mechanical: no dead code, no unused imports).** The six originals kept
   their full base import lists, and several trait files copied lines whose names they never use. Each name below
   appears nowhere else in its file (not even in a comment), is not an implicit, and was used in the base file.
   Implicit-bearing imports (`setTextArray`, `schemaFieldJsonFormat`, `instantColumnType`) and wildcards are
   excluded. The full list is in `eval1/unused-imports.txt`. Whole lines dead in the originals:
   - `pipelines/OutputRepository.scala:6` `import ...panels.PanelRowLocks`
   - `pipelines/PipelineRepository.scala:5` `import ...panels.PanelRowLocks`
   - `pipelines/PipelineRunRepository.scala:9` `import java.sql.Timestamp`
   - `pipelines/PipelineStepRepository.scala:5` `PanelRowLocks`; `:9`
     `{LaneCycleOnReorderException, LaneCycleViolations, PipelineCycleValidator}`; `:11` `DataSourceRepository`
   - `sources/DataSourceRepository.scala:5` `PanelRowLocks`; `:9`
     `DatasetSchemaMigration.{FieldEditSpec, MigrationResult, SchemaUpdateRejection}`; `:12`
     `{UpsertMode, UpsertSourceConfig, UpsertTarget}`; `:23` `mutable.ArrayBuffer`; `:26` `scala.collection.mutable`

   Dead selectors inside lines that are otherwise used, in the originals:
   - `NodeSnapshotRepository.scala:3` `JsonTextLength`
   - `PipelineRunRepository.scala:4` `AssertionResult`
   - `PipelineStepRepository.scala:10` `UpsertTarget`; `:18` `Try`
   - `DataSourceRepository.scala:4` `DashboardWriteAccessRevoked`, `DashboardWriteSite`; `:6`
     `DatasetFieldDeclarationPayload`; `:8` `DatasetSchemaMigration`, `SchemaInferenceEngine`; `:13` `LockSite`,
     `PipelineStepRepository`

### Phase 3: UI Review — N/A
No file matches `frontend/**`, `backend/src/main/scala/routes/ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`.
I did not start a dev server. I did not re-run the e2e smoke this cycle, because the code will change for CR1. I
will re-run it on the next evaluation, and the AC's e2e proof is the executor's 4-spec / 7-pass run for now.

### Overall: FAIL

### Change Requests
1. Remove the dead non-implicit imports in the six ORIGINAL files listed in Phase 2 issue 1.
   - Delete the 11 whole lines: OutputRepository:6, PipelineRepository:5, PipelineRunRepository:9,
     PipelineStepRepository:5/9/11, DataSourceRepository:5/9/12/23/26.
   - Drop the dead selectors from the 8 partial lines: NodeSnapshotRepository:3, PipelineRunRepository:4,
     PipelineStepRepository:10/18, DataSourceRepository:4/6/8/13.
   - Do NOT touch `setTextArray`, `schemaFieldJsonFormat`, `instantColumnType` or any wildcard import. Removing an
     implicit-bearing import could silently re-route implicit resolution.
   - Then recompile, re-run the D5.1 / D5.2 / D5.3 checks, and record the import removals in
     `evidence/modifier-changes.txt` (they are file-level, not member-body edits).
   - Prove that no implicit changed: diff `javap -c -p` external references before and after the removal (my
     `bytecode_refs.py` approach works; any equivalent is fine).

### Non-blocking Suggestions
- Trait files carry dead selectors inside lines that D1a pins verbatim:
  - `ExecutionContext` in `scala.concurrent.{ExecutionContext, Future}`, in all traits except NodeSnapshot's line
    3 `RunLimits`.
  - `AssertionResult` / `UserId` in PipelineRun*Ops:3.
  - `Failure` / `Success` in PipelineStepUpsertOps:14.
  - `LaneCycle*` in PipelineStepUpsertOps:5 and `PipelineCycleValidator` in PipelineStepReorderOps:5.
  - Various `DatasetSchemaMigration` / `SchemaInferenceEngine` / `LockSite` / `PipelineDefinitionLocks` /
    `PipelineStepRepository` / `DataSourceConfigCodec` / `UpsertSourceConfig` / `DashboardAccess` /
    `DashboardWriteGuard` selectors in DataSource*Ops (see `unused-imports.txt`).

  Pruning them means editing a line that D1a requires to be a verbatim subset. If the orchestrator amends D1a to
  "selector subset", prune these too, since they are equally dead. Otherwise leave them as the design's accepted
  cost.
- Naming: `PipelineRunStateOps` mixes into `PipelineRepository`, but it reads as if it belongs to the
  `PipelineRun*Ops` family of `PipelineRunRepository`. Something like `PipelineLastRunOps` would be clearer.
  `PipelineRunReadOps` also holds `insertAssertions`, a write. Both are cosmetic.
- `docs/superpowers/specs/2026-08-30-pipelines-outputs-remodel-design.md`: the new pointer reads
  ``(`.../PipelineWriteOps.scala` (`create`))``, with nested parentheses. Consider "`PipelineWriteOps.scala`, `create`".
- Pre-existing, not from this PR: the docs pointer `PipelineStepRepository.scala:1205` was already stale at base
  (it pointed into `childrenOf`). The executor correctly re-pointed it to `removeRootCascadeAction`.
- The orchestrator's hook-bypassed commit 259d77687 changes only `tasks.md` (1 line), as stated.
