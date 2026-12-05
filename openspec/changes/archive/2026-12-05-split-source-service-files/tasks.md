## Standing Constraints

- [C1] Structure only: no behaviour, message-text, Future/ExecutionContext, logging, initialization-order, API, JSON, SQL, migration or test change; anything found becomes a follow-up triage escalation, never an inline fix
- [C2] Class/object bodies split into package-private self-typed `<Owner><Group>Ops` traits mixed into the original class/object (never delegation/forwarders/new objects); traits hold only defs; every val/lazy val/var and init-time effect stays in the original body in original order; new-file imports a subset of the original's; no implicit definitions in traits outside byte-identical moved members
- [C3] Only permitted body edits are D2 widenings to private[sources] (never public/protected) iff referenced from another file, and constructor/implicit params a trait uses turned into private[sources] vals in place; each listed in evidence/modifier-changes.txt
- [C4] Every original and new file at or under ~400 lines; companions stay with their class; top-level types move only with unchanged FQN
- [C5] Proof per design D5 (member-verbatim, literal/token multisets, javap signatures + bytecode refs, red for checkers, sbt testFull shards before/after identical names+outcomes, gates, e2e smoke), committed as .txt under evidence/
- [C6] Merge origin/main before the final gate; re-split from main if a base file moved; re-run D5.1-D5.3 plus compile after the merge; record the final-head over-400 backend main file list
- [C7] Never write the file-length cleanup epic's id anywhere; the PR closes HEL-1985, and HEL-1949 only per ticket.md's rule
- [C8] RestSourceConstructionSiteSpec pin: createRestWithConfig (its RestSource(...) line) stays in SourceService.scala; test files are never edited, comments included

## 1. Baseline (before any file moves)

- [x] 1.0 `git grep` the three file paths/names across scripts/, backend/src/test, .github/, frontend/, e2e/, docs/ for path-bound guards/tests and pointers (D4a/D6); commit the hit list
- [x] 1.1 Re-measure line counts of the three files at the base; commit `evidence/line-counts-before.txt`
- [x] 1.2 Write the D5.1-D5.3 checker scripts (in scratch), run them against a mutated detached worktree copy, commit the red output (D5.4)
- [x] 1.3 Record javap signatures and bytecode references at the base (D5.3)
- [x] 1.4 Run full `sbt testFull` in exact-partition shards with the lane DB; record per-shard and total counts, sorted full test names and (name, outcome); commit

## 2. Splits (design D1-D4)

- [x] 2.1 `ContentSourceSupport` (EgressCheck to its own file; one def group to a trait)
- [x] 2.2 `SourceService`
- [x] 2.3 `DataSourceService` (traits + top-level row result types)
- [x] 2.4 Commit `evidence/split-method.txt`, `evidence/split-generators.txt` and `evidence/modifier-changes.txt`
- [x] 2.5 Update doc/comment pointers (D6); commit the hit list

## 3. Proof (design D5)

- [x] 3.1 Member-verbatim and literal/token multiset checks green; commit output
- [x] 3.2 javap signature and bytecode reference comparison; commit output with additions explained
- [x] 3.3 Re-run full `sbt testFull` in the same shards; commit equal totals, names and outcomes
- [x] 3.4 Commit `evidence/line-counts-after.txt` (every touched/new file at or under 400)
- [x] 3.5 `check:scala-quality`, `RestSourceConstructionSiteSpec`, schema-drift, `check:openspec`, pre-commit hook green
- [x] 3.6 e2e smoke (sources specs, 2 workers, lane DB) green; commit summary naming the spec files

## 4. Delivery readiness

- [x] 4.1 Merge origin/main before the final gate; re-split if a base file moved; re-run 3.1, 3.2 and compile; commit
- [x] 4.2 Record all tracked backend/src/main Scala files over 400 lines at the final head (decides HEL-1949 closure)
- [x] 4.3 Grep the whole branch diff and commit messages for the parent epic's id: zero hits
