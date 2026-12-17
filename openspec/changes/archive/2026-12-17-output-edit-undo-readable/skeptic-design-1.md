## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 9b00c201968f2ceabaad9fbd7d4e47fbc6b0e7d1 (change dir uncommitted: ticket.md, proposal.md, design.md,
specs/patch-set-undo/spec.md, tasks.md).

### What I verified (with evidence)

- **Catch-all text, both arms.** `PatchSetUndoConflictCheck.scala:100-101` and `PatchSetUndoService.scala:134-135` both
  emit `edit N: no undo path for target.kind '<kind>' op '<op>'`; Phase 1 joins blockers with `; ` into
  `ServiceError.Conflict` (`PatchSetUndoService.scala:77-79`). Claim confirmed.
- **D3 (kind, op) list vs `restoreOne`.** `PatchSetUndoService.scala:112-133` arms: panel u/c/d, dashboard u/c,
  dataSource u/c, pipeline u/c, pipelineStep u/d/c, output c. Matches D3 exactly (plus the planned output u). The
  schema enums (`schemas/patch-sets/patch-set.schema.json:37,123`) give 6 kinds x 3 ops = 18 pairs; after the change the
  only unsupported pairs are dashboard/dataSource/pipeline/output `delete`, all of which `UnrecoverableDeleteKinds`
  (with `output` added) refuses in Phase 1. So no schema pair reaches the catch-all any more. Confirmed.
- **Journal for Output update.** `PatchSetOutputResolvers.scala:66-69`: priorState =
  `outputResponseFrom(existing, existingConfig)` where `existingConfig` is the STORED config (`findConfigById`, line 49);
  `PatchSetApplyForward.scala:104-106`: resultingState = `outputResponseFrom(output, config)` with `config` re-read from
  storage after the write (`OutputService.update` last line). Both carry `name` and full `config`. Confirmed.
- **Journal for Output delete.** `PatchSetOutputResolvers.scala:102-108`: config deliberately `JsObject.empty`
  (HEL-946); rollback calls it `unrecoverable` (`PatchSetApplyRollback.scala` OutputDelete arm). Restore genuinely needs
  new journal content. U for delete confirmed as the right call.
- **Undo response statuses.** `schemas/patch-sets/patch-set-undo-response.schema.json:28-30` enum
  `restored|recreated|failed|notAttempted`; `restored` exists. No request/response contract change is needed for R.
  The driver's "new or changed API contract => U" condition is NOT triggered. Confirmed.
- **Rollback arm.** `PatchSetApplyRollback.scala` OutputUpdate arm calls
  `outputService.update(id, UpdateOutputRequest(name = Some(prior.name), config = Some(priorConfig)), user, RestorePriorStored)`.
  Confirmed it exists. BUT see Change Request 1: it is not a sound restore.
- **`OutputService.update` semantics.** `OutputService.scala` update: `merged = OutputService.mergeConfig(existingConfig, patch)`;
  `OutputConfigValidation.scala:242`: `def mergeConfig(existing, patch) = JsObject(existing.fields ++ patch.fields)`. A
  shallow MERGE, not a replace. `OutputRepository.updateOwned` (line 242-245) writes whatever config it is handed
  wholesale. `RestorePriorStored` already runs `LegacyOutputFormat.normaliseRestored` on the merged result
  (`OutputService.scala` ~line 244), so D1's separate `normaliseRestored` call is redundant if the service is used.
- **Surfaces of the raw text (D5).** `git grep` for `undoPatchSet` / `/undo` / `applicationId`: frontend callers are
  exactly `useOnApplied.ts:33`, `PatchSetReviewPage.tsx:123` (both push `err` verbatim as the error toast), and
  `usePipelineDraftUndo.ts:55` (draft save; the record carries `pipelineDefinition` and is dispatched to
  `DraftRestore` before the per-edit check at `PatchSetUndoService.scala:73-75`, so it can never reach the catch-all).
  `connectorsSlice.ts`/`warmListeners.ts` only listen to `undoPatchSet.fulfilled`. `undoError` in the slice is written
  but read by no UI (`git grep undoError`). Backend: only `PatchSetUndoRoutes` calls the service. helio-mcp
  `undo_patch_set` (`refinementHandlers.ts:54-58`) passes the server body to the agent. D5 table is complete; I found no
  missing surface.
