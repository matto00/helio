## Why

Undo after an applied patch set that updates or deletes an Output shows the raw server text
"edit 0: no undo path for target.kind 'output' op 'update'" in an error toast, in the assistant conversation and on the
patch-set review page. The server has no undo arm for Output `update`/`delete`, and the client shows any undo
refusal's server text verbatim. Users see internal kind names and cannot tell what happened.

## What Changes

- Undo of an Output `update` edit restores the Output's previous name and settings (the journal already captures them;
  the apply's own mid-apply rollback already restores them the same way). It refuses as a conflict when the Output was
  changed since the apply, like every other update kind.
- An Output `delete` edit is structurally unrecoverable for undo (same class as a pipeline delete), refused up front.
- The "Applied." toast offers Undo only when every edit in the set can be undone; otherwise it says, in plain words,
  why Undo isn't available. Shared by the conversation card and the review page.
- An undo the server refuses says nothing was undone and keeps the reason's human detail (what blocks it, by name),
  with edit numbers, internal kinds and ids removed; a reason that needs them falls back to a plain sentence.
- The restore replaces the Output's config whole (the existing mid-apply rollback merged it and left added keys;
  fixed here too).
- The server's catch-all "no undo path for target.kind ..." text is replaced by plain wording.

## Capabilities

### New Capabilities

### Modified Capabilities
- `patch-set-undo`: Output update undo restores; Output delete joins the unrecoverable delete kinds; user-facing undo
  text never names internal kinds.
- `patch-set-preview`: the review page offers Undo only for a patch set undo can restore.

## Non-goals

- Restoring a deleted Output (needs new journaling of its config and placements).
- Rewording the server's conflict reasons for API/MCP callers (they stay detailed for agents).
- Changing the undo request or response shape (no API contract change, no migration).

## Impact

- Backend: `PatchSetUndoService`, `PatchSetUndoConflictCheck`, `PatchSetUndoRestorers`, `ApiRoutesPipelineWiring`
  (inject `OutputService`).
- Frontend: `patchSets/ui` (shared applied-toast helper), `PatchSetReviewPage.tsx`,
  `assistant/ui/proposalCard/useOnApplied.ts`, `patchSetsSlice.ts` (undo rejection text).
- e2e: `e2e/support/hel2043-matrix-rows.ts`, `e2e/hel2043-refresh-matrix.spec.ts`, `e2e/hel2043-output-board.spec.ts`,
  `e2e/hel2043-open-page.spec.ts` (Output update now undoes; delete rows have no Undo).
