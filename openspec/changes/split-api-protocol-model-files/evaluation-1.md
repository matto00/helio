## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed head `22387d1be9480857755cc3df02eadb9d389203b9` against the live-resolved base `af2a9bbeaa4202f63c9ce7df8748910acccf4d63`.
All of my own scratch output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1983/eval/`.

### Phase 1: Spec Review — FAIL

Most items pass. All acceptance criteria are met, all tasks are done, nothing is out of scope, no other sub-wave's files or
HEL-1961's files are touched, and C1, C2, C3, C4 and C6 hold (proofs in Phase 2). Three issues remain:

- **C5 / lane constraint violated: the parent epic's id is in a committed file.** `openspec/changes/split-api-protocol-model-files/ticket.md:16`
  ("Agent notes: the file list is the 5b group in `.concertino/runs/<parent id>/evidence/pending-escalation.md`") writes the
  file-length cleanup backlog's ticket id. It was added in commit 0f874e339 and is in the PR diff. This change dir is
  archived into `openspec/changes/archive/` on main, so the id would land on main. The id appears nowhere else: not in
  the commit messages, the branch name, the evidence files or code comments (checked with `git diff ... | grep` and
  `git log -S`).
- **D3 divergence not recorded.** D3 says the moved values widen only `private` to `private[assistant]`. The helper objects
  and their shared values are `private[protocols]` instead:
  `AssistantProposalDashboardSchemas.scala`, `AssistantProposalPipelineSchemas.scala`, `AssistantProposalPatchSetSchemas.scala`
  and `AssistantProposalSchemaSupport.scala` (the object declarations and every widened `val`). Nothing outside
  `protocols/assistant` uses them. The tasks.md executor notes list the trait-vs-object deviation but not this one.
- **D5: two comment pointers still name the old file.**
  - `backend/src/main/scala/com/helio/domain/model/PipelineStep.scala:65` points at "[[NodeRef]] (`model.scala`, ...)".
    `NodeRef` is now in `PipelineOutputModels.scala:58`, and this PR touches that file.
  - `backend/src/main/scala/com/helio/api/package.scala:148` says "InferredFieldResponse/InferredSchemaResponse ... see
    DataSourceProtocol.scala". Both types are now in `DataSourceRequestModels.scala`.

### Phase 2: Code Review — PASS

Gates, all run fresh by me:
- `sbt testFull` in the same 8 exact-partition shards, on the worktree, with lane DB `helio_hel1983`, `-J-Xmx3g` and `nice -n 19`. All shards exited 0 (205–256 s each).
  - 11,765 testcases, 991 suites, 0 failures.
  - Each shard's counts equal the executor's `after-full-shards-summary.txt` exactly, including canceled 1/0/0/1/0/3/0/0.
  - My XML-derived name multiset and per-suite counts are equal to `after-full-names.txt` and `after-full-persuite.txt`.
  - Compared with `baseline-full-names.txt`, my run adds exactly the 7 golden-suite tests and removes nothing.
  - The baseline itself is authentic. An independent base run of the same commit by the HEL-1982 lane has a name
    multiset equal to this lane's baseline (11,758 names).
- Node checks:
  - `npm run check:schemas` passes on the head: 169 case classes checked across 81 protocol files, 14 assistant surfaces.
  - The same script on a detached base worktree also checks 169, across 72 files. The 9 extra files are exactly the new
    protocol and helper files.
  - `check:schemas:selftest`, `check:scala-quality` and `check:openspec` pass.
- Frontend gates (`frontend/` was touched by a comment only):
  - `npm run lint`, `format:check`, `typecheck` and `check:helio-mcp-types` pass.
  - `npm --prefix frontend run build` passes.
  - Frontend jest passes: 1,096 suites, 11,361 tests.
  - Root jest passes: 127 suites, 1,288 tests, including helio-mcp's `canonicalColumnTypesDriftGuard`.
  - The frontend `canonicalFieldTypesDriftGuard` and `stepNarrowing.upsertSource` tests pass (23 tests).

Independent re-proofs. These were derived from `git show af2a9bbea:<path>` and do not rely on the executor's script:
- **(a) Verbatim.** I compared the stripped non-blank line multiset of each original with the files it was split into.
  - The four protocol files, `model.scala` + `PipelineStep.scala`, and `DataSourceProtocol` remove 0 lines. Every added
    line is a header comment, a `package` line or an `import`.
  - ApiRoutes removes only `private val`→`private[api] val`, `private def transportFor`→`private[api] def`, and imports.
    It adds holder and tree class headers, constructor-parameter lists, typed `ec`/`mat` and the forwarders.
  - Assistant removes only the five `private`→`private[protocols]` widenings, `enumSchema`'s `private`, a split import
    and one comment.
  - The protocol trait bodies, from `trait` to EOF, are byte-identical to the base (`cmp`) in all four files. Their import
    lists are identical too.
- **(b) Implicits.** None of the moved code has an `implicit` member. Every format stays in its unchanged trait, and
  companions stay with their classes (the compiler enforces that).
  - I ran a name-collision scan over every new or changed file. For each identifier it uses, I checked whether a
    same-package definition and an import (explicit, or a wildcard over `com.helio.*`, `spray.json` and the
    `com.helio.domain` package object) could both bind it. There were 0 hits, so no moved declaration can silently
    rebind to a different type.
  - Each holder's and the tree's `ec`/`mat` are class-`private`. `import core._` and the other holder imports therefore
    cannot bring them in as implicit candidates, and no holder has any other implicit.
  - Each holder takes `system` as a plain implicit parameter, so it cannot be imported.
  - Base `ec` was inferred as `ExecutionContextExecutor`, which is the type the new ones are declared with.
  - `JsonProtocols` and the protocol traits hold no state: the only `mutable` uses are local maps inside `write` methods.
- **(c) ApiRoutes.**
  - The ordered list of val/def declarations at base lines 246–914 equals the concatenated Core, Pipeline and Service
    holders. The only differences are `log`, which stays in `ApiRoutes`, and the `ec`/`mat` re-declared at the start of
    the Pipeline and Service holders.
  - Nothing is `lazy` or `def` that was not before. Each holder is constructed once, and `routes` is the last val.
  - The route-tree text (base lines 900–1198) is byte-identical to `ApiRoutesTree.scala:42-369` apart from the added
    class header.
  - The public members are the six vals plus `routes`, with the same static types.
  - There is one `getLogger(getClass)`, still in `ApiRoutes`, so the logger category is unchanged.
- **(d) Golden fixture.** I ran the golden spec on a detached base worktree with `HELIO_GOLDEN_WRITE`, against a dummy
  fixture. Its output parses equal to the committed `proposal-tool-schemas-golden.json` (7 tools). The helper objects
  reference neither `AssistantProtocol` nor the trait, so there is no object-initialization cycle.
- **(e) Re-pointed readers are live.** I checked each on a detached head worktree:
  - Renaming `PipelineProposalStepSchema` in a helper makes `check:schemas` fail with "could not find ... in any file".
  - Duplicating `PipelineProposalOutputSchema` into the PatchSet helper makes it fail with "defined in 2 files ... must
    appear exactly once".
  - Inserting `"timeline", "markdown"` into `AssistantProposalPatchSetSchemas.scala` turns `OutputKindDriftSpec` red
    (15 passed, 1 failed).
  - On ordering (C12), the golden spec, its fixture and its red mutation runs are in 0f874e339, before the split commit
    052358d5d. The re-pointed readers' red runs, and the old reader failing after the split, are in the split commit.
    They could not exist earlier.
- **(g) File length.** Every touched or new source file is ≤ 400 lines. The largest are `ApiRoutesTree.scala` (369),
  `PipelineStep.scala` (342) and `ApiRoutesPipelineWiring.scala` (336). The only test file touched,
  `OutputKindDriftSpec.scala`, is well under 400 lines.

Code-quality notes: CONTRIBUTING [mechanical] rules pass (`check:scala-quality` passes; the imports are package
imports, not inline FQNs). Error handling, security and the type surface are unchanged, since this is a structural move.

### Phase 3: UI Review — PASS

The only frontend change is a comment in `features/audit/types/auditEvent.ts`.
- I ran the lane servers via `start-servers.sh` on 7415/10322 with lane DB `helio_hel1983` and stopped them with
  `stop-servers.sh`.
- A Playwright smoke with 2 workers passed 11/11: `hel1079-dataset-management-ui-live`, `hel1080-dataset-row-grid-live`
  and `hel1786-shared-dashboard-freshness-role-refresh`. These cover dataset rows/schema, the sources protocol and
  dashboard panel-status.
- The landing page on 7415 logged 0 console errors.
- This complements the executor's 7-test smoke of sources and pipelines.

### Overall: FAIL

### Change Requests
1. **`openspec/changes/split-api-protocol-model-files/ticket.md:16`: remove the parent epic's id.**
   - Replace the path with wording that has no id, e.g. "the 5b group in the file-length cleanup backlog's
     `pending-escalation.md` run evidence (main checkout)".
   - Make sure the pushed branch does not carry commit 0f874e339's version of the line. Squash the branch before the
     first push (`squash-branch.sh`) or amend that commit.
   - Then re-run `git diff <base>...HEAD | grep -c <parent id>` and `git log -S<parent id> <base>..HEAD`. Both must
     return 0.
2. **Fix the two stale comment pointers (D5).**
   - `backend/src/main/scala/com/helio/domain/model/PipelineStep.scala:65`: change `` (`model.scala`, `` to
     `` (`PipelineOutputModels.scala`, ``.
   - `backend/src/main/scala/com/helio/api/package.scala:148`: change "see DataSourceProtocol.scala" to "see
     DataSourceRequestModels.scala".
   - These are comment-only edits. Re-run `check:scala-quality`.
3. **Align with D3 or record the deviation.**
   - Either narrow `private[protocols]` to `private[assistant]` on the four helper objects and the widened vals in
     `AssistantProposal{Dashboard,Pipeline,PatchSet}Schemas.scala` and `AssistantProposalSchemaSupport.scala`, then
     re-run the golden spec and `check:schemas`;
   - or add the deviation, with its reason, to tasks.md "Notes (executor, cycle 1)" so the planning artifacts match the
     code.

### Non-blocking Suggestions
- `backend/src/main/scala/com/helio/domain/connectors/SqlConnectorDriver.scala:46` names `DataSourceProtocol.scala` for
  `SqlSourceConfigPayload`, which already lives in `SourceConfigPayloads.scala`. This staleness predates this PR, and the
  file belongs to HEL-1961's area, so do not touch it here.
- `AssistantProposalToolSchemasGoldenSpec` writes a file from its constructor when `HELIO_GOLDEN_WRITE` is set. This is
  acceptable as documented. A small `main` or a separate tagged regeneration test would keep a write path out of the
  normal suite.
