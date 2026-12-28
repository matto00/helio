## Context

Facts read at main 92dcc42bf:

- `node_snapshots` rows are keyed by pipeline and step id, or by root id when the node is a root. No foreign key (V94, V98).
- Rows are written in two places, both only for a node with an Output: the run's success chain (`RunSucceededWritesChain`) and
  the Output backfill (`PipelineRunBackfill`).
- Every reader starts from an Output and reads that Output's node (table below). So a node without an Output is unreadable.
- Outputs are deleted by: `deleteOutputsCoreAction` (route delete, patch-set undo, draft save), step deletes (cascade), root
  removals (cascade), a source delete (cascade source -> root -> steps -> Outputs) and a pipeline delete.
- A source delete runs in the source owner's user context and can cascade into a pipeline another user owns. The
  `node_snapshots` policies hide that pipeline's rows, so a plain `DELETE` there would match nothing and raise no error.
- These deletes hold lock (3), `hel1629_lock_pipelines`, `FOR NO KEY UPDATE`. A run's or backfill's snapshot transaction holds
  the pipeline row `FOR KEY SHARE`. The two do not conflict, so a run can write rows back after the delete. That includes the
  root removal, which does clean up today.
- The run's history insert (`output_snapshot_history.output_id`) fails on its key when an Output went meanwhile, and rolls the
  node's write back. The backfill inserts no history, so it has no such accident.
- Undo of a draft save (`DraftRestore`) recreates steps and Outputs under their original ids. `insertOutputs` gives them a new
  `created_at`, so `OutputRowReads.materializedFor` answers `materialized: false` when the node has no rows.

## Goals / Non-Goals

**Goals:** the ticket's four criteria. **Non-Goals:** see proposal.md.

## Decisions

### D1. "Unreadable" means no Output is on the node when the transaction ends, and a deferred trigger enforces it

V174 adds a constraint trigger on `outputs`: `AFTER DELETE`, `DEFERRABLE INITIALLY DEFERRED`, `FOR EACH ROW`. It runs at commit,
inside the transaction. When no Output is on the deleted Output's node, it deletes that node's `node_snapshots` rows. The
function has V122's shape: `SECURITY DEFINER`, owned by `helio_privileged`, a fixed `search_path`, `SET row_security = off`, the
transient `CREATE` bracket, explicit grants, no `EXCEPTION` block; the trigger is `ENABLE ALWAYS`.

- **It must be deferred.** A draft save deletes the removed Outputs before it inserts the new ones, and "remove it and add a new
  one" on the same node is how a user changes an Output's kind (`DraftDiff`). Judged after the `DELETE` statement, the new Output
  would lose its rows (design-gate probe). Judged at commit, the rows stay. The same holds for the Undo of such a save.
- A deferred trigger must be a row trigger, so it runs once per deleted Output. A second Output of the same node finds no rows.
  Each run is one index lookup on `outputs` and one on `node_snapshots`.
- It touches only nodes of Outputs this transaction deleted. It never sweeps other unreadable nodes, so it does not clean up
  rows that were left behind earlier.
- Step-bound and root-bound nodes use separate statements, so each can use its own partial unique index
  (`idx_node_snapshots_keyed_unique`, `idx_node_snapshots_root_unique`).
- Its statements take a new snapshot, so they see rows a run committed while the delete waited for D2's lock.
- After an Output delete, a new Output created on that node through the API or a patch set finds no rows, so its backfill
  evaluates the node, including an AI step on its path. Until now it showed the old rows. This is a new cost, and correct.

Alternatives refused: deleting in each application path (a source delete's cascade has no application code and cannot see
another user's rows; a later path would be forgotten, the reasoning V122 records); inserting before deleting in the draft save (it
fixes one caller and leaves a rule every later caller must know); a sweep of all unreadable nodes of the pipeline (it would
clean up old rows, which is not this ticket). HEL-2265 refused a trigger because the lock must come first; here the application
still takes the lock, before the delete.

The explicit snapshot deletes in `removeRootCascadeAction` and `PipelineDraftWrites.deleteRoots` stay as they are.

