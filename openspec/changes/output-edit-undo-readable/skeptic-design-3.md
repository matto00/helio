## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 9b00c201968f2ceabaad9fbd7d4e47fbc6b0e7d1. The change dir is uncommitted (ticket.md, proposal.md,
design.md, specs/patch-set-undo/spec.md, specs/patch-set-preview/spec.md, tasks.md, workflow-state.md,
skeptic-design-1.md, skeptic-design-2.md). Every claim below was re-derived from the tree with git grep, sed and wc. None
of it is taken from the earlier reports.

### What I verified (with evidence)

- **R against U, and the contract question.** The undo response status enum already includes `restored`
  (`schemas/patch-sets/patch-set-undo-response.schema.json`), and the request shape does not change. Under R, Output
  `update` restores through `OutputRepository.updateOwned`, which keeps the owner/editor recheck and RLS. Output
  `delete` stays U because its journal deliberately empties `config` (HEL-946), so restoring it would need new journal
  content. R needs no new or changed API contract and no migration, so the driver's condition for choosing U is not
  met. **I endorse R for update and U for delete.**
- **Round-2 CR1 (existing e2e specs that assert the old behaviour).** Resolved.
  - `e2e/hel2043-output-board.spec.ts:104-118` clicks Undo and then asserts "New note" before and after a reload. It is
    now in D5 and task 3.7, and both say it will expect "Old note".
  - In `e2e/hel2043-refresh-matrix.spec.ts`, the "undo from the toast" test (`:99-112`) and the "undo from the
    conversation" test (`:114-125`) click Undo unconditionally. The `undone: null` delete rows are in
    `e2e/support/hel2043-matrix-rows.ts:75,152,196,258`. Both tests are in D5 and task 3.7, which says to assert that
    there is no Undo button.
  - Task 3.7 adds the output-update and output-delete cells to `DEFAULT_CELLS` (`:42-53`). Task 3.7a names
    `HELIO_REFRESH_MATRIX=1` for the full run.
  - `e2e/hel2043-open-page.spec.ts:26-31` returns early for `undone === null` and uses `undone` as its pre-apply check.
    Once the output-update row carries a real `undone` check, the test clicks Undo for that row. D5 lists it as
    checked/fixed, which is correct.
- **Other e2e specs that click Undo.** I checked each one for a set this change makes non-undoable or for an assertion
  on the raw text. None is affected:
  - `hel2043-patch-proposal-card`, `hel2043-proposal-card-follow-link` and `hel2032-refine-in-ask-dialog` use panel
    updates.
  - `hel2043-stale-exits` and the `hel2043-matrix-steps` rows use pipelineStep, which stays undoable.
  - `hel2043-table-board.spec.ts:272-282` applies an Output delete but never looks for Undo. `applyInLauncher` waits
    only for the card's "Applied", not for the toast.
  - No e2e file asserts the toast text "Applied." for a delete set.
- **Round-2 CR2 (patch-set-preview delta).** Resolved.
  - The MODIFIED header matches `openspec/specs/patch-set-preview/spec.md:55` byte for byte.
  - The full requirement text is carried and scoped to undoable sets.
  - All four base scenarios are present. The first is narrowed to "every edit can be undone". A fifth scenario covers
    "no Undo for an Output delete".
  - proposal.md lists `patch-set-preview` under Modified Capabilities.
- **The patch-set-undo MODIFIED delta (unrecoverable delete kinds).** The header matches base `spec.md:65`. Both
  scenarios are present: the base one unchanged and the new Output-delete one.
- **ScalaTest specs that assert the removed behaviour.**
  - `git grep "no undo path"`: only the two product strings (`PatchSetUndoConflictCheck.scala:101`,
    `PatchSetUndoService.scala:135`), the e2e comment at `hel2043-matrix-rows.ts:218`, and archived openspec docs. No
    test asserts the string.
  - No ScalaTest undoes an Output update or an Output delete. I searched for `"output"` edits with `update` or
    `delete` in `backend/src/test`. The undo hits are `OutputDeleteCurrentAccessRlsSpec` (Output create) and
    `OutputWriteGrantPatchSetRlsSpec` (step delete).
  - The existing rollback test in `PatchSetApplyServiceJournalAndOutputSpec` (scatter config edit, expects
    `stored - "metricLabel"`) gives the same result under a replace of the normalised prior. It stays green.
  - `PatchSetUndoDeadOutputKeysSpec:121-147` exercises `OutputService.update(..., RestorePriorStored)` directly. That
    method is not changed, so the spec stays valid.
  - `OutputRepositoryRequiredSpec:48` builds the service with 11 positional nulls, so a defaulted 12th parameter keeps
    it compiling.
