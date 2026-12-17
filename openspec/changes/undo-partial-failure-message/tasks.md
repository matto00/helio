## Standing Constraints

## 1. Reproduce (red first, before any implementation code)

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci` in the worktree; verify it exits 0.
- [x] 1.2 Run the existing backend spec that yields a 200 undo with `failed`/`notAttempted` edits (`PatchSetUndoRefusalSpec`, around line 71, in `backend/src/test/scala/com/helio/services/patchsets/`) via `nice -n 19 sbt -J-Xmx3g "testOnly <spec>"` against the lane DB; save the verbatim output as `red-sbt.txt` in the change dir and verify it shows the 200-with-partial-statuses case passing on main.
- [x] 1.3 Add failing surface tests that compile on unchanged code (design.md D4): a new `PatchSetReviewPage.partialUndo.test.tsx`, new cases in `useOnApplied.test.tsx`, and a card-level case in `ProposalCard.actions.test.tsx` where the edited panel's name appears only in the preview. Each mocks a 200 undo with `failed`/`notAttempted` edits; run the full spec files on unchanged code and verify they fail on the "Undone." text.
- [x] 1.4 Save the verbatim Jest output as `red-jest.txt` in the change dir and commit the tests + red output before any implementation change; verify with `git log`.

## 2. Implementation

- [x] 2.1 Add `frontend/src/features/patchSets/undoChangeText.ts` (`describeUndoChange`, design.md D2) with `undoChangeText.test.ts`; verify the tests pass and no output contains an id, an edit number, a camelCase kind, `failed` or `notAttempted`.
- [x] 2.2 Replace `undoSuccessToast` with `undoResultToast(response, patchSet, nameIndex)` in `undoToast.ts` (design.md D1: one line per not-undone edit, never merged); extend `undoToast.test.ts` (partly undone, nothing undone, three unnamed panels give three lines, unknown status counts as not undone, full undo unchanged); verify it passes.
- [x] 2.3 Update `PatchSetReviewPage.tsx` to pass `patchSet` and `nameIndex`; verify the review-page red test now passes.
- [x] 2.4 Thread the card's name index (design.md D3): `PatchCardBody.tsx` passes it to `actions.apply`, `useProposalActions.ts` hands it to `onApplied`, `useOnApplied.ts` merges it with the store index; verify `useOnApplied.test.tsx` and `ProposalCard.actions.test.tsx` pass, and that dropping the argument in `PatchCardBody` makes the preview-only-name case fail (record the mutation run). Touch no `AiNotice` file.
- [x] 2.5 Verify with Grep that no `undoSuccessToast` reference remains in `frontend/src`.

## 3. Running-app proof

- [x] 3.1 Add `e2e/hel2179-partial-undo-message.spec.ts` (design.md D4): a real apply asserted first, `page.route` only on the undo POST answering a partial 200 built from the real `applicationId`, assertions in the assistant conversation and on the review page; run it on the lane servers (lane DB exported in the same command) and verify it passes, and fails with the fix reverted.

## 4. Gates

- [x] 4.1 Run `npm run lint`, `npm run typecheck`, `npm run format:check` and the full patchSets + proposalCard Jest folders; verify all pass.
- [x] 4.2 Verify no file this change creates or grows exceeds ~400 lines (`wc -l` on changed files).
