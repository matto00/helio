## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 9b00c201968f2ceabaad9fbd7d4e47fbc6b0e7d1 (the change dir is uncommitted: ticket.md, proposal.md,
design.md, specs/patch-set-undo/spec.md, tasks.md, workflow-state.md, skeptic-design-1.md).

### What I verified (with evidence)

- **Round-1 CR1 (merge instead of restore) is resolved.** `OutputRepository.updateOwned` (OutputRepository.scala:242-273)
  writes the `config` it is given verbatim (`update((c, now))`). Inside the same transaction it runs
  `PipelineWriteAccess.requireAction`, which fails with `PipelineWriteAccessRevoked`, and RLS `outputs_update` returns
  0 rows for a non-owner, so the method returns `None`. A `restorePrior` that calls it directly does a whole-config
  replace and keeps both checks, as long as it adds `.recover { case PipelineWriteAccessRevoked(_) => None }` the way
  `update` does at OutputService.scala:257. D1a says "a revoked caller gets NotFound", which implies that recover. The
  merge defect is real: `update` calls `OutputService.mergeConfig` (OutputService.scala:240), and the rollback arm passes
  the prior config as a patch (PatchSetApplyRollback.scala:187). D1a fixes the rollback in the same PR, and task 3.1
  and task 3.2 assert that the stored config EQUALS the prior one, including a key the apply added. Resolved.
- **D1a "OutputService.scala stays <= 400".** The file is 390 lines (`wc -l`). `audit` and `triggerBackfill` are
  private (lines 72, 84) and `outputRepo` is a constructor value, so a separate `OutputRestore.scala` helper has to
  receive them as arguments or callbacks. A forwarder of about 4 to 8 lines fits under 400, but only just. That is
  feasible, and the final gate will measure it.
- **Phase-1 baseline for an Output update.** `resultingState` is `outputResponseFrom(output, config)`, with the config
  read back from storage after the write (OutputService.scala:268; `OutputResponse.config` is the raw JsValue,
  OutputProtocol.scala:182-198). Comparing only `name` and the stored config is sound, because the only other writers
  of `outputs.config` are migrations V98, V117 and V118 (`git grep -i "update outputs"`). Excluding `schema` and
  `updatedAt` is correct, because a pipeline run changes them.
- **D3 (kind, op) list against `restoreOne`** (PatchSetUndoService.scala:112-135): panel u/c/d, dashboard u/c,
  dataSource u/c, pipeline u/c, pipelineStep u/d/c, output c. D3 lists the same pairs plus the planned output u. The
  schema has 6 kinds (patch-set.schema.json:123) and 3 ops (:37). Every remaining unsupported pair is a delete of
  dashboard, dataSource, pipeline or output, and each of those is in `UnrecoverableDeleteKinds` after D2. Confirmed.
- **R needs no contract change.** The undo response status enum already includes `restored`
  (patch-set-undo-response.schema.json:30). The request is unchanged. No migration is needed. The driver's
  "new or changed contract => choose U" condition is not met, so R for update and U for delete is the right call.
- **Round-1 CR2 (keep the human detail) is resolved in substance.** I checked D4 against the real strings:
  - The 409 body is `blockers.mkString("; ")` (PatchSetUndoService.scala:79), and the blockers come only from Phase 1.
  - Prefix shapes: `changed`/`missing` give `edit N (<kind> <op>): ` (ConflictCheck:115-119).
    `PatchSetUndoBoundPanels:126` and `PatchSetUndoLaterChildren:84` give `edit N (<kind> create)`.
    `PatchSetUndoDatasetLaterWork:81` gives `edit N (pipeline create): its inline data source "X"`, and :102 gives
    `edit N (dataSource create)`. The unrecoverable text is `edit N (<kind> delete): structurally unrecoverable ...`
    (ConflictCheck:82). D4's regex `/edit \d+(?: \([A-Za-z]+ [a-z]+\))?: /g` strips all of these.
  - Reasons that give detail after stripping: bound panels (`"<title>" on dashboard "<name>"`, BoundPanels:165), later
    Outputs, steps, alert rules, schedule and roots (LaterChildren:91-114), and dataset later work (DatasetLaterWork:90-127).
  - Reasons that carry ids and fall back to the plain sentence: `checkPanel`, `checkDashboard`, `checkDataSource`,
    `checkPipeline`, `checkPipelineStep*` (`<kind> <uuid> was changed ...`), `checkPipelineStepCreate`
    (`secondaryInput`, step ids), `missing` (the word "journal"), and the unrecoverable text.
  - D4's split matches these strings. Not splitting on `; ` is correct, because BoundPanels:127 puts
    `; remove or rebind them` inside a single reason.
- **The draft undo is unaffected.** `usePipelineDraftUndo.ts:7,55` calls the service `undoPatchSet` directly, not the
  thunk, so the owner-ruled "show the 409 as written" behaviour is unchanged.
