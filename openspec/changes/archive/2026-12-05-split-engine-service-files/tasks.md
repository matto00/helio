## Standing Constraints

- [C1] Structure only: no change to evaluation order, Future composition, ExecutionContext choice, laziness, init order, SQL text, routes, JSON formats, log text or model prompt text; a defect found becomes a follow-up triage escalation, never an inline fix
- [C2] Every class/object `val`/`lazy val`/`var`/nested `object` stays in its class/object in original order; traits hold only `def`s (sole exception: the three join-hint constants moving into `WorkspaceContextJoinHints`, proved by the `$init$` comparison); no new implicit, no `ExecutionContext.Implicits.global`/`parasitic`, no new `getLogger`; class-body imports repeated verbatim in traits per D1; proved by the D2 bytecode comparison
- [C3] Never touch (not even a comment pointer) other sub-waves' files nor HEL-1961's files (`PipelineProposalAnalyze`, `SourceService`, `SourceReadLimits`, `RunLimits`, `domain/connectors/*`, `DraftPreviewConfig`); never touch `backend/project/test-suite-weights.tsv`
- [C4] Every file created or touched is at or under 400 lines (test files touched only for guard re-pointing included); a method body is never edited to make a file fit (escalate instead)
- [C5] The verbatim checker is written and mutation-tested (red runs committed as `.txt`) before the first split commit
- [C6] `sbt testFull` shards are exact partitions, each well under the 600 s tool timeout, run on the lane-private DB (`jdbc:postgresql://localhost:5432/helio_hel1984`), before and after; sorted (suite, test, outcome) lists byte-identical
- [C7] PR-body numbers and head-dependent evidence are re-derived from the final head; the parent epic's and the wave-5 parent's ids are never written anywhere in the branch, commits or PR

## 1. Baseline (before any file moves)

- [x] 1.1 Re-measure line counts of the nine files and list every other `backend/src/main` file in the four packages over 400 lines (informational); commit `evidence/line-counts-before.txt`
- [x] 1.2 `git grep` for each original file name and path across the repo (scripts, specs reading source text, READMEs, docs); commit the hit list with a disposition per hit (D6), naming `ExistenceNotLeakedRows.scala`, `RestSourceConstructionSiteSpec`, `CuratedDecodeGuardSpec` and `PipelineStepRepository.scala:1178` explicitly
- [x] 1.3 Run full `sbt testFull` at the base in exact-partition shards per C6; commit per-shard and total counts and the sorted (suite, test, outcome) list
- [x] 1.4 Compile the base and save the compiled classes of the four packages under `/home/matt/Development/helio/.concertino/scratch/HEL-1984/` for D2

## 2. Proof tooling (before any split commit)

- [x] 2.1 Write the verbatim checker (D5.1) under the change's `evidence/` (or a scratch script recorded there); commit its red runs on the four named mutations as `.txt`
- [x] 2.2 Write the bytecode comparison (D2) and dry-run it base-vs-base (empty diff) recorded

## 3. Splits (design D1-D4)

- [x] 3.1 `InsightRenderService`, `PipelineRunSucceededWrites`, `DashboardAuthoringService`
- [x] 3.2 `PipelineService`, `WorkspaceContextService`, `PipelineRunExecutor`
- [x] 3.3 `WorkspaceContextComputations`, `PipelineProposalService`
- [x] 3.4 `InProcessPipelineEngine`
- [x] 3.5 Record the final grouping with base line ranges per member (`evidence/split-method.txt`), every modifier widening / constructor `val` / pruned import (`evidence/modifier-changes.txt`), and every pointer update (D6)

## 4. Proof (design D5)

- [x] 4.1 Verbatim checker green at head; commit output
- [x] 4.2 Bytecode comparison at head: external-reference multisets, `<init>` putfield order and EC resolution per original class; commit output with every residual explained
- [x] 4.3 Full `sbt testFull` in the same shards per C6; commit equal totals and an empty sorted-list diff
- [x] 4.4 Re-run the specs that read `src/main` source text (from 1.2) at head; commit
- [x] 4.5 `check:scala-quality`, `check:schemas`, `check:openspec`, any re-pointed guard and its selftest (with one coverage mutation), and the pre-commit hook green
- [x] 4.6 e2e smoke (D5.5) on the lane DB, 2 workers; commit the summary
- [x] 4.7 Commit `evidence/line-counts-after.txt`: every touched or new file at or under 400 lines