### D2. Deletes take the pipeline row `FOR UPDATE`

V174 adds `hel2272_lock_pipelines_for_delete(text[], text[])`: `hel1629_lock_pipelines` with `FOR UPDATE` instead of
`FOR NO KEY UPDATE`, same arguments, order, return value and grants. It is needed as a function because the application pool
locks no row, silently, for an editor or a source owner (V137).

It replaces lock (3) at the sites that can delete an Output: step delete, Output delete (both methods), root removal, source
delete, teardown, and a draft save whose plan removes a step, an Output or a root. Same place in order O*. Every other writer
keeps `FOR NO KEY UPDATE`, so an ordinary save still does not wait for a run.

The draft save knows what it removes only from its plan. It picks the lock from the pre-lock plan. If the plan made under the
locks removes something and the pre-lock plan did not, the save answers 409 `PATCH_SET_STALE`, the existing rule for
`needsAdvisory`. It never upgrades the lock later: after the Outputs lock (5) that could deadlock with a run's history insert.

### D3. A write checks its Outputs under the lock

Both writers use one new write path in the snapshot repository. In the transaction: the existing guard first
(`runGuardAction` or `requireLockedAction`, both `FOR KEY SHARE` on the pipeline row), then read the ids of the Outputs now on
the node, then:

- none: write nothing (no delete, insert, history or payload), log at INFO, commit;
- a call naming neither a step nor a root (no production caller makes one) counts as none: its replace would hit every root;
- some: replace the rows, then insert history only for the Outputs still there.

A skipped node also gets no Output schema update. Which Outputs opted in to payloads is worked out from the Outputs still there, so
no payload is written that nothing links to.

Known limit: a run that skips a node, and then succeeds after the user has undone the save, makes the restored Output answer
`materialized: true` with no rows until the next run. It needs an Undo during a run, shows no wrong data, and is accepted.

Under READ COMMITTED both orders are right. Write first: the delete waits at `FOR UPDATE`, then its trigger sees the committed
rows. Delete first: the write waits at `FOR KEY SHARE`, then reads no Output. The filter on history also stops a run from losing
a whole node because one of its two Outputs was deleted meanwhile.

The plain `overwriteRows` methods stay for specs. The two production writers must not call them; a guard spec checks this.

### D4. Cost and lock time

The trigger bypasses row-level security, so it has no per-row policy call.

A delete can now wait for a run that is writing a node, while it holds the panel locks. Today the write sends one `INSERT` per
row, so a 100,000-row node (the per-node cap) needs 100,000 round trips, and on a production network that is far longer than on
this machine. So the write sends one `INSERT ... SELECT ... FROM unnest(...)` per existing batch (200 rows or about 1 MB): at most
about 500 statements for 100,000 narrow rows. The batches, the one-batch-at-a-time rendering (HEL-1660, HEL-1679) and the stored
rows do not change.

The executor measures, under the non-superuser role: the delete of an Output whose node has 100,000 rows; a source delete reaching 5
nodes with 500,000 rows; and the longest wait, a delete that starts while a run is writing a 100,000-row node, before and after the
batch change, with the statement count. The request timeout is 20 s; a delete that passes it can still commit. **If a delete or
that wait takes more than 10 s on this machine, stop and escalate.** The wait in production is not measured, and the PR says so.

### D5. What the user sees after an Undo

Owner ruling: the restored Output stays empty until the next run, and nothing refills it. Four places in the editor need it:

- `useSavedOutputRows` caches rows per Output id. The draft Undo calls the service directly, which does not fire
  `subscribeOutputRefresh`, so a cached read could show rows that are gone. The draft Undo clears that cache.
- The history cache (`outputHistoryCache`) is kept for the page lifetime, and the Output's history points went with it. The
  live column's "same as last run", the metric comparison and the compare overlay would use deleted points. The draft Undo
  calls `forgetHistories()`: every cached value is dropped (`invalidateHistory` keeps the last value on purpose) and mounted
  consumers read again, so an Output the save did not touch gets its baseline back. A mounted `useOutputHistory` learns of it
  through `getForgottenCount`, one of its load effect's dependencies. Sign-out does not change that count.
