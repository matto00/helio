## Skeptic Report: design gate (round 1, skeptic-design-1.md)

Reviewed at 92dcc42bf (the plan is untracked in the worktree). `prior-reports.sh`: `READY count=0`.

### What I verified (with evidence)

- **Who reads `node_snapshots`.** I listed every SQL statement on the table and every caller of `listRows`, `listRowsPaged`,
  `listFieldCells`, `hasAnyRow`, `countRows`, `distinctValue*` and `topDistinctValues` in `backend/src/main/scala`. Each caller
  passes the node of an Output it has loaded: `OutputRowReads`, `OutputFilteredMetric`, `OutputRowsQuery` and
  `OutputFilterCapability`, `OutputControlsValidator`, `PublicPanelRowsResolver`, `PanelCapabilityService:50`,
  `InsightInputsBuilder:56`, `ProvenanceService:71`, `WorkspaceContextEntryOps:65`. The two that do not serve a user are the
  backfill's existence probe (`PipelineRunBackfill:78`) and `StoredObjectDeletionRepository.derivedAction`. So "a node with no
  Output is unreadable" is right, for the state at COMMIT. The plan applies it at the wrong moment (change request 1).
- **Payload history.** `OutputHistoryService.payloadRows` reaches a payload only through a history point of an Output it can
  load. The point cascades with the Output (V115:24), and `purge` removes unreferenced payloads (60 minutes by default,
  `OutputHistoryRetentionConfig:62`). The scope decision is sound.
- **Delete sites.** `outputs` rows go by `deleteOutputsCoreAction` (three callers), `deleteStepsCoreAction`, `removeRootCascadeAction`,
  `PipelineDraftWrites.deleteRoots`, `DataSourceWriteOps.delete`, the teardown and `PipelineDeletion`. Patch sets, proposals and
  MCP go through these. The plan names them all.
- **Late write.** The two production writers are `RunSucceededWritesChain:99,126` and `PipelineRunBackfill:176`. Both take
  `FOR KEY SHARE` first. `hel1629_lock_pipelines` takes `FOR NO KEY UPDATE`, which does not conflict, so D2 and D3 are needed
  and close both orders under READ COMMITTED.
- **Restored Output.** `materializedFor` compares the last success with `output.createdAt`, and `insertOutputs` writes a new
  `created_at`, so `materialized: false` after an Undo is right. `usePipelineDraftUndo` calls `undoPatchSet` directly and clears
  no cache, so D5 is needed.
- **Trigger timing (probe).** Temp tables with a statement-level `AFTER DELETE` trigger of D1's shape
  (`.concertino/scratch/HEL-2272/skeptic-probe.sql`). Output:
  `delete-then-insert | outputs_left 1 | rows_left 0` and `insert-then-delete | outputs_left 1 | rows_left 1`.
- `openspec validate part-delete-removes-saved-rows`: valid.

### Stated selection criterion

For the trigger: "A database trigger on `outputs` (migration V175) does it, because some of these deletes are foreign key cascades
with no application code." (proposal.md), and "a source delete's cascade has no application code and cannot see another user's
rows; a later path would be forgotten" (design.md D1).

### Verdict: REFUTE

### Change Requests

1. **D1 deletes rows that a live Output reads, when one draft save replaces an Output on the same node.**
   `DraftSaveTransaction.apply` runs `writes.deleteRemoved(...)` before `writes.insertOutputs(...)`. The trigger fires at the end
   of the `DELETE FROM outputs` statement. The new Output is not inserted yet, so the trigger sees no Output on the node and deletes
   its rows. The save then commits with an Output on that node and no rows. The probe above shows exactly this.
   - It is an ordinary action, and the server tells users to do it: `DraftDiff.scala:341` answers "an Output cannot move to
     another node or root; remove it and add a new one", and line 339 refuses a change of kind. So "make this table a chart" is
     remove plus add on the same node in one save.
   - Today the new Output shows the node's rows at once, because it reads the node and the rows are still there. After this
     change it is empty until the next run (a draft save starts no backfill). This breaks acceptance criterion 3. The owner's
     ruling is about an Output restored by Undo and does not cover it.
   - The Undo of such a save goes through the same transaction and loses the rows a second time.
   - The spec delta has the same gap. "When an Output is deleted ... and no other Output remains on its node" does not say when
     that is judged.

   Required: decide on the Outputs that exist when the transaction ends, not when the statement ends. Two ways, for the planner
   to weigh: insert the new Outputs before the removed ones are deleted in `apply` (check positions, `DraftHookPoint` order and
   `DraftSaveFaultSpec`), or a deferred constraint trigger (row level, so no transition table; a slow delete then runs inside
   COMMIT). If you choose the order in the application, state in D1 that the trigger judges per statement and that every
   transaction that both deletes and creates Outputs must create first. Also:
   - say in the requirement that the check is made at the end of the transaction, and add a scenario for a replaced Output;
   - add to task 1.1: a save that removes a node's only Output and adds another on the same step, and the same on a root. The rows
     stay and the new Output returns them. Then the Undo of that save: the restored Output returns them too;
   - add the matching mutation to task 2.5 (the old order, or the trigger not deferred).

2. **The lock spec would contradict itself after archive.** `openspec/specs/pipeline-definition-lock-protocol/spec.md`, requirement
   "G2 no deadlock with the system lock order", says the save and every writer that takes the pipeline-row lock SHALL take it
   `FOR NO KEY UPDATE`, through `hel1629_lock_pipelines`. The delta only ADDS a requirement that says some of these writers take
   `FOR UPDATE` through another function. Add a MODIFIED version of G2 (full text) that names both strengths and functions.

### Non-blocking notes

- **Deadlock argument (Risks).** It covers only the snapshot transaction. `FOR UPDATE` now also conflicts with every implicit
  `FOR KEY SHARE` taken by a child insert: `pipeline_runs`, `pipeline_auto_run_debounce`, `binary_refs`,
  `resource_folder_assignments`, `pipeline_schedules`. I found no cycle. `binary_refs` is the one to state: one row
  key-shares the pipeline and then the step, in the order its foreign keys were created (V94:425, 426), which matches the
  delete's order. Write that list into the design and add a run's `binary_refs` write to the deadlock specs.
- **The backfill's existence probe is missing from the reader table.** It matters: after an Output delete, a new Output created on
  that node through `POST /outputs` or a patch set no longer finds rows, so the backfill evaluates the node again, against
  live sources and any AI step on its path. That is correct, but it is a new cost. Say so in D1, and in the list for the driver.
- **D4 measures on loopback.** The snapshot insert sends one statement per row, so in production, with a network hop per row, a
  100,000-row write takes much longer than here, and a step or Output delete now waits for it while it holds panel and
  dashboard locks. A pipeline delete already does. Record the number of statements next to the time, and tell the driver that
  the wait in production is not measured. A delete that passes the 20 s request timeout can still commit afterwards.
- **"A restored Output has no panels" (D5)** is true for the draft Undo only. A patch-set Undo of a step delete recreates panels
  (`PatchSetUndoRestorers.restoreBoundOutputs`), under new ids, so it shows "not run yet" today as well. State the difference.
- **D3 skip path.** When a node is skipped, the run chain should also skip `committedSchemas` for it, and the backfill its schema
  refresh. Both match no row today, so this is only tidiness.
