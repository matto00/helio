## Context

`node_snapshots` holds the latest saved rows per pipeline node. It has no foreign key (V94:263-276, V98:130-141): a key would
make the table reachable from `users`, and the specs' `TRUNCATE users RESTART IDENTITY CASCADE` would then need ownership of
its sequence. So deleting the rows is the application's job, and nothing does it.

Facts read at main 20e0bbe36:

- Pipelines are deleted in two places: `PipelineWriteOps.delete` and `WorkspaceTeardownRepository.planAndExecute`. The route,
  the patch-set apply, undo and rollback (`PatchSetApplyForward`, `PatchSetUndoService`, `PatchSetApplyRollback`) and the
  proposal paths (`PipelineProposalService`, `ProposalCreateOps`) all use `PipelineService.delete`, so the first.
- No parent object cascades into `pipelines`: `pipelines.owner_id` is a plain reference (V32), and a data source delete that
  would remove the last root is refused (V99/V100). The app has no user delete. Two dev tools delete pipelines by SQL.
- Both sites run under `withUserContext`. The `node_snapshots` policies call `helio_can_access_pipeline(pipeline_id)`, which is
  false once the pipeline row is gone. A delete issued after it removes nothing and raises no error. A superuser hides this.
- That function also admits every GRANTEE, viewers included, so a snapshot delete by a raw pipeline id succeeds for a grantee.
  The `FOR UPDATE` in D1 does not: it also applies the owner-only `pipelines_update` policy (V39) and locks 0 rows for a grantee.
  What keeps a grantee out is therefore using only the LOCKED ids; the explicit owner filter is a second layer, and the only one
  on a connection that bypasses RLS.
- The run's snapshot write starts with `runGuardAction`: pipeline row `FOR KEY SHARE`, then the run row; it fails when the run
  is gone. The backfill's guard (`PipelineWriteAccess.requireAction`) is a plain read with no lock.
- The teardown's lock (3), `hel1629_lock_pipelines`, takes `FOR NO KEY UPDATE`. That does NOT conflict with `FOR KEY SHARE`, so
  it does not hold a run's write off.

## Goals / Non-Goals

**Goals:** ticket criteria 1 to 5. **Non-Goals:** see proposal.md.

## Decisions

### D1. One helper deletes pipelines, and both sites use it

`PipelineDeletion.deleteOwnedAction(pipelineIds, ownerId): DBIO[Int]` in `infrastructure/persistence/pipelines`. It runs inside
the caller's transaction, after the caller's existing panel and pipeline locks, and does three statements:

1. `SELECT id FROM pipelines WHERE id = ANY(ids) AND owner_id = owner ORDER BY id FOR UPDATE`;
2. `DELETE FROM node_snapshots WHERE pipeline_id = ANY(locked ids)`;
3. `DELETE FROM pipelines WHERE id = ANY(locked ids)`, whose count it returns.

Only ids that step 1 returned are used in steps 2 and 3. So a grantee, whom RLS would let delete the rows by raw id, deletes
nothing.
An empty id list runs no statement.

Alternatives refused: a foreign key (V94, V98); a `BEFORE DELETE` trigger (a migration, and it cannot take the lock of step 1
before the rows are deleted without the same reasoning, now hidden in SQL); deleting the rows on the privileged pool (another
connection, so not the same transaction).

### D2. The late write is closed by the row lock, not by the order alone

Without step 1: the delete removes the rows, a run then passes its guard, inserts and commits, and the pipeline delete
succeeds. The new rows stay. With step 1, under READ COMMITTED:

- the write came first: it holds `FOR KEY SHARE`, step 1 waits, and step 2 starts after its commit and sees its rows;
- the delete came first: the write waits at `FOR KEY SHARE`, then finds no run row (or no pipeline) and writes nothing.

`DbContext` sets no isolation level, and the only code that raises it is a read-only export (`PipelineRepository:138`).

### D3. The backfill locks before it checks

