## Skeptic Report: design gate (round 2, skeptic-design-2.md)

Reviewed at 92dcc42bf55baaf23b767e3e7d27f3cdebdd0295 (the plan is untracked in the worktree). `prior-reports.sh`: `READY count=1`.

### What I verified (with evidence)

- **Who reads the rows (checked again, from the code).** I grepped every call in `backend/src/main/scala` of `listRows`,
  `listRowsPaged`, `listFieldCells`, `hasAnyRow`, `countRows`, `distinctValueCountCapped` and `topDistinctValues`, and every
  `node_snapshots` statement. Every call passes the node of a loaded Output (`output.node...` or `insight.node...`), except the
  backfill's existence probe (`PipelineRunBackfill:78`), which runs for an Output just created or edited. The one table-wide read is
  `StoredObjectDeletionRepository.derivedAction`, a holder check on file keys. A pipeline root is a `data_sources` row
  (V98), so no pipeline reads another's Output. Both tables in design.md match this. "No Output on the node at commit means
  unreadable" holds.
- **An Output cannot leave its node without a DELETE.** No statement updates `outputs.node_step_id` or `outputs.root_id` after
  V98. `DraftDiff:339-341` refuses a move or a change of kind. A step that is moved or promoted keeps its id, and step rows are
  keyed by step id. So an `AFTER DELETE` trigger sees every case.
- **Deferred trigger (probe on real PostgreSQL, temp tables, lane database).** A constraint trigger of D1's shape, `ENABLE ALWAYS`,
  with the root, step, Output cascade. Delete then insert on the same step and on the same root, in one transaction: rows kept. One
  of two Outputs deleted: rows kept. Root deleted by cascade: rows still there inside the transaction, gone after COMMIT, and the
  other root's rows untouched.
- **Late write.** `runGuardAction` and `requireLockedAction` both start with `FOR KEY SHARE` on the pipeline row, which conflicts with
  `FOR UPDATE`. An Output insert needs a key share on the same row, so no Output can appear on or leave the node between the
  trigger's check, or D3's check, and the commit.
- **Delete sites.** `deleteOutputsCoreAction`, `deleteStepsCoreAction`, `removeRootCascadeAction`, `deleteRoots`,
  `DataSourceWriteOps.delete`, the teardown and `PipelineDeletion`. D2 names each one that can delete an Output in a pipeline that stays.
- **The draft save's lock choice.** `DraftPlan.removesAnything` exists (`DraftDiff:60`), and `DraftSaveTransaction.run` already
  answers `staleError` when the plan under the locks needs a lock the first plan did not. D2 fits that rule. An Undo uses the same path.
- **Deadlocks.** I looked for a transaction that holds one pipeline row and waits for a second. Debounce arming, run admission, run
  guard and folder assignment each touch one pipeline. Run admission takes the key share before its advisory lock, and no
  delete takes that lock. I found no cycle.
- **Restored Output.** `insertOutputs` writes a new `created_at`, and `materializedFor` answers true whenever rows exist. So a
  replaced Output and its Undo return the kept rows, and an emptied node answers `materialized: false`.
- **Frontend.** `usePipelineDraftUndo` calls `undoPatchSet` directly, `SavedRowsState` does not carry `materialized`, and
  `LiveOutputBody` already has the text D5 quotes. D5 is needed and enough for the live column.
- **Batch insert (D4).** The code sends one `INSERT` per row (`NodeSnapshotRepository:128-139`). The batch limits (200 rows, 1 MB) and
  the rendering of one batch at a time are as described.
- V174 is free: V171, V172 and V173 are in other worktrees. `openspec validate part-delete-removes-saved-rows`: valid.

### Stated selection criterion

For the trigger: "A deferred database trigger on `outputs` (migration V174) does it, because some of these deletes are foreign key
cascades with no application code." (proposal.md), and "a source delete's cascade has no application code and cannot see
another user's rows; a later path would be forgotten, the reasoning V122 records" (design.md D1). For deferred: "Judged after the
`DELETE` statement, the new Output would lose its rows (design-gate probe). Judged at commit, the rows stay." (design.md D1).

### Prior change requests

- skeptic-design-1.md #1: "**D1 deletes rows that a live Output reads, when one draft save replaces an Output on the same node.**"
  - "decide on the Outputs that exist when the transaction ends, not when the statement ends. Two ways, for the planner to weigh:
    insert the new Outputs before the removed ones are deleted in `apply` [...], or a deferred constraint trigger": RESOLVED. D1 is a
    `DEFERRABLE INITIALLY DEFERRED` row-level constraint trigger, confirmed by the probe above. The other way is weighed and refused with a reason.
  - "say in the requirement that the check is made at the end of the transaction, and add a scenario for a replaced Output": RESOLVED.
    `specs/node-snapshot-persistence/spec.md`, "when the transaction ends" and scenario "One save replaces the node's Output".
  - "add to task 1.1: a save that removes a node's only Output and adds another on the same step, and the same on a root. The rows stay
    and the new Output returns them. Then the Undo of that save: the restored Output returns them too": RESOLVED (task 1.1, last sentence).
  - "add the matching mutation to task 2.5 (the old order, or the trigger not deferred)": RESOLVED (now task 2.6, "trigger not deferred").
- skeptic-design-1.md #2: "**The lock spec would contradict itself after archive.** [...] Add a MODIFIED version of G2 (full text) that
  names both strengths and functions.": RESOLVED. The delta has the full G2 text with both functions, and differs from the current
  requirement only in the pipeline-row clause. No other requirement in that spec names a lock strength for the pipeline row.

### Criterion drift

Unchanged for the choice of a trigger. "Judged at commit" is added, in answer to change request 1: refinement.

D4's batch insert is a new decision. It is in scope: the ticket's scope says the delete "must stay fast and hold no lock for long", and
D2 makes a delete wait for that write.

### Verdict: CONFIRM

### Non-blocking notes

- **Undo during a run.** A run skips the node because its Output is gone, the user undoes the save, and then the same run succeeds. The
  restored Output's `created_at` is before that success, so `materializedFor` answers true with no rows, and the editor shows an
  empty result. A new Output made during a run already has this window today. The delta's words "SHALL answer `materialized: false`
  until a later run succeeds" and "never show an empty result" are stricter than what is built. Say "until a run that started
  after the Undo succeeds" and name the window as a known limit, or close it. Do not leave the spec claiming more than the code does.
- **Payload under D3.** Work out the opted-in set after the Outputs are filtered. If the opted-in Output is the one that went, the run
  should write no `node_payload_history` row. Otherwise it writes full rows with nothing linked to them, until the retention pass.
- **Header of V174.** Say that a later migration which deletes `outputs` rows and then alters `outputs` in the same transaction fails
  with "pending trigger events" unless it runs `SET CONSTRAINTS ALL IMMEDIATE` first. Also list the grants the function needs:
  `SELECT` on `outputs`; `SELECT, DELETE` on `node_snapshots`.
- **Where the time goes.** The row delete now runs inside COMMIT. Measure the whole request in 3.1, not the DELETE statement.
- **Comments.** `PipelineDefinitionLocks` (the O* text and `lockPipelines`) and `LockSite.SavePipeline` say `FOR NO KEY UPDATE`. Task 3.3
  names only the comments about leftover rows, so update these too.
