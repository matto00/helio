## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/patch-set-undo/spec.md (untracked in the worktree at
HEAD 4255c89957454ba98fa1f6d4c6bc9efebef93c28), checked against the code on that HEAD.

### What I verified (with evidence)

- **(a) Premise: a 200 undo with `failed`/`notAttempted` is real. CONFIRMED.**
  `backend/src/main/scala/com/helio/services/patchsets/PatchSetUndoService.scala:84` returns
  `restoreAll(...).map(outcomes => Right(PatchSetUndoResponse(outcomes)))` after Phase 1. In `restoreAll` (:89-108),
  a `Left` from `safeRestoreOne` (which also turns any NonFatal into a `Left`, :111-112) logs and appends
  `EditUndoOutcome(edit.index, "failed", None, None)`, and every edit after it in the reverse walk gets `notAttempted`
  (:98-99). The reason is logged only, never sent. If the first-walked edit (the highest index) fails, every outcome is
  `failed`/`notAttempted` and the answer is still 200, so the design's "nothing undone" branch is real. Producers of a
  `Left` include `ifStillUnbound` (:169-178), `ifNoLaterDatasetWork` (:185-190), `restoreCreateUndo` (:204-213),
  `restorePipelineCreateUndo` (:222-225) and the no-arm fallback (:142). The existing backend proof is
  `PatchSetUndoRefusalSpec.scala:71` ("report a Phase-2 runtime failure honestly ..."), which asserts index 0
  `notAttempted` (:101), and the live spec requirement is `openspec/specs/patch-set-undo/spec.md:82`.
  Journal `index` equals the edit's position in the patch set (`PatchSetApplyResolvers.scala:65` `zipWithIndex`,
  journaled at `PatchSetApplyService.scala:294`), so D2's `patchSet.edits[outcome.index]` lookup is sound.
  The draft-save undo (`usePipelineDraftUndo.ts`, a third caller of the undo POST) goes through
  `draftRestore.restore` (`PatchSetUndoService.scala:76-78`) and is atomic, so leaving it out of scope is correct.
- **Client ignores statuses. CONFIRMED.** `frontend/src/features/patchSets/ui/undoToast.ts:11-26` reads only
  `inlineSources`. Exactly two callers: `PatchSetReviewPage.tsx:123` and `assistant/ui/proposalCard/useOnApplied.ts:32`.
- **(b) Can D2 leak an id or an internal kind? Not through the designed paths.** The output is built only from
  `namedPhrase`/`typePhrase` (`shared/resourceNames/labels.ts`, `kinds.ts`; nouns are "panel", "data source",
  "pipeline step", "Output"), fixed op prefixes, and names that pass `looksLikeRawId` (`ids.ts`). The id, wire kind,
  op word, status word and edit number never enter the string. The guard test planned in D2 is the right shape.
  Leakage is not the defect here. Honesty is: see Change Request 1.
- **(c) Is the `useOnApplied` name index (patch + store, no preview) adequate? NO.** `selectStoreNameIndex`
  (`shared/resourceNames/storeNameIndex.ts`) indexes dashboards, pipelines, sources, Outputs and connectors only.
  It has **no panels and no pipeline steps**. `entriesFromPatchSet(patchSet, undefined)` (`entries.ts`) adds kind-only
  entries without a preview. So in the assistant conversation, a panel update that does not rename (the typical
  assistant patch) is named "a panel". The review page names the same edit "the Sales panel", because its index
  includes the preview (`PatchSetReviewPage.tsx` nameIndex `useMemo`). That contradicts the spec delta's own scenario
  "Both surfaces ... both show the same partial-outcome message" and its SHALL "named by the user's own name for the
  item when one is known". The card knew the name: `PatchCardBody.tsx:30-34` builds a preview-based index at apply
  time, and the card has just shown it to the user. See Change Request 2.
- **(d) e2e via `page.route` on the undo POST. Acceptable as the running-app proof of the client path.** The
  behaviour under test runs in a click handler and a thunk `.then`, not in an effect, so StrictMode's double-invoke
  does not change it. What matters is that the real app bundle, toast stack and navigation render the message. The
  server half is proven separately by `PatchSetUndoRefusalSpec` (task 1.2). The fixture is feasible:
  `e2e/support/hel2043-proposal-card` `openProposalConversation` seeds a patch proposal with no model, and the review
  page has a DEV demo fixture route. The design labels the interception. Non-blocking note: match on method POST and
  on the `/undo` suffix only, so preview and apply stay real.
