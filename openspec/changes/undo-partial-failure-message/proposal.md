## Why

`POST /api/patch-sets/:id/undo` answers 200 with per-edit statuses. After a restore step fails for a reason the
pre-restore checks could not catch, `PatchSetUndoService.restoreAll` marks that edit `failed` and every edit after it
in the reverse walk `notAttempted`, and still returns 200. The client's undo toast (`undoSuccessToast`) reads only
`inlineSources` and says "Undone." for every 200, in both the assistant conversation and on the patch-set review page.
The user is told every change was reverted when some, or all, were not (HEL-2179, follow-up of HEL-2176).

## What Changes

- The undo result message is built from the per-edit statuses. `restored` and `recreated` count as undone; `failed`
  and `notAttempted` count as not undone.
  - Every edit undone: unchanged ("Undone.", plus the HEL-1493 kept-data-source lines when any).
  - Some edits not undone: a long-lived warning that says the undo was partial, names each change that was not undone
    in plain words, and says the rest were undone.
  - No edit undone (a 200 whose every edit is `failed`/`notAttempted`): a long-lived error that says nothing was
    undone and names the changes, following HEL-2176's "Nothing was undone: ..." wording.
- Each change is named by the user's own name for the item (the edit's `name`/`title`, else the review's name index),
  else by a plain type phrase ("a panel", "an Output"). Never an edit number, an internal kind or op name, or an id.
- Both Undo call sites (`PatchSetReviewPage.tsx`, `assistant/ui/proposalCard/useOnApplied.ts`) pass the patch set
  and the same kind of name index (patch set + preview + store) to the shared builder.
- No server, schema, API or migration change.

## Capabilities

### New Capabilities

### Modified Capabilities

- `patch-set-undo`: the UI requirement on undo text gains the partial-outcome rule: a 200 undo with any `failed` or
  `notAttempted` edit SHALL NOT be shown as a full undo, in both surfaces.

## Impact

- Frontend only: `frontend/src/features/patchSets/ui/undoToast.ts` (+ test), a small naming helper in
  `frontend/src/features/patchSets/`, `frontend/src/features/patchSets/ui/PatchSetReviewPage.tsx`,
  and, in the assistant card, `frontend/src/features/assistant/ui/proposalCard/PatchCardBody.tsx`,
  `useProposalActions.ts` and `useOnApplied.ts` (+ tests): the card's name index (patch + preview + store) is passed
  client-side from Apply to the undo toast so both surfaces name a change the same way. No `AiNotice` file is touched
  (HEL-1875 is parked there).
- One e2e spec that answers the undo request with a partial body through route interception in the running app.
- No migration.