- **The MODIFIED requirement header matches the base spec exactly** (openspec/specs/patch-set-undo/spec.md:65), and the
  delta carries both of its scenarios.

### Verdict: REFUTE

The core design (R for update via a whole-config `restorePrior`, U for delete, the client gate and the refusal text) is
sound and contract-free. Two gaps remain. In both, the plan leaves existing tracked tests or specs asserting the
behaviour this change removes, and neither is in D5's "every surface" table or in tasks.md.

### Change Requests

1. **Two existing e2e specs encode the old behaviour and are missing from D5 and task 3.7. The planned e2e proof also
   never runs by default.**
   - **(a)** `e2e/hel2043-output-board.spec.ts:104-118`. The test is titled "output-update | Undo: the server has none
     for an Output update, the panel keeps the applied state, also after a reload". It clicks Undo, then asserts
     `showsNote(page, "New note")` both before and after a reload. Under R the undo restores "Old note", so this test
     fails. Rewrite it to expect the restored note, and list it in D5.
   - **(b)** `e2e/hel2043-refresh-matrix.spec.ts`, in the "undo from the toast" test (around line 105) and the "undo
     from the conversation" test (around line 118). Both click `getByRole("button", UNDO)` unconditionally for every
     row, including the `undone: null` delete rows (dashboard-delete, pipeline-delete, datasource-delete and
     output-delete; hel2043-matrix-rows.ts:75, 152, 196, 258). After D3 those rows get no Undo button, so the click
     times out. The fix is in the spec file, not only the rows file: an `undone: null` row asserts that there is no Undo
     button and that the reason text is shown. Also update the rows-file header comment (lines 2-3) and the line-218
     comment.
   - **(c)** Every affected cell is opt-in. `DEFAULT_CELLS` (refresh-matrix.spec.ts:42-53) contains no output-update,
     output-delete or delete-row undo cell, and the output-board test is `test.skip(!FULL)`. Task 3.7's "run the matrix
     spec file in full" can be read as a default run, which would execute none of the new assertions. State the
     approach in task 3.7: either run with `HELIO_REFRESH_MATRIX=1` (matrix, open-page and output-board specs), or add
     `output-update | undotoast` and `output-delete | undotoast` to `DEFAULT_CELLS`, which also gives CI the
     regression. Naming both is better.
   - **(d)** Note in D5 that `e2e/hel2043-open-page.spec.ts:29-31` now clicks Undo for the output-update row, because
     its `undone` is no longer null. That test needs a `present`/`absent` check that the open-page helper can render.

2. **A spec delta is missing for `patch-set-preview`.** `openspec/specs/patch-set-preview/spec.md:56-63` says: "A
   successful Accept SHALL offer an Undo action that does not auto-dismiss — WHEN the apply call returns an
   `applicationId` THEN a toast notification appears with an 'Undo' action". D3 stops offering Undo on the review page
   for a set that contains a non-undoable delete, even though an `applicationId` was returned. After the change is
   archived, that base requirement would be false. Add a MODIFIED delta for `patch-set-preview`, using that exact
   requirement header and keeping its four scenarios. Scope the Undo to sets where every edit is undoable, and add the
   no-Undo-with-reason scenario. Alternatively, move D3's ADDED UI requirement into that capability and modify the base
   requirement there. List `patch-set-preview` under "Modified Capabilities" in proposal.md.

### Non-blocking notes

- D4 lists `boundDuringUndo` as giving detail, and `restoreFailed` as falling back. Both are Phase-2 strings
  (PatchSetUndoService.scala:166, 170, 182, 203). Phase 2 only logs them and reports `failed` on a 200, so neither can
  reach a 409 body. The jest cases should cover Phase-1 shapes. Drop these two from the list or mark them "not
  client-visible".
- The token scan covers user-written names. An Output or panel named in camelCase (for example "iPhone sales"), or a
  title that contains "journal", falls back and loses its detail. Consider running the token check only on text outside
  double quotes, since every user-written name in these builders is quoted. LaterChildren:140 prints
  `${step.kind} step at position N` unquoted. The camelCase rule catches multi-word step kinds, which is acceptable.
- A 409 that joins a detail-giving reason with an id-bearing one falls back as a whole, so the named blocker is lost.
  This is conservative and acceptable. State it in D4 so that nobody "fixes" it by splitting on `; `.
- `restorePrior` needs the Output's kind for `normaliseRestored`, so it has to read the row first. Make that read, and
  the `updateOwned` call, both answer NotFound for a revoked or non-owner caller, and add a test for the revoked case.
- The constructor-site count is now 17 (`git grep "new PatchSetUndoService("`), not 10. The defaulted parameter keeps
  all of them valid.
- Keep the Planner Note's follow-up ("a 200 with a `failed` edit still toasts Undone.").