`PipelineWriteAccess.requireLockedAction` takes the pipeline row `FOR KEY SHARE` and then runs `requireAction`. Only the
backfill uses it. The other callers already hold lock (3). When the pipeline is gone, the guard fails the transaction with
`PipelineWriteAccessRevoked(PipelineGone)`, and the backfill's existing `.recover` logs it. `FOR KEY SHARE` does not conflict
with lock (3), so a draft save and a backfill still do not wait for each other.

### D4. Lock order

Unchanged: panels (and dashboards), then pipelines by id, then dependent rows. Step 1 sits where the pipeline `DELETE` took the
same lock until now, only earlier than the snapshot rows. A run writes in the same order: pipeline row, run row, snapshot rows,
history rows. The draft save and the root removal delete snapshots after lock (3). In the teardown, step 1 strengthens rows this
transaction already holds `FOR NO KEY UPDATE`, as its pipeline `DELETE` did before.

### D5. Cost of the delete

`idx_node_snapshots_pipeline_id` finds the rows. The RLS policy calls a plpgsql function once per row, so the cost grows with
the row count. One node holds at most 100,000 rows, and a run's total is bounded by `RunLimits.MaxPostWalkCells`. The executor
measures the delete under the non-superuser role at 100,000 and 500,000 rows, plus one teardown of several pipelines, and records
it in `evidence/`. (A design-gate probe on a simplified schema took 0.33 s and 1.78 s: an indication, not the measurement.) The server's
request timeout is 20 s. **If 500,000 rows take more than 10 s, stop and escalate**: the remedy needs a migration.

Measured (lane database, non-superuser table owner, three runs each, `evidence/delete-timing.txt`): the snapshot delete took
0.36 to 0.43 s for 100,000 rows, 2.0 to 2.3 s for 500,000 rows of one pipeline, and 2.2 to 2.3 s for a teardown of five
pipelines holding 500,000 rows. Under the limit.

### D6. The dev tools

