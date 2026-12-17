## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed HEAD `7f7f0dd8eb793e5d7dc97ecc5f5f554ab6cb87a5`, live base `b564d151748dfc544a2d449204c9c8ce9a9fe021`.

Both evaluation-3 change requests are fixed, and every gate is green on the merge with HEL-2135 and HEL-2136. One new
defect blocks: after Undo of a pipeline or data source change, the app says "Undone." and keeps showing the applied state
until a reload. The new listener causes it for pipelines: it refreshes the lists after an apply, and nothing refreshes them
after the undo.

### Phase 1: Spec Review — PASS
Task 5.5 is done as described, with one inaccurate claim (see the evidence notes). Issues: none.

### Phase 2: Code Review — FAIL

| Gate | Result |
| --- | --- |
| lint, format:check, typecheck, 19 `check:*` scripts, frontend build | all exit 0 |
| jest | 1377 root + 12735 frontend, 0 failed |
| e2e hel2043 (4 specs) + hel2042, 390 and 1280, light and dark | 56 of 56, no retries |
| backend `testFull` | not repeated: `git diff cbed67948..HEAD` has no file under `backend/`, `schemas/` or `shared-test-fixtures/`, so the cycle 3 run (6 shards, 0 failed) still applies |

Issues: the three defects below are all in the refresh code (`proposalOutcomeListeners.ts` and `undoPatchSet` in
`patchSetsSlice.ts`). The overlap with HEL-2135 is clean: the listener reads and writes dashboards through the guarded
reducer helpers.

### Phase 3: UI Review — FAIL

Live probes, all with in-app navigation and no reload. Each was run once.

| Probe | Result |
| --- | --- |
| C: slow apply, reader leaves before the answer | fixed, the rename shows |
| D: delete a dashboard, a pipeline, a data source | fixed, each leaves its list |
| C3: leave while "Applying…", return after the server settled | works |
| C2: the server has finished, the answer is still in transit, the reader leaves and returns | stale panel after following the link |
| T: another tab applies while this tab is elsewhere | stale panel and a deleted dashboard still listed, also 20 s later |
| R: a dashboard created while the reconcile request is in flight | dropped from the list, selection moved to another board |
| U: rename a dashboard, then Undo | works |
| U: rename a pipeline, or a data source, then Undo | "Undone.", list keeps the new name, also after leaving and returning; only a reload fixes it |
| U: create a pipeline, then Undo | "Undone.", the pipeline stays listed; opening it says "Couldn't load this pipeline" |

### The three questions asked

1. **Dashboard created during the reconcile request: real, rare, follow-up (LOW).** It is dropped from the list and the
   selection moves away from it. The server still has it and a reload brings it back. I held the response for 3 s to hit it;
   in normal use the window is one list request right after an apply.
2. **`before[toolUseId]` undefined: reachable, a real bug, does not block by itself (MEDIUM).** Two ways in: another tab
   applies it (T), or this tab's own answer is slow and the reader leaves and returns first (C2). The card reads "Applied",
   and its link opens a dashboard with the old panel. It needs two tabs or a slow answer.
3. **Undo of a deleted dashboard, pipeline or source: none comes back, because the server refuses.** Undo is offered, then an
   error toast says "structurally unrecoverable — no restoring create API exists for this resource kind". Nothing is
   falsely reported as undone, and the rule predates this ticket. Not blocking (LOW). Checking this led to the blocking
   defect: Undo of pipeline and source renames and creates.

### Overall: FAIL

### Change Requests

1. **(BUG, blocks) Refresh pipelines and sources after an undo.** In `undoPatchSet`
   (`frontend/src/features/patchSets/state/patchSetsSlice.ts`), after a successful undo, dispatch `refreshPipelineList()`
   when the patch set has a pipeline, pipeline step or Output edit, and `fetchSources()` when it has a data source edit or a
   pipeline create. `fetchPipelines` will not do, because it skips once loaded. On main, an apply did not refresh the
   pipeline list either, so after an undo the list happened to be right; from reading the code, this is therefore a
   regression for pipelines. Add, red first, an e2e each for undoing a pipeline rename, a data source rename and a pipeline
   create, checked without a reload.

Fix in the same change, since the code is the same. Neither blocks alone:

2. **(MEDIUM) Treat an outcome as fresh when the conversation was already loaded.** In the listener, compute `fresh` from
   whether the previous state held the conversation (`byConversation[conversationId]` present), not whether it held this
   outcome. A first load keeps today's behaviour. `selectProposalOutcomes` returns an empty object in both cases, so the
   check needs the raw state. Cover T and C2.
3. **(LOW) Only remove dashboards that were in the store before the list request was sent.** Take the ids before the
   `await` and intersect.

### Leftovers

**BUG**
- Change request 1.

**MEDIUM OR ABOVE**
- Change request 2, if it is not fixed now.

**LOW**
- Change request 3, if it is not fixed now.
- Undo is offered for deletes the server always refuses, and the error is developer wording that counts edits from 0.
- design.md D8: the cycle 4 note was inserted in the middle of a sentence ("nothing in (Cycle 4: ...) production called it").
- The command palette keeps a recent-visit option for a deleted dashboard (disclosed in task 5.5; I did not check it).

### Evidence and process notes
- Red first holds for the dashboard delete, the pipeline delete and both "reader leaves" cases. They fail in
  `cycle4-red-e2e.json` and again with the listener unregistered in `cycle4-mutation-nolistener-e2e.json`.
- The data source delete e2e is not proof of the fix: it passes with the listener unregistered. Its earlier red used
  `getByText`, which the spec's own comment says also matches the toast. Task 5.5's statement that the source gap was real
  is not supported by that evidence. My probe shows the source leaving the list, but not that the listener is the reason.
- The panel create and delete case passed in the red run and is red under the mutation.
- The dialog failure placement now has a red mutation at both widths, which closes that evaluation-3 note.
- `89dcd91c3` was committed with `-n` because it holds red tests. The hook's checks pass at HEAD.
- Probe source: `/home/matt/Development/helio/.concertino/scratch/HEL-2043/eval-probe/cycle4.probe.spec.ts`. No test run used
  a redirect or pipe. The servers are stopped and the throwaway users were deleted.

### Critical Path
This is the last budgeted cycle.

1. Change request 1 is a short frontend change in one thunk plus its tests.
2. Change requests 2 and 3 are a few lines each in the listener.

**Recommendation for the human:** allow this one last fix and check it narrowly (frontend gates, the hel2043 e2e, and probes
U, T, C2 and R) rather than as a full cycle. The backend needs no re-run. Merging as it stands means a person who undoes a
pipeline or source change is told it worked while the screen shows that it did not. The stored data is correct in every case
I probed; only the display is wrong until a reload.
