## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63. The planning artifacts are still uncommitted in the worktree.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/split-persistence-repositories/HEL-1982`.
- **Line counts.** `wc -l` gives 1545 / 912 / 821 / 453 / 407 / 1418, 5556 in total. This matches the ticket, proposal and design.
- **Pool API counts.** Over the six files there are 58 `ctx.withUserContext` and 88 `ctx.withSystemContext` calls, and 0 `withSystemPinnedSession` calls. This matches the Context section. A plain `withSystemContext` (without the `ctx.` prefix) has 23 more textual hits. D5.2 counts bare tokens, so its totals will differ from 88. That is fine, because the checker prints base totals.
- **Recursion and widening.** I scanned every class-level `def` for a self-call and found no real self-recursive method (the two hits are mentions in comments). No `@tailrec` exists. Widening a `private def` therefore cannot remove tail-call elimination from any method.
- **File-keyed source scanners other than the two that D4a names.**
  - `ExistenceNotLeakedRows` (`filesCallingAccessHelpers`, `forbiddenProducerCounts`) keys counts by file name. None of the six files calls `requireAccess`/`authorizeResource*`/`requireOwnerOnly` or `ServiceError.Forbidden(`, so a split adds no new file to those maps.
  - `CuratedDecodeGuardSpec`'s allowlist names no file among the six, and none of the six contains `curatedDecodeError`.
  - `check-schema-drift/*.mjs` and `check-scala-quality.mjs` have no references to persistence or the repositories.
  - `RestSourceConstructionSiteSpec:98-102` matches on the file path plus the exact `RestSource(...)` line. It does not match the `def rowToDomain` declaration, so widening `rowToDomain` is harmless as long as the method stays in `DataSourceRepository.scala`. D4a already pins it there.
- **Earlier change requests.** Round-1 CR1-3 and round-2 CR1-4 are reflected in design D1/D2/D4a/D5/D6 and tasks C2/C3/C8/4.2. `ticket.md` no longer carries the parent epic's run path. The only ticket ids in the artifacts are HEL-1982 and HEL-1961 (the sibling lane).
- **Class-body imports, checked per file** with `grep -n '^  import '`:
  - Step:35 `import PipelineStepRepository._`
  - Run:32 `import PipelineRunRepository._`
  - Pipeline:20 `import PipelineRepository._`
  - Output:30 `import OutputRepository._`
  - DataSource:34 `import DataSourceRepository._`
  - **NodeSnapshot:89 has only `import NodeSnapshotFilterSql.{filterWhereFragment, orderByFragment}`.** There is no `import NodeSnapshotRepository._`. NodeSnapshot's class body qualifies companion types instead (`NodeSnapshotRepository.SortSpec`/`FilterSpec` at :281-282, :323). See CR 1.
- **`check-node-root-encoding.selftest.mjs` depends on declaration text** (see CR 2):
  - `:133` runs `insertBefore(t, "  private def nodeFilterFragment", comments(40))`. `mutate` throws `selftest mutation was a no-op` when that literal is absent (`:110-113`).
  - `nodeFilterFragment` (`NodeSnapshotRepository.scala:255`, `private def`) is called by six members: `listRowsPaged` :284, `listFieldCells` :326, `hasAnyRow` :343, `distinctValueCountCapped` :366, `topDistinctValues` :392 and `countRows` :404. Together they are the 275-407 block, the obvious "Rows/aggregates" group to move.
  - Under D2, moving any one of those callers makes widening `nodeFilterFragment` to `private[pipelines] def` *mandatory*. That breaks the selftest literal.
  - D4a forbids every guard edit except adding to `TARGET_FILES`, so the executor would be stuck between two binding rules.
  - A split that is still pin-compatible exists. Moving `overwriteRows`/`overwriteRowsWith`/`batchesOf`/`overwriteRowsAction` (:100-167, about 60 lines, no `nodeFilterFragment` use) takes the file to about 347 lines. That alone shows the plan is feasible. It does not make the contradiction go away.
  - The main guard itself is unaffected: `SCOPE_RE = /\bdef\s+(\w+)/` ignores modifiers, and `(stale)` uses `indexOf("def " + scope)`.

### Verdict: REFUTE

The approach is sound, and the earlier holes are closed. Two binding rules, though, are false against the tree or contradict each other. Each needs a one-sentence fix before execution, so that the executor does not burn a cycle or reach for a forbidden edit.

### Change Requests

1. **Correct the class-body import fact and rule for NodeSnapshotRepository** (design.md Context bullet 3, D1 rule (b), D5.1, tasks C2).
   - The artifacts currently state that "each class body starts with `import XRepository._`" and that NodeSnapshot "also" imports `NodeSnapshotFilterSql`. This is false for NodeSnapshot: its class body has no `import NodeSnapshotRepository._` (`NodeSnapshotRepository.scala:88-89`).
   - As written, D1(b) and the D5.1 checker would require a NodeSnapshot trait to carry an import line its original never had. That line adds a scope change, which is exactly what rule (b) exists to forbid.
   - Revise so the rule is derived per file: a trait body's first statement(s) are exactly the class-body import line(s) of the class it is split from. For NodeSnapshot that is only `import NodeSnapshotFilterSql.{filterWhereFragment, orderByFragment}`. The D5.1 checker must read those lines from each base class body rather than assume `import XRepository._`.
2. **Resolve the D2 / D4a conflict on `nodeFilterFragment`** (design D4a, D2, tasks C8).
   - `check-node-root-encoding.selftest.mjs:133` keys on the literal `"  private def nodeFilterFragment"`.
   - D2 forces widening that member if any of its six callers (:284/:326/:343/:366/:392/:404) leaves `NodeSnapshotRepository.scala`.
   - D4a forbids any selftest edit.
   - State in D4a and C8 that a pinned member also keeps its declaration text, including the modifier: `nodeFilterFragment` stays `private def`, so every caller of it stays in `NodeSnapshotRepository.scala` too.
   - Then name the group that *does* move. For example, the overwrite group `overwriteRows`/`overwriteRowsWith`/`batchesOf`/`overwriteRowsAction` (:100-167) gives about 347 lines, with `overwriteRowsActionRendering` (already `private[persistence]`) left in place.
   - Also state the same for `BinaryRefRepository`'s `"  private def selectQuery"` only if that file were ever touched (it is not in scope, so a note is enough).

### Non-blocking notes

- Task numbering in section 4 lists 4.2 before 4.1. The order of execution is clear enough (grep, then merge), but renumbering would remove the doubt about whether the epic-id grep runs again after the D7 merge. It should run again.
- D5.2 counts the bare `withSystemContext` token, which gives a total of 111. The Context section's 88 counts only `ctx.withSystemContext`. Both are fine as long as the checker prints whichever it counts. Do not treat a mismatch with "88" as a red flag.
- D5.6's e2e smoke is "a small set of existing pipeline + data-source specs". Naming the exact spec files in the evidence (not in the design) would make before-and-after comparable.
