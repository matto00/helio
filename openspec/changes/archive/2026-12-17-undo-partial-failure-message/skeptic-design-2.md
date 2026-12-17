## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed cold: ticket.md, proposal.md, design.md, tasks.md, specs/patch-set-undo/spec.md (untracked in the worktree at
HEAD 4255c89957454ba98fa1f6d4c6bc9efebef93c28, which equals origin/main), checked against the code on that HEAD.

### What I verified (with evidence)

- **Round 1 CR1 (dedup under-reports): resolved.** D1 now says "one `- <change>` line per not-undone edit, in index
  order, never merged or de-duplicated"; the spec delta gained "Every change that was not undone gets its own line"
  (three unnamed panels give three lines); task 2.2 adds the matching `undoToast.test.ts` case. Proposal, design, spec
  and tasks agree.
- **Round 1 CR2 (assistant index lacked panel/step names): resolved, and feasible in the code.**
  `PatchCardBody.tsx:31-34` builds `mergeNameIndexes(createNameIndex(entriesFromPatchSet(input, preview)), storeIndex)`,
  the same expression as `PatchSetReviewPage.tsx` (nameIndex `useMemo`). Its Apply button calls
  `actions.apply({ patchSet: stampFingerprints(input, preview) })`, and `useProposalActions.ts` routes the
  recorded-applied case to `onApplied?.(decision.outcome)` inside `settle`, so adding an optional `nameIndex`
  parameter through `apply` -> `run` -> `settle` -> `onApplied` is a small change. `DashboardCardBody` also calls
  `actions.apply(body)`; the parameter is optional, so it is unaffected. `ProposalCard.tsx` wires
  `useOnApplied(proposal)` into `useProposalActions({ onApplied })`, so the signature change is closed within the
  three named files. `entriesFromPatchSet` names panels from preview `after.title`/`before.title`, so the card-level
  "name only in the preview" case is a real discriminator, and the planned mutation (drop the argument in
  `PatchCardBody`) would turn "the Sales panel" into "a panel" and fail.
- **Round 1 CR3 (TS2305 is not a behavioural red): resolved.** D4 and task 1.3 move the red to the surface tests,
  which call existing entry points (`useOnApplied` via `renderHook`, the card via `proposalCardHarness`, the review page)
  and fail on the "Undone." text on unchanged code. D4 states `undoToast.test.ts` is not claimed as red evidence.
- **Index alignment.** `stampFingerprints` maps edits 1:1 in order (`patchSet.edits.map((edit, index) => ...)`), so
  `proposal.input.edits[outcome.index]` in `useOnApplied` and `patchSet.edits[outcome.index]` on the review page line
  up with the journal index the server returns (round 1 traced that to `PatchSetApplyResolvers.scala:65`).
- **Helpers the design names all exist** and are exported from `shared/resourceNames/index.ts`: `kindFromWire`,
  `typePhrase`, `namedPhrase`, `looksLikeRawId`, `createNameIndex`, `mergeNameIndexes`, `EMPTY_NAME_INDEX`,
  `entriesFromPatchSet`; `selectStoreNameIndex` in `storeNameIndex.ts`. `ToastVariant` includes `"warning"` and
  `"error"` (`toastsSlice.ts:3`); `LONG_TOAST_DURATION_MS` exists in `undoToast.ts`. Nouns from `kinds.ts` are plain
  words ("data source", "pipeline step", "Output"), so the type-phrase fallback cannot leak a camelCase kind.
- **Wire types.** `EditUndoOutcome.status` is `restored | recreated | failed | notAttempted`
  (`types/patchSet.ts`); D1's undone/not-undone split and "unknown status counts as not undone" are sound. No schema,
  API or migration change is needed; the response shape is untouched.
- **Call sites.** Exactly two callers of `undoSuccessToast`: `PatchSetReviewPage.tsx` (`handleAccept`) and
  `assistant/ui/proposalCard/useOnApplied.ts`. Task 2.5 greps for leftovers. The review page's `nameIndex` is in
  closure scope at apply time, as D3 says.
- **AC coverage.** AC1 (fails on main) -> tasks 1.3/1.4; AC2 (both surfaces) -> review-page test, `useOnApplied` +
  card tests, and the e2e spec asserting both; AC3 (no kinds/ids) -> D2 guard test (task 2.1) and the spec delta's
  scenario. Every task has a verification signal. No scope drift: server, HEL-1493 lines and HEL-2176 refusal text are
  explicit non-goals.
- **Overlap / file length.** Assistant files touched are named (PatchCardBody, useProposalActions, useOnApplied +
  tests), none in AiNotice; round 1 verified HEL-1875's branch touches no `proposalCard` file. Current sizes: 97, 110,
  44, PatchSetReviewPage 280, ProposalCard.actions.test 255, useOnApplied.test 69; none plausibly crosses 400.
- **Running-app proof.** e2e restricted to the undo POST via `page.route`, real apply asserted first, labelled
  interception; endpoint is `/api/patch-sets/${applicationId}/undo` (`patchSetService.ts:34`); `e2e/support/hel2043-proposal-card.ts`
  exists for the conversation fixture.

### Verdict: CONFIRM

### Non-blocking notes

- `ProposalCard.actions.test.tsx` mocks `patchSetService` with `requireActual` plus only `previewPatchSet`; the new
  card-level case must also mock `undoPatchSet` (and re-install it after `jest.resetAllMocks()` in `beforeEach`), or the
  Undo click will make a real request.
- D2: a `create` edit has no `target.id`; guard the `nameIndex.get` lookup so an undefined id never reaches it (fall
  back to `patch.name`/`patch.title`, else the type phrase, as written).
- D2 prefers `edit.patch.name`/`title` over the index. For an update that renamed the item, that is the new name,
  which is the name the user currently sees when the undo failed. That is the right choice; a one-line comment would
  stop a later reader "fixing" it to the old name.
- The guard test should keep fixture names free of the words it bans (`failed`, `edit `), as round 1 noted.
- The thunk's per-edit cache invalidation (a non-goal) is not re-checked here for `failed` outcomes; the final gate
  should confirm the store does not show a not-undone item as reverted.
