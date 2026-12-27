## 1. Red first (on unchanged main code; raw output saved to `evidence/red-*.txt` and committed)

- [x] 1.1 `PartDeleteSnapshotRowsSpec` (non-superuser app role): step delete with a side branch, Output delete, source delete of one of several roots in a pipeline another user owns, draft save that removes a step and one that removes only an Output. Each leaves no row of an emptied node. Guards: a second Output on the node keeps the rows; other nodes and pipelines keep theirs; rolled-back delete keeps them; rows of an untouched node without an Output (an old leftover) stay. A save that removes a node's only Output and adds another on the same step, and the same on a root: the rows stay and the new Output returns them; after its Undo the restored Output returns them too (green on main: these are guards, shown failable in 2.6)
- [x] 1.2 `PartDeleteLateWriteRaceSpec`: the real run write and the real backfill write against Output delete, step delete, root removal, source delete and a removing draft save, in both orders, without sleeps (model: `PipelineDeleteLateWriteRaceSpec`). One case each for the run and backfill where one of two Outputs goes. Add a run's `binary_refs` write to the deadlock specs
- [x] 1.3 Undo: after a save that removed an Output with rows, Undo answers no items and `materialized: false`, and the next run fills it
- [x] 1.4 Frontend jest: live column with `materialized: false`; the draft Undo clears cached saved rows

## 2. Fix

- [x] 2.1 V174: trigger (D1) and lock function (D2). Migration spec as a role without BYPASSRLS: owner, grants, `row_security`, sites with both node kinds. The V174 header states the grants, and the hazard for later migrations: a pending deferred trigger event on `outputs` makes `ALTER TABLE` fail in the same transaction
- [x] 2.2 Lock sites (D2), including the draft save's plan choice and its 409
- [x] 2.3 One write path that checks Outputs (D3), used by both writers; guard spec that they use no other
- [x] 2.4 One insert statement per batch (D4); the existing batch and rendering specs stay green; a spec counts statements and compares the stored rows, special characters included
- [x] 2.5 Frontend (D5)
- [x] 2.6 Mutations, each recorded with its raw output: no trigger; trigger not deferred (the replaced-Output guard goes red); trigger without the remaining-Output check; `FOR NO KEY UPDATE` at a delete site; no Output check in the write path; trigger function owned by the migrating role; draft save choosing the weak lock
- [x] 2.7 Existing lock, deadlock, race, teardown, reaper and undo specs stay green. State which were run

## 3. Evidence and docs

- [x] 3.1 Measure D4 through COMMIT, where the row delete now runs, and the whole request once under the non-superuser role; commands and raw output in `evidence/`. More than 10 s: stop and escalate
- [x] 3.2 Confirm both tables in design.md against the code (`evidence/readers.txt`)
- [x] 3.3 `docs/live-draft-preview.md` 8.3.1 (lock (3)) and 8.5 (Undo and rows); correct the `FOR NO KEY UPDATE` comments on `PipelineDefinitionLocks` and its `LockSite`s, and comments that say a step or Output delete leaves rows

## 4. Verification

- [x] 4.1 Backend specs for every touched area, frontend jest, lint, typecheck, format, `openspec validate`
- [x] 4.2 In the running app: remove a step with an Output (no panel), Save & run, Undo; record what the messages and the Output say

## Standing Constraints

- [C1] Every race test decides on the `node_snapshots` count after both sides finish; red and mutation evidence shows that count, never a timeout or a missing interleave.
- [C2] No clean-up of rows left behind earlier, and no query against production.

## 5. Review changes (evaluation-1.md)

- [x] 5.1 The draft Undo forgets cached Output history; an untouched Output gets its baseline back (red first: `evidence/red-frontend-review-1.txt`)
- [x] 5.2 No caption, note or marker over "No saved data yet" when the server answers `materialized: false` (same red file)
- [x] 5.3 `PipelineDeleteLateWriteRaceSpec` races `replaceForOutputs`; short comment on the backfill delete-first case