- `LiveOutputBody` draws an empty result for a saved read with no rows, even when the server says `materialized: false`. It
  then shows its existing text "No saved data yet. Save & run to populate it."
- `LiveOutputColumn` then shows no caption, note or "saved"/"stale" marker: each would say the column shows the last run.

The last two apply only when the server answers `materialized: false`. A failed saved read, and an Output the draft created
(never read), keep their captions as before; an existing spec asserts the second.

The Output editor sheet already has its own never-run text (`viewerCopy.outputNeverRun`). A dashboard panel says "Not run yet",
but an Output restored by a draft Undo has no panels. (A patch-set Undo of a step delete recreates panels under new ids; they
show "Not run yet" today too.) The "Saved." message and "Undone." do not mention rows. They stay as they are.

## Who reads the rows

The executor confirms each row of both tables against the code and records it in `evidence/readers.txt`.

| Reader | How it finds the rows |
| --- | --- |
| Output rows, filter capabilities, distinct values (`OutputRowReads`, `OutputRowsQuery`, `OutputFilteredMetric`, `OutputControlsValidator`) | the Output's node |
| Dashboard panels, public dashboards, panel status and capability | the panel's Output |
| Insights, ask, workspace context, provenance | an Output's node |
| MCP tools | the same HTTP routes |
| Step previews, draft previews | none: they evaluate the pipeline |
| Assertions, alerts | none: they use the run's rows in memory |
| Another pipeline | none: a root is a data source, never an Output |
| Backfill's existence probe (`PipelineRunBackfill`) | an Output's node; decides whether to evaluate it (D1, last point) |
| Stored-object deletion (`classify`) | scans all rows for file keys; fewer rows only release a file sooner |

## Neighbouring tables

| Table | On these deletes | In scope |
| --- | --- | --- |
| `node_snapshots` | D1 | yes |
| `output_snapshot_history`, `output_insights`, `alert_rules`, `alert_events` | cascade with the Output (V115, V145, V94) | already covered |
| `binary_refs` | cascade with the step or root; an Output delete leaves them: they describe the trunk's last node, not an Output | already covered; no row data |
| `node_payload_history` (opt-in full rows) | not at once. The history point that links it goes with the Output, so nothing can read it, and the retention pass deletes unlinked payloads (default every 60 minutes) | no: deleting them here needs the retention pass's advisory lock (HEL-1333). Reported to the driver |
| `dataset_rows` | belong to the dataset | no |

## Risks / Trade-offs

- [A delete now waits for a run that is writing a node] -> needed for criterion 2; measured in D4.
- [`FOR UPDATE` also blocks inserts of child rows, such as a new run, for the length of the delete] -> as in HEL-2265; measured.
- [A new deadlock] -> a snapshot transaction holds the pipeline row and never waits for a panel, dashboard, source or advisory
  lock, so it cannot be part of a cycle with a delete waiting at (3). `FOR UPDATE` also conflicts with the implicit key-share of
  child inserts: `pipeline_runs`, `pipeline_auto_run_debounce`, `resource_folder_assignments`, `pipeline_schedules` and
  `binary_refs`. A `binary_refs` row key-shares the pipeline, then the step (V94), the delete's own order. A run's `binary_refs`
  write joins the deadlock specs; the existing ones must stay green.
- [A new Output-deleting path takes the weaker lock] -> the trigger still deletes the rows; only the late-write protection is
  missing. The lock-site list in `PipelineDefinitionLocks` names which sites delete.
- [During the rollout an old instance is still running] -> it writes without the check of D3. Rows it writes back in that window
  stay, as before this change.
- [Merges before this one: HEL-606 edits `DataSourceWriteOps.scala`] -> merge main late and re-run the source delete specs.

## Rollback

Revert the commit in a new migration that drops the trigger and the function. V174 changes no data when it is applied.

## Migration

V174 must reach main after V171, V172 and V173. Re-check `origin/main` right before the merge.
