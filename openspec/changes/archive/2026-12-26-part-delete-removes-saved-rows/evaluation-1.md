## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `8278fc488fdbc513d48ee5732638101d0be89a0b`, against `79437e2f6` (origin/main at the start of the review).
Raw output of my runs: `/home/matt/Development/helio/.concertino/scratch/HEL-2272/eval1/` (outside the worktree).

The deletion, the locks and the checked write are correct. It fails on what the editor says after an Undo (change requests 1
and 2) and on one existing spec that no longer drives the production write (3).

### Phase 1: Spec Review — FAIL

- Criteria 1 to 4 are met in the backend. Every task is ticked and matches the code. C1 and C2 are honoured. No scope creep.
- The owner's ruling (after an Undo, show "not run yet") is only partly met. The live column still compares with a run whose
  history the server deleted, and its fallback view contradicts itself. See change requests 1 and 2.

### Phase 2: Code Review — FAIL (change request 3 only)

Gates, all run by me on the merged commit:

| Gate | Result |
| --- | --- |
| `sbt testFull` | 15864 passed, 0 failed, 26 cancelled (opt-in or gated measurements) |
| `npm test` (root and frontend) | frontend 13995 passed; root passed |
| lint, format:check, typecheck, frontend build | exit 0 |
| schemas, scala-quality, openspec, spec-structure, migration-versions, tokens, credential, temp-dir, repo-integrity, jest-shards | exit 0 |
| `openspec validate --strict` | valid |

My first `npm test` had 3 failures in `run-jest-suites.nested.test.js`. I had set TMPDIR inside a git repo; with it outside,
the run passed.

Checked by reading:

- No Output can move to another node (`DraftDiff` refuses it), so a delete is the only way a node loses its last Output, and
  the trigger on `AFTER DELETE` is enough.
- I found no new deadlock. No transaction holds a pipeline key-share and then waits for a source, panel or advisory lock that
  a delete holds.

### Answers to the four points

**1. Changed existing specs**

| Spec | Still proves the same? |
| --- | --- |
| `LateFinisherSpecBase`, `LateFinisherSeamIsolationSpec`, `InsightRenderGuardsSpec` | Yes. The same hook, moved to the method production calls. |
| `OutputBackfillGrantRecheckSpec` | Yes. Its node `t2` has Outputs, and two guards show that a permitted backfill still writes, so "writes nothing" is not empty. |
| `RunPathHeapSpec` | Yes, and better: its old hook sampled nothing. It is opt-in, so the suite cancels it. I read the executor's run (1 passed at 768 MB) and did not repeat it. |
| `RaceLocks` | Yes. It fires before a pipeline lock of either strength. |
| `PipelineDeleteLateWriteRaceSpec` | Backfill cases: yes. The new Output is needed, or there is no write to race. Run cases: they prove the lock and the guard, but through `overwriteRowsWith`, which production no longer calls. Change request 3. |
| `DraftSaveRootsRaceSpec` | Yes. `FOR UPDATE` alone now holds the root insert off, so one control must remove both locks. The new entry, a save that removes nothing, keeps the proof that the `RootAdd` lock matters alone. |

**2. Source delete.** Both claims are right, and this branch does not change that code.

- `pipeline_steps.parent_step_id` has no `ON DELETE` action. In a rolled-back probe on the lane database, deleting the source of
  one of two roots whose step has a child failed with `pipeline_steps_parent_step_id_fkey`.
- `DataSourceDeleteOps.delete` answers 409 for any reference. The REST route, patch-set apply, its rollback, patch-set undo,
  first-run and inline-source clean-up all use it. Tag teardown has its own check and refuses too.
- So a user has no ordinary path to this cascade. What is left is a race: a root added between the check and the delete. That
  is true of the service delete and, more narrowly, of teardown. The two clean-ups that skip the check (`SourceService:101`,
  `DataSourceService:104`) delete a source whose id nobody has received yet.
- The normal way to drop such a source is to remove the root first, and that path is covered.
- The PR should not say that a user can delete a source that feeds one of several roots.

**3. "same as last run".** It is misleading.

- The text is `rowsDeltaText` in `LiveOutputBody.tsx:28`. It compares the previewed row count with `history.current.rowCount`.
- `history` comes from the page-lifetime cache in `outputHistoryCache.ts`. The Undo does not clear it, and the browser sent no
  history request after the Undo.
- On the server, the restored Output then has 0 history points and `current: null`. After a page reload the text is gone.
- The user therefore reads "same as last run", while the Output editor on the same page says the Output "hasn't been included in
  a saved run yet". The last run did not contain this Output.
