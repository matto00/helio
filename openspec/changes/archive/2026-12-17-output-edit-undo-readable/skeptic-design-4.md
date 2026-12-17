## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 9b00c201968f2ceabaad9fbd7d4e47fbc6b0e7d1. The change dir is still uncommitted planning artifacts. I
re-derived every point below from the tree with git grep, sed, wc and diff. I did not take any of it from the earlier
reports or the planner's narrative.

### What I verified (with evidence)

- **Round-3 CR1: the V117 MODIFIED delta.** Resolved.
  - I diffed the delta block against `openspec/specs/patch-set-undo/spec.md:118-139`. The header is byte-identical.
  - The only change to the requirement body is the parenthetical. It now reads "the captured config, written whole and
    never merged with the stored config, for an undo recreate, an Output update undo and a mid-apply rollback".
  - All four base scenarios are carried verbatim. diff shows no other line changed.
  - The V118 requirement (`:141-145`) speaks only of "the config being written", so it stays true and is correctly left
    alone.
  - "A non-null live key is never overwritten on restore" still holds under a whole replace: the normalisation runs
    only on the captured config (`LegacyOutputFormat.normaliseRestored` = V117 keys, then V118 format).
- **Round-3 CR2: the jest test that pins the verbatim refusal text.** Resolved.
  - `PatchSetReviewPage.undoCache.test.tsx:105-134` mocks a rejection with no `status` and asserts the server text
    verbatim. It is now a D5 row and is named in task 3.6, which covers both a 409 detail case and a no-status case.
  - D5 also records that `patchSetsSlice.test.ts:113-124` is unaffected. I confirmed it is reducer-only: it feeds
    `undoPatchSet.rejected` an already-built payload.
- **D5 completeness: is there any other test or base-spec text that asserts removed behaviour?** None found.
  - **"no undo path"** (`git grep`): only the two product strings (`PatchSetUndoConflictCheck.scala:101`,
    `PatchSetUndoService.scala:135`), the e2e comment `hel2043-matrix-rows.ts:218`, and archived docs.
  - **Verbatim refusal text** (`git grep "Cannot undo|undoError|undoPatchSet.rejected"`): only the two tests above.
  - **Callers of the `undoPatchSet` thunk**: only `PatchSetReviewPage.tsx:123` and `useOnApplied.ts:33`. Both are in D5.
    - `usePipelineDraftUndo.ts:55` calls the service directly for the draft-save path. D5 lists it as checked.
    - `connectorsSlice` and `warmListeners` match only `fulfilled`.
  - **Jest tests that expect an Undo action after an apply**: `PatchSetReviewPage.test.tsx:198-213, 231-258` and
    `ProposalCard.actions.test.tsx:187-197`. They use panel/dashboard update sets, which stay undoable.
  - **Backend tests**:
    - No ScalaTest undoes an Output update or an Output delete.
    - The existing Output rollback tests (`PatchSetApplyServiceJournalAndOutputSpec:154-208`) assert the name, the
      config `stored - "metricLabel"`, and that a delete is `unrecoverable`. All three results are the same under the
      planned whole-config replace.
  - **e2e** (`hel2043-refresh-matrix.spec.ts:99-125`): both undo tests click Undo unconditionally. The `undone: null`
    rows are covered by D5 and task 3.7. `DEFAULT_CELLS` (`:42-53`) gains the output-update and output-delete
    undotoast cells, and task 3.7a names `HELIO_REFRESH_MATRIX=1` for the full run.
- **R against U, and the contract.**
  - `outputResponseFrom` (`OutputProtocol.scala:185-199`) passes the config through unchanged. `OutputService.update`
    (`:227-268`) returns the re-read stored config. So `resultingState.config` is the stored config after the apply,
    and the planned Phase-1 comparison (`findById` + `findConfigById` against `resultingState`) is sound. It will not
    refuse every undo because of a shape mismatch.
  - The undo response enum already has `restored`. The request does not change. `updateOwned` keeps the owner/editor
    recheck.
  - So R needs no new or changed API contract and no migration. **I endorse R for Output update and U for Output
    delete**: the delete journal empties `config` (HEL-946), so restoring it would need new journal content.
