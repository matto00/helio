## Context

See proposal.md (Why). Current state on main 4255c8995:

- Server: `PatchSetUndoService.undo` runs Phase 1 (`PatchSetUndoConflictCheck.checkAll`, 409 on any blocker), then
  `restoreAll`, which walks edits in reverse. A `Left` from a restorer, or a NonFatal exception caught by
  `safeRestoreOne`, marks that edit `failed` and every later-walked edit `notAttempted`; the result is sorted by
  `index` and returned as `Right(...)`, i.e. 200. Cases: a restorer refusing at write time (the resource changed or
  vanished between Phase 1 and Phase 2, a lost parent for a recreate, a revoked write, a DB error), the no-arm
  fallback, and the `outputService == null` arm. When the FIRST-walked edit (the highest index) fails, nothing was
  undone at all and the answer is still 200. The spec requirement "An unforeseeable restore failure SHALL report an
  honest partial outcome" covers the server side; the client never honoured it.
- Client: `undoPatchSet` (`patchSetsSlice.ts`) resolves with the `PatchSetUndoResponse`. Both call sites,
  `PatchSetReviewPage.tsx` (`handleAccept`) and `assistant/ui/proposalCard/useOnApplied.ts`, call
  `undoSuccessToast(undone)` (`features/patchSets/ui/undoToast.ts`), which reads only `inlineSources` and returns
  "Undone." for every 200.
- Naming: `shared/resourceNames` has `kindFromWire`, `typePhrase`, `namedPhrase`, `looksLikeRawId`,
  `createNameIndex`/`mergeNameIndexes`, `entriesFromPatchSet(patchSet, preview)` and `selectStoreNameIndex`. The review
  page already builds `nameIndex` from the patch set + preview + store (it is in scope of `handleAccept`).
  `PatchCardBody.tsx` builds the same index for the assistant card; `useOnApplied` has no index today.

## Goals / Non-Goals

**Goals:** the undo message never claims a full undo when any edit is `failed`/`notAttempted`; the user reads which
changes were not undone by their own names; both surfaces share one builder. **Non-Goals:** changing the server, the
undo response schema or the API; retrying or compensating a partial undo; rewording the HEL-1493 kept-source lines or
HEL-2176's refusal text; changing the `undoPatchSet` thunk's cache invalidation (it already acts per edit).

## Decisions

### D1. One shared builder, statuses decide the shape

Replace `undoSuccessToast(response)` with `undoResultToast(response, patchSet, nameIndex)` in
`features/patchSets/ui/undoToast.ts` (rename, all callers updated; no alias kept). `restored` and `recreated` are
undone; `failed` and `notAttempted` are not undone; an unknown status string is treated as not undone (fail toward
honesty).

- **All undone** (no not-undone edit, including an empty `edits`): exactly today's output, `{ success, "Undone." }`,
  or the existing warning with kept-source lines. Existing tests stay green unchanged except for the new arguments.
- **Partly undone** (at least one undone, at least one not): `variant: "warning"`, `duration: LONG_TOAST_DURATION_MS`,
  lines joined by `\n`:
  `Partly undone. These changes were not undone:` / one `- <change>` line per not-undone edit, in index order, never
  merged or de-duplicated (skeptic-design-1 CR1: three failed edits to unnamed panels are three lines, so the count of
  what is left is never under-reported) / `Everything else was undone.` / then the kept-source lines, if any.
- **Nothing undone** (no undone edit, at least one not-undone): `variant: "error"`, `duration:
  LONG_TOAST_DURATION_MS`: `Nothing was undone. These changes could not be undone:` / one `- <change>` line each.
  The first words match HEL-2176's "Nothing was undone" refusal wording.

Alternative considered: a status count ("2 of 5 changes were not undone"). Rejected: the ticket asks which ones, by
name.

Alternative considered: making the thunk reject on a partial outcome so the existing error path shows it. Rejected:
the undone edits really were undone, and the thunk's cache invalidation must still run on the response.

### D2. Naming a change (new `features/patchSets/undoChangeText.ts`, pure)

`describeUndoChange(edit: Edit, nameIndex: NameIndex): string` for the patch set's edit at the outcome's `index`
(`patchSet.edits[outcome.index]`):

- Kind: `kindFromWire(edit.target.kind)`. The item's name: `edit.patch.name` or `edit.patch.title` when a non-empty
  string; else `nameIndex.get(edit.target.id)?.name`. A name for which `looksLikeRawId` is true is ignored.
- Item phrase: `namedPhrase(name, kind)` ("the Sales panel"), else `typePhrase(kind)` ("a panel"); an unknown kind
  gives `"a change"`.
- Op prefix: `update` -> `the change to <item>`; `create` -> `adding <item>`; `delete` -> `removing <item>`; unknown
  op -> `<item>`.