- **(e) HEL-1493 kept-source `reason` lines and ids.** The server never puts an id in them:
  `InlineSourceCleanup.inUseReason` (`backend/.../sources/InlineSourceCleanup.scala:190-197`) names referencers as
  `pipeline "<name>"` / `form panel "<title>"` plus counts. `ReasonFailed` and `ReasonUnavailable`
  (`PatchSetUndoInlineSources.scala:18-22`) are fixed sentences, and its doc says "A reason never carries an exception
  message, an id or SQL text". `"Referenced by pipeline P (p-1)."` in `undoToast.test.ts:31` is a jest fixture string,
  not server output. Leaving those lines unchanged (design Non-Goal) is consistent with AC3.
- **Overlap.** `git diff --stat` of `feature/ai-disclosure-assistant-surfaces/hel-1875` against its merge-base
  touches no `assistant/ui/proposalCard/` file (only AiNotice, ActiveConversationPanel, AskAnswerCard,
  RefinementDialog, InsightPanelBody, AiStepCostDisclosure). Change Request 2's extra proposalCard files therefore
  do not collide with HEL-1875.
- **Spec delta form.** The proposal lists `patch-set-undo` under "Modified Capabilities" and the delta is
  `## ADDED Requirements`. That is consistent: the capability is modified and the requirement is new. No existing
  requirement is contradicted. The nearest one, `spec.md:495`, covers refusals (409), not a 200.
- **Migrations / schema.** None are needed. The response shape is unchanged (`PatchSetUndoProtocol.scala`,
  `types/patchSet.ts:112-131`).
- **Jest transform.** `frontend/jest.config.cjs` uses `preset: "ts-jest"`, which matters for Change Request 3.

### Verdict: REFUTE

### Change Requests

1. **D1 "duplicate phrases dropped" makes the partial message under-report what was not undone.** With the
   type-phrase fallback, three failed edits to unnamed panels collapse to one line, "- the change to a panel". The
   user then believes one change is left when three are. That is the dishonesty this ticket exists to remove, and it
   gets worse once fallbacks are common (see 2). Revise D1, the spec delta and the tests to do one of these:
   (a) one line per not-undone edit, with no deduplication; or (b) merge identical phrases with a count (e.g.
   "the changes to 3 panels"). Add a test in `undoToast.test.ts`: two not-undone edits that resolve to the same type
   phrase must not read as one change. If you keep some form of merging, state in design.md why it is safe.
2. **The assistant surface's name index cannot name panels or pipeline steps, which contradicts the spec delta.**
   D3 builds `useOnApplied`'s index from `entriesFromPatchSet(patchSet, undefined)` plus `selectStoreNameIndex`, and
   neither carries panel or step names. Pick one of these and update proposal Impact, design D3 and tasks 2.4/1.3
   to match:
   (a) Preferred: carry the card's preview-based index, which `PatchCardBody.tsx:32-34` already has at apply time,
   through to the undo. For example, `PatchCardBody` hands it (or the preview) to `actions.apply`, and
   `useProposalActions` passes it to `onApplied`. Name every assistant file touched. None of them is in HEL-1875's
   diff (verified above). Add a `useOnApplied`/ProposalCard jest case where the panel's name is only in the preview
   and must appear in the partial message.
   (b) Or remove the contradiction honestly: drop "both show the same partial-outcome message" from the spec
   scenario and say that the assistant surface may fall back to type phrases where the review page has names, with
   the reason. This needs a stated justification, because the SHALL says "when one is known" and the card did know it.
3. **Task 1.3's red for `undoToast.test.ts` cannot fail the way the task says.** Under `ts-jest`, a test that imports
   the not-yet-existing `undoResultToast` fails as a TypeScript compile error, not because "the toast says Undone."
   Say how this file is made red: e.g. its new cases call the existing `undoSuccessToast(response)` on main and
   assert the partial text, then switch to `undoResultToast` in 2.2. Or state that the review-page and `useOnApplied`
   tests carry the behavioural red and `undoToast.test.ts` is not part of it. The red evidence must be an assertion
   failure on the "Undone." text, not TS2305.

### Non-blocking notes

- e2e: restrict `page.route` to `POST **/api/patch-sets/*/undo` and let every other request through. Assert that the
  real apply happened (e.g. its row or toast) before the intercepted undo, so the spec cannot pass on a fully mocked
  flow.
- "Everything else was undone." followed by a kept-data-source line reads slightly contradictory. It matches today's
  "Undone." + kept lines precedent, so it is acceptable. A test that pins the order would help.
- D2's guard test asserts no line contains `failed`. Keep its fixtures' user names free of that word, or scope the
  assertion to the non-name parts.
