## Why

Deleting a pipeline leaves every row its runs saved in `node_snapshots`. The user believes the data is gone; it is not.
The table has no foreign key on purpose (V94, V98), so the application must delete the rows, and neither delete path does.

## What Changes

- Both application paths that delete pipelines (`PipelineRepository.delete`, and the tag teardown) delete the pipelines'
  saved rows in the same transaction, through one shared helper.
- The helper locks the pipeline rows `FOR UPDATE` first, so a run or a backfill that is still writing either commits before
  the rows are deleted or finds the pipeline gone and writes nothing.
- The backfill write takes the pipeline row `FOR KEY SHARE` before it checks access. Today it takes no lock.
- The two dev tools that delete pipelines by SQL (`e2e/support/userCleanupCore.cjs`, `scripts/dev-data/sql.cjs`) delete the
  saved rows too.
- The owner gets a read-only count query and a cleanup proposal for rows left behind earlier. Nothing in this change deletes
  those rows.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `node-snapshot-persistence`: saved rows are deleted with their pipeline, and a late write cannot bring them back.
- `dev-data-teardown`: a deleted pipeline's saved rows go with it.
- `e2e-test-user-cleanup`: a deleted throwaway user's pipelines take their saved rows with them.
- `pipeline-run-reaper`: two scenarios said node snapshots committed before a pipeline deletion remain. They now go with
  the pipeline; write-back dataset rows committed earlier still remain. The run's answer is unchanged.

## Impact

- Backend: `infrastructure/persistence/pipelines`, `infrastructure/persistence/workspace`, `services/pipelines/PipelineRunBackfill`.
- Dev tooling and `docs/dev-data-teardown.md`.
- No API, schema, migration or frontend change.

## Non-goals

- Deleting rows that earlier deletes left behind (the owner decides).
- A foreign key on `node_snapshots` (V94 and V98 record why there is none).
- Saved rows left inside a pipeline that still exists, after a step, an Output or a root goes. See design.md, "Measured but
  not fixed here".