- An outcome whose `index` has no edit in the patch set -> `"a change"`.

Never the id, the wire kind, the op word, the status word or the edit number. A guard test asserts no output line
contains a UUID, `edit `, any `PATCH_SET_TARGET_KINDS` camelCase identifier (`dataSource`, `pipelineStep`), `failed`
or `notAttempted`.

### D3. Call sites

- `PatchSetReviewPage.tsx`: `pushToast(undoResultToast(undone, patchSet, nameIndex))`. `nameIndex` is already in
  scope; it is captured at apply time, which is the right moment (names before undo).
- Assistant card (skeptic-design-1 CR2): `selectStoreNameIndex` holds no panels or pipeline steps, so the store alone
  would name an edited panel "a panel" in the conversation while the review page says "the Sales panel". The card's
  `PatchCardBody` already builds the same index as the review page (patch + preview + store) at the moment Apply is
  clicked. Thread it through, client-side only (nothing new is sent to the server):
  - `PatchCardBody.tsx`: `actions.apply({ patchSet: ... }, nameIndex)`.
  - `useProposalActions.ts`: `apply(body, nameIndex?)` passes the index to `run`/`settle`, which calls
    `onApplied?.(decision.outcome, nameIndex)` for the recorded-applied case. The request body is unchanged.
  - `useOnApplied.ts`: the returned callback takes `(outcome, nameIndex?)` and builds the toast with
    `mergeNameIndexes(nameIndex ?? EMPTY_NAME_INDEX, storeIndex)` (`storeIndex` from `useAppSelector(selectStoreNameIndex)`,
    added to the deps) so a missing index still falls back to the store and then to the type phrase.
  Assistant files touched: `proposalCard/PatchCardBody.tsx`, `proposalCard/useProposalActions.ts`,
  `proposalCard/useOnApplied.ts` (and their tests). No `AiNotice` file is touched (HEL-1875 is parked there; the
  skeptic checked that its branch touches no `proposalCard` file). Both surfaces therefore name a change from the same
  sources: the patch set, the preview, and the store.

### D4. Evidence

- Red first (skeptic-design-1 CR3): the behavioural red lives in the two surface tests, which exercise the real call
  sites through their existing public entry points and so compile on unchanged code: a review-page test (a new
  `PatchSetReviewPage.partialUndo.test.tsx`) and the assistant surface (`useOnApplied.test.tsx`, plus a card-level
  case in `ProposalCard.actions.test.tsx` where the edited panel's name appears ONLY in the preview, so the threaded
  index is what names it). Each mocks a 200 undo with `failed`/`notAttempted` edits and asserts the toast does not
  claim a full undo. They run on unchanged main code and fail on the "Undone." text; the verbatim output is committed
  as `.txt` before the fix. `undoToast.test.ts` cannot be red behaviourally: importing a not-yet-existing
  `undoResultToast` fails to compile (TS2305), so its new unit cases are added with the implementation and are not
  claimed as red evidence. The card-level preview-only-name case is red on main (the toast says "Undone.") and must
  stay meaningful after the fix: it fails if the index is not threaded (mutation: drop the `nameIndex` argument in
  `PatchCardBody` and the assertion on "the Sales panel" fails).
- Server: run the existing backend spec that produces a 200 with `failed`/`notAttempted` (`PatchSetUndoRefusalSpec`
  or the spec covering "An unforeseeable restore failure SHALL report an honest partial outcome") and save its output,
  to show the response is real.
- Running app (StrictMode on): one Playwright spec (`e2e/hel2179-partial-undo-message.spec.ts`) that applies a real
  patch set, intercepts only `POST /api/patch-sets/*/undo` with `page.route` to answer 200 with a partial body built
  from the real `applicationId`, and asserts the toast text in the assistant conversation and on the review page. The
  interception is labelled in the spec: a real Phase-2 failure needs a race the app cannot trigger on demand.

## Risks / Trade-offs

- [The undo leaves the patch set partly applied and the user may press Undo again] -> No new Undo is offered (the
  applied toast was already dismissed); the message names what is left so the user can fix it by hand. Retry is out
  of scope.
- [A name in the store changed between apply and undo] -> The name is the user's own either way; acceptable.
- [File length] -> `undoToast.ts` is 27 lines, the new helper is small; `PatchSetReviewPage.tsx` (280) and
  `useOnApplied.ts` (44), `useProposalActions.ts` (110) and `PatchCardBody.tsx` grow by a few lines. No file crosses
  400.
- [The e2e interception could hide a missing real apply] -> The spec intercepts only the undo POST and first asserts
  the real apply landed (the applied toast with Undo, and the applied item visible), per skeptic-design-1's advice.

## Migration Plan

None. Frontend only; no Flyway migration, no schema change.