- **Jest tests that assert the removed behaviour.** Not all are covered. See CR2.
  - `ProposalCard.actions.test.tsx:187-197` and `PatchSetReviewPage.test.tsx:198-213` assert "Applied." with an Undo
    action for panel-update sets, which stay undoable. They are unaffected.
- **The rollback's merge, against the base spec.** Not covered. See CR1.
- **File lengths** (`wc -l`): OutputService.scala 390, PatchSetApplyRollback.scala 391, patchSetsSlice.ts 375,
  PatchSetReviewPage.tsx 284, refresh-matrix.spec.ts 194, matrix-rows.ts 262, output-board.spec.ts 240. These match the
  Planner Notes. The plan to keep OutputService.scala under 400 (a new OutputRestore.scala plus a thin forwarder) is
  feasible.
- **Surfaces of the raw text.** No new surface beyond D5.
  - `git grep undo_patch_set` in helio-mcp shows that the agent gets the server body (checked).
  - The api-contract skill has no undo entry to update.
  - `KEPT_TOAST_DURATION_MS` exists (`undoToast.ts:6`, 12000).

### Verdict: REFUTE

The design is sound and the choice of R is right. Both round-2 change requests are resolved. Two narrow gaps remain,
and they are of the same kind as round 2's: a base spec, and an existing test, that assert behaviour this change
removes, but appear in neither the deltas nor D5/tasks.

### Change Requests

1. **Add a MODIFIED delta for the V117 restore requirement. D1a makes its text false.**
   `openspec/specs/patch-set-undo/spec.md:118-122` ("Restored Output configs SHALL NOT reintroduce V117-repaired dead
   config keys") currently defines the config written by a restore as "the captured config for an undo recreate;
   **the stored config merged with the captured config for a mid-apply rollback**".
   - D1a, task 1.4 and the ADDED scenario "A mid-apply rollback of an Output update restores the config exactly" turn
     the rollback into a whole-config replace.
   - D1a also adds a new writer of captured Output config: the Output-update undo.
   - After archive, the base requirement would contradict the new ADDED requirement.
   - **The fix:** add a `## MODIFIED Requirements` entry in `specs/patch-set-undo/spec.md` with the exact header
     `### Requirement: Restored Output configs SHALL NOT reintroduce V117-repaired dead config keys`. Carry the full
     requirement text. Change the parenthetical so the written config is the captured config in every case: an undo
     recreate, an Output update undo, and a mid-apply rollback. Keep all four of its scenarios.
   - The V118 requirement (`:141-145`) says only "the config being written", so it needs no change. Confirm that and
     leave it alone.

2. **Add the jest test that pins the verbatim refusal text to D5 and task 3.6.**
   `frontend/src/features/patchSets/ui/PatchSetReviewPage.undoCache.test.tsx:105-134` ("clicking the Undo toast action
   shows an error toast when the undo call is rejected (e.g. a conflict)") asserts that the toast message equals the
   server's text verbatim ("Cannot undo: the panel was changed since it was applied").
   - Its rejection carries no `response.status`. Under D4 it becomes "Couldn't undo this change. Try again.", so the
     test fails.
   - That is exactly the behaviour the change removes, and neither D5 nor tasks.md lists the test.
   - **The fix:** add a D5 row and a 3.6 item.
     - Give the mock a 409 status and a detail-bearing reason. Assert the "Nothing was undone: ..." sentence and the
       absence of `edit 0` and `target.kind`.
     - Keep one status-less case that asserts the network sentence.
     - Also state in D5 that `patchSetsSlice.test.ts:113-124` (a reducer-level test fed an already-rejected payload)
       stays unchanged, because the mapping lives in the thunk and not in the reducer.

### Non-blocking notes

- `undoError` (slice state) will hold the mapped text, because the thunk rejects with it. It has no UI reader
  (`git grep undoError`: only the slice and its test). No action is needed.
- D3 says the toast duration is "`KEPT_TOAST_DURATION_MS`-style". Name it exactly: reuse the 12000 ms constant (export
  it from `undoToast.ts`) rather than adding a second literal.
- Update the header comment in `hel2043-matrix-rows.ts` (lines 2-3, "`undone: null` is a delete or a create ...") when
  the output-update row changes, together with the comment at line 218.
- The Planner Note's follow-up (a 200 undo with a `failed` edit still toasts "Undone.") still stands. Raise it at
  delivery.