- **Server conflict text is user-curated content.** `openspec/specs/patch-set-undo/spec.md:213-278, 295-303, 333-336,
  424-444` require the 409 message to NAME blocking panels by title and dashboard name, blocking Outputs by name, alert
  rules by name to their owner, with privacy rules about what the undoing user may see. Implementations:
  `PatchSetUndoBoundPanels.scala:126-127` ("... panel(s) were added after the patch set was applied and would be
  deleted: "Revenue" on dashboard "Sales"; remove or rebind them before undoing"), `PatchSetUndoLaterChildren.scala:91-114`,
  `PatchSetUndoDatasetLaterWork.scala:90-127`. The pipeline draft undo shows its 409 "as written" by owner ruling
  (`usePipelineDraftUndo.ts` comment "Owner ruling `refuse-dependent-restore-rest`"). See Change Request 2.
- **Constructor sites.** `git grep "new PatchSetUndoService"`: 10 sites (1 main, 9 tests, one positional with 11 nulls
  in `OutputRepositoryRequiredSpec.scala:48`).
- `KEPT_TOAST_DURATION_MS` exists (`undoToast.ts:6`, 12000). File lengths quoted in Planner Notes match `wc -l`.

### Verdict: REFUTE

D1's choice (R for update, U for delete) is the right call and is contract-free; I endorse it. Two defects in how it is
specified must be fixed before execution.

### Change Requests

1. **D1 / 1.1 / 3.1: the planned restore does not restore the config.** Mirroring the rollback arm means passing
   `priorConfig` as an `UpdateOutputRequest.config` PATCH, which `OutputService.update` shallow-merges into the live
   config (`OutputConfigValidation.scala:242`, `existing.fields ++ patch.fields`). Any top-level key the apply ADDED
   (e.g. an AI patch that sets `fieldMapping`, `label` or `sort` on an Output whose stored config lacked it; the e2e row
   itself starts from `config: {}`) survives the undo, and the edit is still reported `restored`. The spec scenario
   "the Output has its pre-apply name and config again" would be false. The rollback arm has the same latent defect, so
   "the rollback path proves the restore is sound" (D1) is not evidence. Revise D1 to specify a whole-config replace for
   the restore (for example a restore-only path that writes the journaled stored config verbatim, after
   `normaliseRestored`, keeping the owner/editor check, audit and backfill trigger `OutputService.update` gives; say
   which), and add to 3.1 a case where the applied patch adds a top-level key absent from the prior config and the
   undo's stored config is asserted EQUAL to the prior stored config (not "contains"). State whether the mid-apply
   rollback arm is fixed in the same PR (same root cause, one-line reuse) or why not.

2. **D4 / spec "SHALL NOT show the server's reason text": drop less, not everything.** The 409 reasons are not just
   internal noise: the current `patch-set-undo` spec deliberately makes them name what blocks the undo, by title and
   dashboard, with privacy rules (spec.md:213-278, 295, 424), and they end in an instruction ("remove or rebind them
   before undoing"). D4 replaces all of that with "something this change touched has been edited or removed since",
   so a user blocked by a panel someone added cannot find out which one, and the patch-set UI becomes inconsistent
   with the pipeline draft undo, which shows its 409 as written by owner ruling. The AC only forbids internal kinds.
   Revise D4 (and the ADDED UI requirement and its scenario) so the user keeps the actionable detail without internal
   kinds. One acceptable shape: the client splits the server's `; `-joined reasons, strips the fixed
   `edit N (<kind> <op>): ` / `edit N: ` prefixes these builders emit (`changed`, `missing`, `restoreFailed`,
   `PatchSetUndoBoundPanels`/`LaterChildren`/`DatasetLaterWork` heads), and shows the remaining sentence(s) under the
   plain lead-in. Any reason whose remainder still carries an internal token or id (e.g. `checkPanel`'s
   "panel <id> was changed ...", `checkPipelineStepCreate`'s "lane secondaryInput referencing pipeline step <id>")
   falls back to the plain sentence. Or reword those server strings at source; that is wording, not a contract
   change. Either way, name the chosen rule, list which reason builders give detail and which fall back, and add a
   jest case where a named-panel blocker's title reaches the toast while `edit 0`, `(panel create)` and
   `target.kind` do not.

### Non-blocking notes

- D2 says "Kind and op stay in the server log line (`restoreAll` already logs them)". That holds for Phase 2 only. A
  Phase-1 blocker is never logged with its kind. After this change the catch-all is unreachable for schema pairs, so
  either log there or drop the claim.
- "One constructor parameter, one wiring line" understates it: there are 10 `new PatchSetUndoService(` sites. Give the
  new `OutputService` parameter a default (as `draftRestore = null` does) or plan the test-fixture edits;
  `OutputRepositoryRequiredSpec.scala:48` is positional.
- D1 calls `LegacyOutputFormat.normaliseRestored` explicitly *and* writes with `RestorePriorStored`, which normalises
  again inside `OutputService.update`. Pick one, according to how CR1 is resolved.
- 3.5: the matrix spec skips the Undo click for `undone: null` rows (`hel2043-refresh-matrix.spec.ts:29`). Consider
  asserting that no Undo button appears for the delete rows, so the e2e run covers D3 as well as jest.
- The Planner-noted "200 with a `failed` edit still toasts Undone." is a real, separate defect. Raise it as follow-up
  triage at delivery.