`userCleanupCore.cjs`: just before the `pipelines` entry of the owned-table deletes, so after the panel and dashboard
deletes (the app's lock order; locking the pipelines first could deadlock with an app delete by the same user), lock the
doomed users' pipelines `FOR UPDATE` in id order, then delete their `node_snapshots` rows.
`scripts/dev-data/sql.cjs`: after the ownership checks, delete `node_snapshots` rows of every reached pipeline. Both run as a
superuser in one transaction, by exact id. `sql.cjs` runs at REPEATABLE READ, so rows a run commits while it waits for the pipeline
lock are outside its snapshot and can stay; the docs state that limit (stop the run's backend first). `docs/dev-data-teardown.md` loses its "left behind" line.

### D7. Rows left behind earlier: a proposal, not a change

`leftover-rows-cleanup.md` in this change holds a read-only count query and a proposal with measured time and locks. The query
must run with row security bypassed (`SET ROLE helio_privileged` in a read-only transaction): as the plain `helio` role FORCE
RLS answers 0, which looks like good news and is not. For the same reason a cleanup in a Flyway migration would delete nothing
unless it lifted FORCE. The timing is measured on synthetic rows in the lane database.

### D8. A run whose pipeline is deleted under it

`pipeline-run-reaper` and `LateFinisherDeleteAfterWonSpec` recorded that node snapshots committed before a pipeline
deletion remain. That was the leftover this ticket removes, so the requirement and the spec now expect none. The
HEL-1564 ruling is about the run's answer (success and one `succeeded` when its own write had won) and is unchanged.
Write-back dataset rows belong to the dataset and still remain.

## Neighbouring tables (criterion 3)

Confirmed against the migrated schema (`evidence/neighbouring-tables.txt`) and the code.

| Table or store                              | Link to the pipeline                 | On delete                                                             |
| ------------------------------------------- | ------------------------------------ | --------------------------------------------------------------------- |
| `node_payload_history`                      | FK `pipeline_id` CASCADE (V116)      | covered; a late insert fails on the key                               |
| `output_snapshot_history`                   | FK `output_id` CASCADE (V115)        | covered through `outputs`; its `pipeline_id` column has no key        |
| `output_insights`                           | FK `output_id` CASCADE (V145)        | covered through `outputs`; its `pipeline_id` column has no key        |
| `alert_rules`, `alert_events`               | FK `target_output_id` CASCADE (V94)  | covered                                                               |
| `binary_refs`                               | FK `pipeline_id` CASCADE (V94)       | covered; same                                                         |
| `pipeline_runs`, `pipeline_run_assertions`  | FK CASCADE (V24, V84)                | covered                                                               |
| `pipeline_schedules`, `pipeline_auto_run_debounce`, `resource_folder_assignments` | FK CASCADE (V62, V110, V158) | covered; they hold no rows of data |
| `dataset_rows`                              | none: a write-back fills a dataset   | not covered, by design: the rows belong to the dataset and outlive it |
| `PipelineRunCache` (memory)                 | `pipelineId` per entry               | not covered: no eviction, an entry (with rows) lives until restart. Its only writer is `SparkJobSubmitter.submit`, which has no caller, so it is empty today; the status route 404s once the pipeline is gone |
| stored files                                | none                                 | a pipeline delete removes no file: files belong to sources, uploads and forms. A saved row quoting a key deferred that file's deletion (`StoredObjectDeletionRepository.classify`); removing the rows releases it |
| `resource_permissions`                      | no FK                                | not covered: grants only, no saved data                               |
| `api_tokens.scoped_pipeline_ids`, `audit_events` | no FK                           | not covered: ids and events, no rows                                  |
| `patch_set_applications`                    | no FK, `edits` may name the pipeline | not covered: stored edits and prior definitions                       |
| assistant and authoring conversations       | no FK                                | not covered: a transcript can quote row values the workspace context or a tool gave it; it belongs to the conversation |

## Measured but not fixed here

Saved rows stay under a pipeline that STAYS after:

- (a) a step delete: confirmed by probe, 1 row left (`evidence/leftover-under-kept-pipelines.txt`);
- (b) an Output delete: confirmed by the same probe (the node stays, so its rows do);
- (c) a data source delete that takes one of several roots: confirmed by the same probe;
- (d) a draft save that removes steps under a root it keeps: by code, `PipelineDraftWrites.deleteRemoved` calls
  `deleteStepsCoreAction`, which deletes no `node_snapshots`, and `deleteRoots` covers removed roots only.

They keep their `pipeline_id`, so this change's helper removes them when the pipeline goes. A backfill or run that writes
after such a delete is the same case.

## Risks / Trade-offs

- [A long snapshot insert makes the delete wait] → already so today: the pipeline `DELETE` conflicts with the same lock.
- [A big delete holds the panel and dashboard locks for longer] → measured in D5.
- [A third delete site is added later without the helper] → a guard spec over the main Scala sources. Outside the helper's file it
  flags (a) raw SQL `DELETE FROM pipelines`, any case, spacing or `public.` prefix, and (b) `.delete` on a chain that starts at a
  `PipelineTable` query, directly or through a `val` in the same file (today's `owned.delete`). The query handle names are
  collected over all sources (`pipelinesTable` is declared in `PipelineRepository`, used in its ops traits;
  `PipelineDraftWrites` calls its own `pipelines`). Its scanner is a function over text, so the spec also feeds it those
  forms and expects a hit on each. A query passed between files escapes it.
- [The late-write test could pass without the lock] → in the delete-first order the delete is parked after its pipeline
  `DELETE`, its last statement, so a later step cannot clean up what an unguarded write inserted.

## Rollback

Revert the commit. There is no migration and no data change.

## Gate-Chain Implications Checklist

`.husky/pre-commit` runs `e2e/support/userCleanup.selftest.mjs`, which imports `userCleanupCore.cjs` and the cases in
`userCleanup-selftest/`. This change edits those two, not the hook and not the selftest entry file.

- **What does it execute?** The selftest builds SQL strings and checks them. It opens no connection and runs no SQL.
- **What environment does it inherit, and from where?** The hook's Node environment. The core reads none of it, except values
  passed to `resolveUploadsRoot`.
- **Does it write anything outside its own sandbox?** No.
- **Does it behave differently from a linked worktree than from a main checkout?** No: it uses relative imports only.
- **What happens on its first run?** The same as on every run; it keeps no state.
