## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63. The planning artifacts are uncommitted in the worktree. I judged them against the tree, not against the earlier reports.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/split-persistence-repositories/HEL-1982`.
- **Line counts.** `wc -l` gives 1545 / 912 / 821 / 453 / 407 / 1418, 5556 in total. This matches ticket.md, proposal.md and design.md.
- **Class and companion spans, which decide feasibility.**
  - The companions are small: Step 1463-1545 (plus the top-level `ReparentRejected`), Run 776-912, Pipeline 725-821, Output 396-453, NodeSnapshot 17-87, DataSource 1256-1418. No companion exceeds about 165 lines, so the D3 "move part of a companion" path should never trigger.
  - The class bodies hold only 1 to 7 class-level vals each. Keeping every val in the class (D1) therefore leaves room to reach ≤350 lines.
  - There are no class-nested types, no `protected` members and no `private[this]` in the six classes (awk/grep), so the "traits hold only defs" rule (D1) is satisfiable.
- **No name in a class body is also defined in its companion.** I extracted each file's member names for both and found zero duplicates. The trait-body `import XRepository._` (D1b) therefore cannot silently rebind a name that resolves to a class member inside the class today.
- **D4a NodeSnapshot pin against the guard and selftest.**
  - `check-node-root-encoding.selftest.mjs:133` keys on `"  private def nodeFilterFragment"`. D4a/C8 now keep that member and all its callers in place.
  - The named moving group (`overwriteRows`, `overwriteRowsWith`, `batchesOf`, `overwriteRowsAction`, at roughly lines 100-183) contains no `node_step_id IS NULL` hit. The "3 raw hits" assertion and every exemption scope stay in `NodeSnapshotRepository.scala`.
  - The selftest's `(arm) overwriteRowsAction widened` case does `indexOf("def overwriteRowsAction")`. Once `overwriteRowsAction` moves, that prefix-matches `def overwriteRowsActionRendering`. The first 6-space `case (None, Some(rid)) =>` after it is the same line the case mutates today, so the selftest still mutates the same site.
  - `batchesOf`, `SnapshotInsertBatchSize` and `overwriteRowsActionRendering` are already `private[persistence]`, so this group needs no widening besides `ctx`/`ec`. The vals stay in the class as D1 requires.
- **D4a DataSource pin.**
  - `RestSourceConstructionSiteSpec:98-99` matches on the file path plus the exact `RestSource(...)` text.
  - That text occurs once, at `DataSourceRepository.scala:77`, inside `rowToDomain`. D4a keeps it there.
- **Other path-bound guards.** I ran `git grep` for the six file names across `scripts/`, `backend/src/test`, `.github`, `frontend`, `e2e` and `helio-mcp`. It finds only the two guards above plus the stale comment pointers that D6 already lists (`WorkspaceContextServiceSpec.scala:127`, `draftOps.test.ts:64/205/263`). I also checked the source-scanning test specs I could find, and none of them keys on these files: `CredentialSurfaceEnumerationSpec`, `OutputKindDriftSpec`, `ShareTokenGenerationSpec`, `SchemaFieldStructuralGuardSpec` and `RlsTestRoleGrantsGuardSpec`.
- **Widening `ctx`/`ec` to `private[pipelines]`/`private[sources] val` (D2) against test subclasses.**
  - No `scalacOptions` are set (no `-Xsource:3`, no `-Werror`).
  - Every named test subclass that would otherwise clash on `ctx`/`ec` lives in `com.helio.services.*`, where a `private[...persistence.pipelines]` member is not accessible. That covers `LateFinisherSpecBase`, `Hel1503EditorRunGapsSpec`, `OutputPatchGrantRecheckSpec`, `RunPathHeapSpec`, `Hel1516GranteeDriftPreviewSpec`, `OutputBackfillGrantRecheckSpec` and both `FaultyDataSourceRepository` classes.
  - The only overriding anonymous subclass inside a target package is `DataSourceReferenceGuardDeleteSpec.scala:258`. It passes `(ec)` explicitly and its body needs no implicit.
  - The design's choice of `private[pkg]` over the precedent's `protected val` (`PanelRepository`/`DashboardRepository`) is the safer one here, because it keeps the implicit `ec` invisible to subclasses in other packages.
- **Package-private trait mixed into a public class.** This has precedent: `object AssistantProtocol extends AssistantProposalToolSchemas`, where the trait is `private[protocols]`. Self-typed `*Ops` traits also have precedent (`PanelPatchOps`, `DashboardContentsOps`, `DashboardFieldWriteOps`).
- **Earlier change requests.**
  - Round-3 CR1: D1(b), D5.1 and C2 now derive the class-body import per file. NodeSnapshot's only class-body import is `NodeSnapshotFilterSql.{...}`, and design.md says so.
  - Round-3 CR2: D4a and C8 now pin the declaration text and modifier and name the group that moves.
  - The round-3 notes are folded in: tasks 4.1 (merge) then 4.2 (epic-id grep), and 4.3 (name the e2e spec files).
- **AC coverage.** Every ticket AC traces to a design decision and a task:
  - line limits: D4, task 3.4;
  - structure only: D1, D5.1-D5.3;
  - call sites: D1;
  - proof (testFull shards, scala-quality, schema-drift, e2e smoke): D5.5-D5.6, tasks 1.4/3.3/3.5/3.6;
  - defect becomes triage: Non-goals, C1;
  - closes HEL-1982 only and never names the epic: C7, task 4.2.
- **Scope.** There is no placeholder or TBD that blocks execution, and no work beyond the ACs.

### Verdict: CONFIRM

### Non-blocking notes

- **D5.4 (red for the checkers) needs a trait file to exist.** Its D1c mutation, an added `ExecutionContext.Implicits.global` import in a trait file, can only be applied to a split. In the detached scratch worktree, run the red after a throwaway trial split, not literally "before any split" of anything.
- **C8 conflicts with D3/D5.5.** C8 says test files are never edited, while D3/D5.5 allow import-only test edits if a companion FQN changes. The companions are small (see above), so this should not arise. If it does, D3 governs and the executor names it in the split record.
- **Compile-time risks.** Implicit ambiguity and name shadowing from the new `ctx`/`ec` members surface as compile errors, not silent changes. If one would force a test edit, it is a follow-up escalation, not a test change.
- **D5.5's empty `backend/src/test` diff** must be measured before the D7 merge from main, or against the merge-base afterwards. The tasks already order it that way (3.3 before 4.1).
