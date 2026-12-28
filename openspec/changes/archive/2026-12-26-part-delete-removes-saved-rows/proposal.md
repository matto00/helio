## Why

Deleting a step, an Output, or a source that feeds one of several roots leaves the rows its runs saved in `node_snapshots`.
Nobody can see them, and they stay until the whole pipeline is deleted. The user believes the data is gone.

## What Changes

- When a transaction leaves a node without an Output, by any path, the node's saved rows go in that transaction. A deferred
  database trigger on `outputs` (migration V174) does it, because some of these deletes are foreign key cascades with no application code.
- Every transaction that deletes Outputs, steps or roots locks the pipeline row `FOR UPDATE`, as a pipeline delete does. A run
  or a backfill then either finishes first, or waits.
- A run and a backfill check, under that lock, that an Output is still on the node. If none is, they write nothing for it.
- A run writes saved rows with one statement per batch instead of one per row, so a waiting delete waits less.
- After an Undo of a draft save, a restored Output has no saved rows until the next run, and the editor says so.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `node-snapshot-persistence`: rows go with the last Output of their node, and a late write cannot bring them back.
- `pipeline-definition-lock-protocol`: writers that delete Outputs, steps or roots take the pipeline row `FOR UPDATE`.
- `pipeline-draft-save`: Undo restores definitions, not saved rows.

## Impact

- Migration V174. Backend: `infrastructure/persistence/{pipelines,sources,workspace}`, `services/pipelines`.
- Frontend: the live Output column. Docs: `docs/live-draft-preview.md`.
- No API or schema change.

## Non-goals

- Rows left behind by earlier deletes, including rows on a node whose last Output went before this change.
- `node_payload_history` (design.md, "Neighbouring tables").
- Refilling an Output after an Undo (owner ruling).