- **The merge defect claimed in D1a.**
  - `OutputConfigValidation.mergeConfig` is `existing.fields ++ patch.fields` (`:242`).
  - The rollback arm calls `update` with `RestorePriorStored` (`PatchSetApplyRollback.scala:185-191`).
  - So a key the apply added survives the rollback today. The defect is real, and fixing it in this PR is in scope
    because it has the same root cause.
- **D3 exhaustiveness.**
  - The schema kind enum (`schemas/patch-sets/patch-set.schema.json:123`) has 6 kinds, with ops c/u/d: 18 pairs.
  - The supported list (14) mirrors `restoreOne` (`PatchSetUndoService.scala:112-133`) plus the new Output update.
  - The unsupported 4 are the dashboard, dataSource, pipeline and Output deletes.
  - The planned schema-enum test makes drift fail loudly.
- **D4 prefix regex.** It matches every builder head I found:
  - `PatchSetUndoBoundPanels.scala:126`
  - `PatchSetUndoLaterChildren.scala:84`
  - `PatchSetUndoDatasetLaterWork.scala:102`
  - `PatchSetUndoConflictCheck.scala:82, 116, 119`

  The builders do embed `; remove ... before undoing` inside one reason, so the decision not to split on `; ` is
  correct.
- **Facts the plan relies on.** All present in the code:
  - `LegacyOutputFormat.normaliseRestored` (`:19`)
  - `OutputRepository.updateOwned` (`:242`)
  - `OutputRepository.findConfigById` (`:163`)
  - `OutputService.triggerBackfill` (private, `:72`; the OutputRestore helper must receive it, which is an
    implementation detail)
  - `KEPT_TOAST_DURATION_MS` (`undoToast.ts:6`)
  - `PatchSetUndoService` construction at `ApiRoutesPipelineWiring.scala:330`
  - `OutputService.scala` is 390 lines.
- **Scope and ACs.**
  - AC1 is covered by task 0.1 (red, committed before implementation).
  - AC2 is covered by R/U, D3, 3.1-3.3 and 3.6-3.8.
  - AC3 is covered by D2, D4, 3.5 and 3.6.
  - The only assistant file touched is `useOnApplied.ts`, which is not one of HEL-1875's files.
  - No placeholders and no deferred decisions block implementation.

### Verdict: CONFIRM

Both round-3 change requests are resolved against ground truth. The revision introduced no new contradiction. Option R
for Output update is sound and contract-free, and option U for Output delete is the right call.

### Non-blocking notes

- D1a says "10 constructor sites stay valid". There are 17 (`git grep "new PatchSetUndoService("`: 1 main + 16 tests).
  A defaulted trailing parameter still keeps all of them compiling. That includes the 11-positional-null call at
  `OutputRepositoryRequiredSpec.scala:48`, but only if `outputService` is added AFTER `draftRestore`.
- D4 does not say what the new Output-update Phase-1 conflict reason looks like.
  - If it follows the `checkPanel` family ("output <id> was changed"), it falls back to the plain sentence. That is
    acceptable.
  - The journal has the Output's name, so naming the Output (in quotes) would give the user real detail. Pick one, and
    give it a jest case in 3.5.
- D3 still says "`KEPT_TOAST_DURATION_MS`-style". Export and reuse the 12000 ms constant from `undoToast.ts` rather than
  adding a second literal (repeated from round 3).
- The V118 requirement says no audit row is written for restore-time *normalisation*. `restorePrior` writing the
  ordinary `output.update` audit line for the restore itself does not conflict with that. Do not add a second audit row
  for the normalisation.
- A Phase-2 `null` `outputService` (test fixtures only) reports `failed` on a 200. Every fixture that exercises
  Output-update undo must pass the service.
- The Planner Note follow-up still stands: a 200 undo with a `failed` edit still toasts "Undone.". Raise it at delivery.
