## Standing Constraints

- [C1] Structure only: no SQL, query-shape, transaction, pool/session-context, migration, API, JSON, test or behaviour change; anything found becomes a follow-up triage escalation, never an inline fix
- [C2] Class bodies split into package-private self-typed `<Entity><Group>Ops` traits mixed into the original class (never delegation/forwarders); traits hold only defs; every val/lazy val/var and constructor-time effect stays in the class in original order; trait file-level imports a subset of the original's (base lines verbatim or with unused non-implicit selectors pruned; implicit-bearing and wildcard imports never removed), each trait body's first statement(s) exactly its base class body's import line(s), read per file (NodeSnapshot: only the NodeSnapshotFilterSql import), no implicit definitions in traits
- [C3] Only permitted body edits are D2 visibility widenings to private[pipelines]/private[sources] (never public/protected), applied to a private member (moved or not) iff it is referenced from a different file than the one it ends up in; each listed in evidence/modifier-changes.txt with the referencing file(s)
- [C4] Every original and new file at or under ~400 lines; companion objects keep their FQNs unless every importer is updated in this PR
- [C5] Proof per design D5 (member-verbatim, SQL/pool multisets, javap signatures, red for checkers, sbt testFull shards before/after identical names+outcomes, gates, e2e smoke), committed as .txt under evidence/
- [C6] Merge origin/main before the final gate and re-run D5.1-D5.3 plus compile after the merge
- [C7] Never write the file-length cleanup epic's id anywhere; the PR closes HEL-1982 only
- [C8] Path-bound guards/tests pin members in place (D4a): NodeSnapshotRepository's overwriteRowsActionRendering/listRows/nodeFilterFragment stay in their original file with their declaration text and modifier unchanged (nodeFilterFragment stays private def, so all its callers stay too); DataSourceRepository.rowToDomain stays in DataSourceRepository.scala (its RestSource(...) line is what RestSourceConstructionSiteSpec pins, not its declaration, so a D2 widening of its modifier is permitted -- clarified by the orchestrator after cycle 1); every new trait split from a check-node-root-encoding TARGET_FILES member is added to TARGET_FILES (the only permitted guard edit); test files are never edited, comments included

## 1. Baseline (before any file moves)

- [x] 1.0 `git grep` the six file paths/names across scripts/, backend/src/test, .github/, frontend/ for path-bound guards/tests (D4a); commit the hit list
- [x] 1.1 Re-measure line counts of the six files at the base; commit `evidence/line-counts-before.txt`
- [x] 1.2 Write the D5.1/D5.2 checker scripts (in scratch), run them against a mutated detached worktree copy, commit the red output (D5.4)
- [x] 1.3 Record javap signatures of the six classes and companions at the base (D5.3)
- [x] 1.4 Run full `sbt testFull` in exact-partition shards with the lane DB; record per-shard and total counts, sorted full test names and (name, outcome); commit

## 2. Splits (design D1-D4)

- [x] 2.1 `NodeSnapshotRepository`, `OutputRepository`
- [x] 2.2 `PipelineRepository`
- [x] 2.3 `PipelineRunRepository`
- [x] 2.4 `DataSourceRepository`
- [x] 2.5 `PipelineStepRepository`
- [x] 2.6 Commit `evidence/split-method.txt` (member -> file with base line ranges) and `evidence/modifier-changes.txt`
- [x] 2.7 Update package READMEs and pointers (D6); commit the hit list

## 3. Proof (design D5)

- [x] 3.1 Member-verbatim and SQL/pool multiset checks green; commit output
- [x] 3.2 javap signature comparison; commit output with additions explained
- [x] 3.3 Re-run full `sbt testFull` in the same shards; commit equal totals, names and outcomes
- [x] 3.4 Commit `evidence/line-counts-after.txt` (every touched/new file at or under 400)
- [x] 3.5 `check:scala-quality`, `check:node-root-encoding` + selftest, `RestSourceConstructionSiteSpec`, schema-drift, `check:openspec`, pre-commit hook green
- [x] 3.6 e2e smoke (pipeline + data-source specs, 2 workers, lane DB) green; commit summary

## 4. Delivery readiness

- [x] 4.1 Merge origin/main before the final gate; re-run 3.1, 3.2 and compile; commit
- [x] 4.2 After the merge: grep the whole branch diff and commit messages for the parent epic's id: zero hits
- [x] 4.3 Name the exact e2e smoke spec files in the evidence