- The same stale history feeds the metric comparison and the chart compare overlay (`LiveOutputRender.tsx:87,103`; read, not run).

**4. Red evidence.** 31 of 56 backend cases failed on main.

| Cases | What the red is |
| --- | --- |
| 25 | Real. They fail on saved rows: 6 in `PartDeleteSnapshotRowsSpec`, 3 in `PartDeleteDraftSaveRowsSpec`, and in the race spec 5 (run, write first), 10 (backfill, both orders) and 1 (second Output, 0 rows where 2 belong). |
| 5 | Not a red for rows left behind: a run, delete first. The rows were already gone. The run failed on the history foreign key. That is a real defect, but another one. The row-count red for these cases is `mutation-no-output-check-in-write.txt`. |
| 1 | Not a defect on main: the `binary_refs` case. Both sides succeeded without a deadlock. It fails only because the new wait did not exist. It is a guard. |

- The frontend reds are real: 2 on main, and the Undo one again on its own.
- The 409 for a plan that removes something only under the locks, the replaced-Output case, the statement count, the migration
  spec and the writer guard have no red on main. They are guards, shown failable by mutation. The recorded mutations do show that.

### Phase 3: UI Review — FAIL

Servers started from this commit on 7704 / 10611 with the lane database. Text on screen, word for word:

| Moment | Text |
| --- | --- |
| Confirmation | "This save removes other things" / "Confirm to save the draft and remove everything listed here." / "Step: Limit rows" / "Output: Limited rows" / "Keep editing" / "Remove and save" |
| After Save & run, toast | "Saved." with "Undo" |
| After Save & run, live column | "No Output yet. Add one from the spine." |
| After Undo, toast | "Undone." |
| After Undo, live column | The table with 4 rows, "Rows out", "4", "same as last run", "Rendered from the saved pipeline over the cached sample." |
| After Undo and a reload | The same, without "same as last run" |
| After Undo, Output editor | "This output hasn’t been included in a saved run yet, so any dashboard panel bound to it currently shows “No data available.” Run the pipeline to populate it." |
| After Undo, source sample unavailable | Marker "saved", then "No saved data yet. Save & run to populate it.", then "Showing the last run." |

- After the Undo the rows endpoint answers 0 items and `materialized: false`. After the next run it answers 4 and `true`.
- The table after the Undo is computed from the source sample, not from the deleted rows, and its caption says so.
- No sideways overflow at 1440, 1100, 768 and 390.
- Console errors: the expected 422 that opens the confirmation, and 404s. The one 404 I traced is `/schedule` for a pipeline
  without a schedule, which this change does not touch.

### Overall: FAIL

### Change Requests

1. **Forget the deleted history after an Undo.** In `usePipelineDraftUndo.ts:60`, beside `clearSavedOutputRows()`, also make the
   history of the Outputs the Undo restored be read again, so that "same as last run", the metric comparison and the compare
   overlay do not use deleted points.
   - `invalidateHistory` is not enough: it keeps the last value on purpose.
   - Clearing the whole cache is not enough either: a mounted `useOutputHistory` does not fetch again when its value goes away
     (its effect depends on `enabled`, `key` and `fetcher`), so an Output the save did not touch would lose its baseline.
   - Add a jest test that is red first: a cached history with `current.rowCount` 4, an Undo, then no "last run" text. Add a
     case where an untouched Output keeps its baseline.
   - Update D5 in design.md (it says two places need a change) and the last bullet of `evidence/app-check.txt`.

2. **Do not say "Showing the last run." when there is no saved data.** `LiveOutputColumn.tsx` prints `source.caption` and the
   "saved" marker whatever the saved read answered. With `neverSaved` they contradict the new text. Hide the caption (and its
   note) and the marker in that state. The same applies to `NOT_PREVIEWED_CAPTION`, "showing the last run's data". Extend the new
   case in `LiveOutputColumn.test.tsx` to assert this.

3. **Race the production write in `PipelineDeleteLateWriteRaceSpec`.** `runWrite` calls `overwriteRowsWith` under the comment "as
   the success chain makes it". That is no longer true. Call `replaceForOutputs` with the same guard, and seed an Output on
   `root1` so that there is a write to race.

### Non-blocking Suggestions

- Say in the PR which reds are real, using the table in point 4. The commit text "31 of 56 fail" reads as 31 cases of rows left
  behind; it is 25.
- `origin/main` has moved again (HEL-2268, `01776fa43`). Merge it before the PR.
- The backfill's delete-first cases now have two defences, the guard and the Output check. A short comment there would help.
