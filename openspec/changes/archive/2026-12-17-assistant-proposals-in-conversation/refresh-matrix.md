# Refresh matrix (HEL-2043, cycles 5 to 8)

What the user must see WITHOUT a reload after a patch set the assistant proposed is applied from its card, undone, applied
in a second tab, or answered late. Driven in the running app (dev build, lane DB), by in-app navigation only.

- Probe spec (and from now on the permanent e2e): `e2e/hel2043-refresh-matrix.spec.ts`, rows in
  `e2e/support/hel2043-matrix-rows.ts`. Test titles are `<row> | <column>`.
- Raw results, before the fix: `evidence/cycle5-matrix-before.json` (all 63 tests) and `evidence/cycle5-matrix-before-b.json`
  (a re-run of the "undo from the conversation" column and `output-create` after two fixes to MY spec: the card has no Undo
  button, the Undo is the toast's, offered on the chat screen too; and an Output create needs a `nodeStepId`). The merge
  lets the second file override the first by test title. After the fix: `evidence/cycle6-matrix-after.json`.
- Legend: `ok` the screen showed what it should; `RED` it did not; `skip` the outcome had no link to follow (Playwright
  skipped the test, so the cell is NOT proven); `n/d` not driven (see below). `a -> b` is before -> after the fix.

## What the screen must show (each row, each column)

The app already holds the list (the spec opens the screen first, then the conversation, so a stale store is the worst case).
The screen is the one that shows the object: the dashboards list, the open dashboard's panels, the pipelines list, the
sources list, or the pipeline page (Outputs).

| row | after apply, on the screen | after Undo, on the screen |
|---|---|---|
| dashboard update / create | new name / new board listed | old name / board gone |
| dashboard delete | board gone | the server refuses to undo a delete ("structurally unrecoverable"): the screen keeps showing it gone |
| panel update / create / delete | new title / new panel / panel gone on the dashboard | old title / panel gone / panel back |
| pipeline update / create / delete | new name / pipeline listed / gone from the list | old name / gone / (delete: refused, stays gone) |
| data source update / create / delete | likewise on the sources list | likewise |
| step update / create / delete | `n >= 77` / `first 5` listed / `first 33` gone on the pipeline page | old value / `first 5` gone / `first 33` back (the server DOES undo a step delete: "Undone.", and the step stays after the refetch; corrected in cycle 7) |
| output update / create / delete | likewise on the pipeline page | create: gone. UPDATE: the server has no undo path for an Output update (`no undo path for target.kind 'output' op 'update'`), so the screen keeps the new name. delete: refused |

Second tab: apply in another tab while this one is on the screen, then return to the conversation, then to the screen: the
screen shows the applied state. Late answer: the apply request is held 4 s, the reader leaves for the screen at once and waits
9 s ("no link"), or comes back to the conversation and follows the card's link first ("link").

Column "over the open page" (cycle 6): the reader is ON the screen, opens the assistant with Ctrl+J over it, applies the card
(and, when the server has an undo, clicks Undo), and the screen under it must show the state without leaving it. The step
rows (`step-update`, `step-create`, `step-delete`) were left out in cycle 5 on the ground that the pipeline page loads the
pipeline each time it is opened. That is true of a page opened AFTER the change and false of a page already open: it copies the
steps into its own state once (`usePipelineStepsSeed`). They are driven now, in every column.

| row | apply | undo (toast, on the screen) | undo (conversation) | second tab | late, no link | late, link | over the open page |
|---|---|---|---|---|---|---|---|
| dashboard-update | ok -> ok | ok -> ok | ok -> ok | RED -> ok | ok -> ok | ok -> ok | ok -> ok |
| dashboard-create | ok -> ok | ok -> ok | ok -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | ok -> ok |
| dashboard-delete | ok -> ok | ok -> ok | ok -> ok | RED -> ok | ok -> ok | skip -> skip | ok -> ok |
| panel-update | ok -> ok | ok -> ok | ok -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | ok -> ok |
| panel-create | ok -> ok | ok -> ok | ok -> ok | RED -> ok | ok -> ok | skip -> ok | ok -> ok |
| panel-delete | ok -> ok | ok -> ok | ok -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | ok -> ok |
| pipeline-update | ok -> ok | RED -> ok | ok -> ok | RED -> ok | ok -> ok | skip -> ok | ok -> ok |
| pipeline-create | ok -> ok | RED -> ok | ok -> ok | RED -> ok | ok -> ok | skip -> ok | ok -> ok |
| pipeline-delete | ok -> ok | ok -> ok | ok -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | ok -> ok |
| datasource-update | ok -> ok | RED -> ok | RED -> ok | RED -> ok | ok -> ok | skip -> ok | ok -> ok |
| datasource-create | ok -> ok | RED -> ok | RED -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | ok -> ok |
| datasource-delete | ok -> ok | ok -> ok | ok -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | ok -> ok |
| output-update | ok -> ok | RED -> ok | RED -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | ok -> ok |
| output-create | ok -> ok | RED -> ok | ok -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | ok -> ok |
| output-delete | ok -> ok | ok -> ok | ok -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | ok -> ok |
| step-update | ok -> ok | RED -> ok | ok -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | RED -> ok |
| step-create | ok -> ok | RED -> ok | ok -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | RED -> ok |
| step-delete | ok -> ok | ok -> ok | ok -> ok | n/d -> n/d | n/d -> n/d | n/d -> n/d | RED -> ok |

RED cells: before 22 of 92, after 0 of 92


## Not driven in the app

- Dashboard proposals (create): not in this grid. The existing `hel2043-dashboard-proposal-card` and
  `hel2043-proposal-card-follow-link` specs drive apply, the 409 second tab and the lost response; Undo is not offered for a
  dashboard proposal (the toast is for patch sets only).
- `n/d` in the second-tab and late-answer columns: those two columns are driven only for `dashboard-update`, `dashboard-delete`, `panel-create`, `pipeline-update`, `pipeline-create` and `datasource-update` (one or more rows per list kind) to keep the run to about 25 minutes. The other rows reach the same listener; they are not proven by this grid.
- `skip` in the "before" column of "late, link": the link was read the instant "Applied" appeared and had not rendered yet, so
  the test skipped itself (timing in MY spec, not a verdict). The after run waits up to 4 s for the link; the only `skip` left is
  `dashboard-delete`, whose card has no link because nothing is left to link to.

## How to run it, and what runs by default

Two specs, `e2e/hel2043-refresh-matrix.spec.ts` (the six cycle-5 columns) and `e2e/hel2043-open-page.spec.ts` (the cycle-6 column
"over the open page", the draft, late and layout cells). By default they run ONE cell per code path (83 s at 2 workers for both
files together); the whole grid is opt-in because it takes 8 minutes on one e2e shard leg (CI plans the file at the 49 s default):

    HELIO_REFRESH_MATRIX=1 npx playwright test e2e/hel2043-refresh-matrix.spec.ts e2e/hel2043-open-page.spec.ts --workers=2   # 94 cells, 484 s
    npx playwright test e2e/hel2043-refresh-matrix.spec.ts e2e/hel2043-open-page.spec.ts --workers=2                          # 17 cells, 83 s

A cell outside the default set is registered but skipped, with the reason "full refresh grid is opt-in: HELIO_REFRESH_MATRIX=1".
Default cells of the first spec are the ones red before cycle 5's fix and green after it (output-update Undo is excluded: it is
green only because the expectation changed), one per code path:

| Default cell | Code path it proves |
| --- | --- |
| dashboard-update, second tab | a conversation first loaded after another tab applied is "fresh" (`appliedSinceTabStart`) and refreshes the dashboards list |
| dashboard-delete, second tab | the reconcile removes a dashboard that was in the store before the list request (`knownBefore`) |
| panel-create, second tab | the loaded dashboard's panels are re-read (`refreshLoadedDashboardPanels`) |
| pipeline-update, second tab | `refreshListsForEdits("all")` re-reads the pipeline list (also covers pipeline-create) |
| datasource-update, second tab | `refreshListsForEdits("all")` re-reads the sources (also covers datasource-create) |
| pipeline-update, Undo toast | `undoPatchSet` re-reads the pipeline list (also covers pipeline-create) |
| datasource-update, Undo toast | `undoPatchSet` re-reads the sources (also covers datasource-create) |
| output-create, Undo toast | `undoPatchSet` re-reads the open pipeline page (Outputs); the cell first asserts the applied state, then Undo (5 of 5 red with the undo refresh removed) |
| datasource-update, Undo from the conversation | the same `undoPatchSet` refresh, started from the chat screen (also covers datasource-create) |
| dashboard-update, late answer without the link | an apply answered after the reader left still refreshes (green before the fix: a guard for the late path, not a red) |

Default cells of the second spec (cycle 6, each red on the tree before the fix, green after; `evidence/cycle6-open-page-red.json`):

| Default cell | Code path it proves |
| --- | --- |
| step-update / step-create / step-delete, over the open page (apply, then Undo where the server has one) | the open pipeline page adopts the saved definition (`syncWithSaved`, signal `definitionChangedOutside`) |
| step-update, answered late, page open | the same, when the answer arrives after the reader opened the page |
| step-update, a draft is open when it lands | the draft is kept and the stale notice shows (`markStale`); Reload re-bases it |
| layout, a drag not saved survives an apply, and is saved | `withPendingLayoutKept` |
| layout, a drag not saved, then the assistant creates a panel: saved or told | `withPendingLayoutKept` plus the stored-layout repair waiting for the pending change (`useStoredLayoutRepair`) |

The late-answer cells wait for the delayed apply response itself (`page.waitForResponse`) instead of a fixed 9 s, then assert with
the usual retrying expectations.

## How the after column was run

The "after" column is `evidence/cycle6-matrix-after.json`: one full-grid run (`HELIO_REFRESH_MATRIX=1`, both specs, 94 tests, 93
passed and 1 expected skip) on the final tree. The "before" column merges `cycle5-matrix-before.json`, `cycle5-matrix-before-b.json`
and `cycle6-matrix-before-new.json` (the step rows and the "over the open page" column, run on the tree without the cycle 6 fix).
`output-update` Undo (both undo columns) was red before cycle 5 because my spec assumed an undo exists; the server has none, so the
spec now expects the screen to keep the applied state: that cell is `ok` after, but it is NOT a fix. `output-create | apply` and
the whole "undo from the conversation" column were first run with two mistakes of mine (the card has no Undo button; an Output
create needs a `nodeStepId`), so their "before" is the re-run `cycle5-matrix-before-b.json`. The cycle 6 layout, draft and late cells
(not part of the table: they are not one per row) are in `cycle6-open-page-red.json` (before) and the same after file.

## What the first fix got wrong, and the grid caught

My first version of change request 2 keyed "this conversation was already loaded" on `proposalOutcomes.byConversation`. All
second-tab cells stayed red in the app with the jest case green: the real server returns a conversation with nothing decided
WITHOUT `proposalOutcomes`, so the slice never recorded it, and the jest case (which passed `proposalOutcomes: []`) could not see
that. The case now omits the field. The final rule (design D8) records every loaded conversation in `proposalOutcomes.loaded`, and
also treats an outcome stamped after this tab started as fresh.

## Findings outside this refresh (not fixed)

1. The server offers Undo but has no undo path for an Output update (`no undo path for target.kind 'output' op 'update'`); the
   toast shows developer wording that counts edits from 0. A delete of a dashboard, pipeline, data source or Output is likewise
   refused as "structurally unrecoverable" after Undo is offered. Nothing is falsely reported as undone (the cells whose undone
   check is "keeps the applied state" hold). Backend or product decision.
2. The command palette keeps a recent-visit entry for a deleted dashboard. Observed in the running app: with an empty query the
   palette lists "Doomed board ..." among the recents after the delete was applied; typing the name shows no such entry (only
   "Ask the assistant"); clicking the recent entry lands on `/dashboards` with "Failed to load panels. Retry". The recents prune
   runs only when a list fetch succeeds, not on `dashboardRemoved`. Reported, not fixed.
3. `applyPatchSet` (the old patch-set review page, retiring with HEL-2156) does not call the shared lists refresh; the card's
   listener does. Not changed.
4. The matrix itself is driven at 1280 px, light theme only; the hel2043 and hel2042 card specs run at both widths and themes.

## Survey: state a live page holds when the assistant lands (cycle 6)

The class: the assistant opens over a live page, so an apply or an Undo lands while that page holds local state. For each kind of
state, what must happen, what happened before this cycle, and what happens now. "Driven" means an e2e spec or a jest test runs
it; "read" means only the code was read.

| Local state on the open page | Apply lands | Undo lands | Before | Now |
|---|---|---|---|---|
| Pending layout change (a drag, not saved), apply of a panel rename | name and appearance arrive, the drag stays pending and saves | same | drag discarded, "Unsaved changes" gone, server never got it (driven, Q2) | kept; Save now saves it (driven: `layout | a drag that is not saved survives...`) |
| Pending layout change, apply that creates a panel (the server layout version moves) | the drag stays; the save is accepted or meets the version conflict and its message | same | discarded (driven) | kept; saved or told, never lost (driven: `...then a panel is created...`) |
| Pending layout change, Undo of a dashboard edit | the drag stays | -- | not driven in the app (the evaluator's L2/L4 drove Undo of a pipeline or panel edit: kept) | the same `withPendingLayoutKept` on the Undo path (jest: `proposalOutcomeListeners.pendingLayout.test.ts`) |
| Page's own copy of the pipeline steps, no draft: step update, delete, create | page shows the new steps and re-runs analyze | same | page kept the old steps, no notice (driven, Q1/S1/S2) | adopts the saved definition (driven: every `step-*` over-the-page cell, the late cell, Undo) |
| Pipeline draft open: step edit lands | draft kept, "This pipeline changed since you started editing" shown, Save & run refused until Reload | same function | draft kept, no notice until a save was refused (driven, V3) | notice at once, draft kept, Reload re-bases it (driven: `...a draft is open when it lands`) |
| Pipeline draft open, an unrelated apply lands | nothing | nothing | draft kept (driven, W1) | unchanged: the saved definition equals the page's, so nothing happens (jest: `usePipelineDraftSave.outsideChange.test.tsx`) |
| Pipeline page, the page's own Save & run | no adopt, no notice | -- | -- | the signal comes only from an assistant apply or Undo; a save by the page is not one, and an equal definition does nothing (jest) |

### Forms and inline edits, driven in the running app (cycle 6, second round)

Driven with Playwright against the dev build, each with unsaved input typed, then the assistant opened, a patch applied that edits the
SAME object (update), then Undo, and once a patch that DELETES it. Raw logs: `evidence/cycle6b-survey-*.txt`. Two facts about the app
frame every row: (a) `Ctrl+J` does nothing while the focus is in a text field or while a modal overlay is open (`useShortcut`,
`isTypingTarget`, `isOverlayOpen`; by design and older than this ticket), and (b) the "Open assistant" button exists on the
pipeline and source pages but not on the dashboard screens. So a reader reaches the launcher with a field still typed in only
where a blur keeps the field.

| Form (typed, unsaved) | How the launcher was reached | Typed text | Form | What is written after, and where it comes from |
|---|---|---|---|---|
| Dashboard inline rename (list row) | blur first: Tab commits the name at once (`onBlur` is `commitRename`) | committed to the server before the assistant opens | closed | update: apply gives "v2", Undo gives back the typed name (the stored value the patch saw). Delete: removed. Nothing silent |
| Panel inline rename (title field, Enter stages it) | Ctrl+J | a STAGED edit. Before this cycle the refetch after the apply or Undo dropped it from the screen but kept it queued, and it was written later over the applied or undone state (screen "Orders", server then "Typed") | closed | **Defect, fixed**: the list read shows a still-staged title again (`fetchPanels.fulfilled` re-overlays `pendingPanelUpdates`, as HEL-1828 already did for every save response), and the flush writes what the screen shows. Delete: NOT handled by the assistant change: the staged edit of a deleted panel is still queued, its flush answers 404 for the whole `updateBatch` and the page shows "Failed to save panel changes." (the same with the page's own Delete, and when another client deletes the panel; predates this ticket, reported, not fixed) |
| Panel settings sheet (title and background; "Save panel settings" stages) | Ctrl+J after the sheet is closed | same as the row above | closed | same defect, same fix. The sheet is modal: with it open Ctrl+J does nothing (recorded, not a defect) |
| Pipeline name (inline rename on the pipeline page) | Open assistant button (Ctrl+J is blocked in the field) | the blur of that click closes the field before the assistant opens (`onBlur` cancels; older than this ticket); the text is gone before the apply | closed | the apply's name is shown, Undo restores the old one, delete removes the pipeline. The text is lost by the app's blur-cancel, not by the apply |
| Source name (rename field in the source detail panel) | Open assistant button | same: closed by the blur | closed | server "v2", then the original after Undo, then removed on delete; nothing is written from the closed form |
| Pipeline Output editor sheet (name typed) | Tab out of the field, then Ctrl+J | kept in the field after the apply (the sheet is not reseeded) | open | "Save" writes the typed name over the applied one: an explicit save of visible text, not silent. Observation: the "Applied" toast sits over the sheet footer and intercepts a mouse click on Save (keyboard works) |
| Step config form in a pipeline draft (value typed, Tab out) | Ctrl+J | kept (the draft is untouched) | open | the draft stays, the "changed since you started editing" notice shows, Reload re-bases it (e2e cell); same for a step delete |
| Pending dashboard layout, patch deletes a panel, then Save now | Ctrl+J | the drag stays pending ("Unsaved changes", "Save now") | -- | Save now writes the dragged layout (server layout v3, deleted panel gone, no conflict message) |
| Pending dashboard layout, panel create applied, Undo, then Save now | Ctrl+J | the drag stays through apply and Undo | -- | Save now accepted after the Undo (server v4 then v5) |

Comparison with the other-tab case: the lost-on-refetch fault was reachable before this ticket through a panel create or duplicate on
the same screen (`markDashboardPanelsStale`, then `fetchPanels`, with a title staged), so it predates the ticket; it is fixed at its
cause (the list read) rather than at the assistant's call site. A second tab's apply never reaches this tab's list, so there is no
equivalent sequence to compare for the staged title.

Appearance popover (driven in cycle 7 by the evaluator, probe F1): it does NOT send a PATCH on change. It holds a draft until Save, and a
dashboard refresh closes it and drops the unsaved pick; the page's own layout save does the same (F2), so that predates this ticket
(reported, not fixed). The source settings (merge-patch) form sends only the keys the reader touched (driven by the evaluator: form
and typed value kept, only `{"config":{"rowCap":3000}}` sent).

## Ways out of the stale-draft state (cycle 7)

"Stale" is the draft flag `staleRestored` (set by `markStale`, by a kept draft restored over steps that changed, or by a refused
Save & run's local notice). The page then shows the draft over the OLD saved steps plus the notice "This pipeline changed since you
started editing." and a "Reload the saved pipeline" button. Cycle 6 made Discard a way out that dropped the flag and the notice but
left the old steps, which is the defect of evaluation-6. The rule now (design.md D8): **no way out leaves the old steps on screen
without the notice**, with ONE known exception (row 13b): "Discard draft and undo" where both the undo and the follow-up read fail. A way out either shows the saved pipeline, or keeps the notice.

| # | Way out | Expected | Actual (driven in the running app unless noted) | Test |
|---|---|---|---|---|
| 1 | Discard, desktop header | page shows the applied step (n >= 77), notice and Discard gone; one read of the saved pipeline | as expected. Before the fix: page showed n >= 11, no notice (red) | e2e `hel2043-open-page` "then Discard (desktop)" (default run); jest `usePipelineDraftSave.discardStale` |
| 2 | Discard, phone actions (`MobilePipelineActions`) | same | as expected | e2e "then Discard (phone)" (opt-in grid) |
| 3 | Discard, first tick: `overlayRef` still holds the discarded overlay | the saved definition is adopted, not flagged stale again | as expected: the overlay is read only after the read has returned | jest "adopts the saved definition, even while overlayRef still holds the discarded overlay" |
| 4 | Discard, definition read FAILS (offline, 404, pipeline deleted while stale) | the notice stays with "Reload the saved pipeline" (which reads it again); nothing is adopted; the old steps are never shown without a notice | as expected | jest "keeps the stale notice, and shows nothing adopted, when the read fails" |
| 5 | Discard, read is LATE and the reader starts a new edit before it returns | the new edit is kept, flagged stale over the steps it was made from; nothing is adopted under it; notice stays | as expected | jest "keeps a new edit made while the read was out..." |
| 6 | Discard, read returns the steps the page already shows | notice dropped, nothing adopted | as expected | jest "drops the notice when the saved pipeline turns out to be what the page shows" |
| 7 | Discard while the read is out | the stale notice is up at once (never old steps with no notice) | as expected | jest "shows the stale notice, not the old steps, while the read is out" |
| 8 | Discard on a draft that is NOT stale | pure client action, no request | as expected | jest "a normal Discard makes no request" |
| 9 | Discard while a save is in flight | notice up; the read happens when the save settles | as expected | jest (in-flight rows) |
| 10 | Reload the saved pipeline | draft kept as a diff over the new base, notice gone; edits whose step is gone are dropped and counted | as expected | e2e "a draft is open when it lands" (default); jest `usePipelineDraft.staleExits` |
| 11 | Save & run refused | notice and draft stay, nothing saved | as expected | e2e `hel2043-stale-exits` "Save and run refused" (opt-in grid) |
| 12 | Save & run after Reload | saves; draft and notice gone | as expected | same cell, second half |
| 13 | "Discard draft and undo" (the page's own "Saved." toast with a newer draft) | undo adopts the saved pipeline after the undo; when the undo is REFUSED (409) after a stale draft was discarded, the saved pipeline is read, so the page does not keep the old steps | as expected when the read works. Unreachable from the assistant's toast (its Undo does not go through this notice; see row 15) | jest `usePipelineDraftUndo.sessionEpoch`; existing `PipelineDetailPage.draftMode.saveReload` |
| 13b | "Discard draft and undo" where the undo is refused AND the follow-up read fails | the old steps with the stale notice | **Known exception.** Only the undo message ("Undo was refused...") is shown, no stale notice; the page keeps the old steps. Nothing is lost: the next Save & run is still refused with the stale notice, which offers Reload | jest: the refusal read is covered (row 13); the double failure is not tested and not driven |
| 14 | Plain page Undo with no draft | page adopts the undone pipeline | as expected | existing matrix cells, `usePipelineDraftUndo.sessionEpoch` control |
| 15 | The assistant's own Undo while the draft is open (the saved steps go back to the draft's base) | steps are right (n >= 11); the notice stays (cautious: nothing re-checks that the base is back); Discard then clears it | as expected (leftover M7: cautious, not wrong; left alone) | e2e "the assistant's own Undo while the draft is open" |
| 16 | Undo of the last draft edit so no draft is left | the flag stays with the notice until Reload or Discard, so the old steps are never shown without it | as expected | jest `usePipelineDraft.staleExits` (Discard and Reload both clear flag and overlay together) |
| 17 | A second assistant apply | still stale, nothing doubled | as expected | jest "a second markStale changes nothing" |
| 18 | A pipeline deleted while stale | the definition read fails and is swallowed; the old steps stay WITH the stale notice (nothing hidden) | driven by the evaluator (probe, deleted by another client): the page kept the old steps with the stale notice for the 2.5 s watched; it does not switch to a not-found state | jest row 4 (the failed read) |
| 19 | Navigate away and back | the kept draft is restored, flagged stale because the saved steps differ from its base | as expected | e2e "navigating away and back" (opt-in grid) |
| 20 | Reload of the browser tab | same as 19; Discard then shows the saved step and drops the notice | as expected | e2e "a reload of the browser tab" (opt-in grid) |
| 21 | An assistant change lands while a save is in flight, save succeeds | the change is read when the save settles, not at the next save; the page ends on the applied step | driven by the evaluator (200 held 8 s, apply lands meanwhile): page 77, server 77, no notice, no draft | jest "is read when the save SUCCEEDS, and the page ends on the applied step" (red with the read in the `finally` removed) |
| 22 | same, save refused or throws | same | as expected (jest, refused) | same |
| 23 | no change landed while saving | no extra read | as expected | jest "is not read at all when nothing was missed" |

Not driven in my own runs: rows 4 to 7, 9, 17, 18 and 21 to 23 (jest). The evaluator drove rows 18 and 21 and the held-save case (probe M1) in the browser. Row 13b is neither tested nor driven.

## Output edits on the open dashboard, and every screen that shows an Output (cycle 8)

The defect (skeptic-final-2 CR1): an applied Output update did not show on the open dashboard, and a reload brought the old chart back.
**Cause, confirmed by a probe before any fix** (`evidence/cycle8-e2e-red.json`; probe run: server annotation "New note", panel "OLD", and
**0** `GET /api/outputs/:id` requests in the 6 s after the apply): `useOutputMeta` read the Output once on mount or id change and nothing told a
mounted panel to read again; `invalidateAll()` only ran for this tab's own 200, and the module cache kept serving (and a warm copy kept
capturing) the old config. A reload then restored the old config from the warm copy that was captured with it.

The fix is in ONE place: `refreshListsForEdits` (the outcome listener passes "all"; Undo passes its edits) calls `refreshHeldOutputs()` for
a pipeline, step, Output or data source edit. It drops every held Output result (`invalidateAll`), the held Output metadata (so nothing
stale is served or captured into a warm copy), and every held provenance chain, then tells every mounted `useOutputMeta` to read its own
again. A panel keeps what it shows until the answer arrives (no loading flash, rows untouched, one request per Output however many panels
share it, an answer that lands after a newer one is dropped, a failed read keeps what is shown, a 404 clears it). Only an apply or an Undo
does this: a run or an ordinary edit still fetches nothing.

Every screen that shows an Output (or what it carries), from the code:

| Screen | Reads from | Held how | Covered by |
|---|---|---|---|
| Panel on the open dashboard (config, chart type, annotation) | `useOutputMeta` via `PanelCardBody` | `outputMetaCache`, warm copy | fix (cells 1 to 5, 9) |
| Panel fullscreen detail view | `useOutputMeta` via `usePanelDetailData` / `OutputPanelSection` | same | fix (cell 6) |
| Panel's provenance popover (pipeline name, source names) | `provenanceCache` | page-lifetime cache, evicted by run events only | fix (cells 7, 8) |
| Panel picker / Output list on the pipeline page | `outputsSlice.items[pipelineId]` | store | `refreshListsForEdits` (cycle 5 grid, rows `output-*`) |
| Command palette Outputs | `outputsSlice.allItems`, loaded on the first open | store | cell 10 (stale before the fix: `allItems` was not re-read after an apply or an Undo; now `refreshListsForEdits` calls `refreshAllOutputs`, 7ba51fccf) |
| Old `/patch-sets/review` page | n/a | the page that applied it | not in scope (it reloaded the board itself) |

| # | Cell | Expected | Actual before | Actual after | Test |
|---|---|---|---|---|---|
| 1 | Output update, Ctrl+J over the open board, apply | board shows the new config at once; after a reload too | old chart (0 requests), and old again after a reload | new config at once and after a reload | e2e `hel2043-output-board` "Ctrl+J over the open board" (default run) |
| 2 | Output update from /chat, response lost, settled by the poll, then the board and a reload | new config | old | new | same file, "response lost" (opt-in grid) |
| 3 | Output update applied in another tab first (409 here), board open | new config, also after a reload | old | new | same file, "another tab applied it first" (opt-in grid) |
| 4 | Undo of an Output update | the server has no undo for an Output update, so the panel keeps the applied config, also after a reload | (old config, same defect as cell 1) | applied config kept | same file, "Undo" (opt-in grid) |
| 5 | Output update from /chat while the board is NOT open, then a fresh load of the board | new config | old (a stale entry captured by the page on its way out; `evidence/cycle8-stored-red.json` is the red) | new | same file, "while the board is not open" (opt-in grid) |
| 6 | Output update while the panel's fullscreen view is open | the view shows the new config | old (red `evidence/cycle8-e2e-red-b.json`) | new | same file, "fullscreen detail view" (opt-in grid) |
| 7 | Pipeline rename: provenance popover of a panel on the board, reopened after the apply and after a reload | new name | old name (popover cache, red `evidence/cycle8-prov.json`) | new name | same file, "provenance popover" pipeline (opt-in grid) |
| 8 | Data source rename: same popover | new name | old name (same) | new name | same file, datasource (opt-in grid) |
| 9 | Output create on the pipeline page and the pipelines list | present | as expected (cycle 5) | as expected | cycle 5 grid, unchanged |
| 10 | Output rename / create in the command palette (opened before the apply) | new name present, old absent | stale: the palette list (`outputs.allItems`) was not re-read, so a renamed or created Output was not found and a deleted one was still listed (the e2e palette tests could not fail, so they did not show it) | new name present, old absent after an apply and after an Undo (`refreshListsForEdits` -> `refreshAllOutputs`, 7ba51fccf); the palette tests now match the Output's own row, like cells 1 to 8 | same file, "command palette" x2 (opt-in grid); red 3 of 3 without the fix, see "The palette tests (CR2)" |

Unit coverage: `useOutputMeta.refresh.test.tsx` (new config without loading, no request without an apply, two panels one request, an
older answer dropped, a failed read keeps it and a 404 clears it, unmount stops listening), `proposalOutcomeListeners.outputs.test.ts`
(this tab's 200, a 409 or the poll, a conversation response settling applying to applied, a conversation already loaded now showing it
applied; and nothing for a dashboard proposal, a failed apply or an outcome applied before the page loaded), `refreshListsForEdits.test.ts`
(an apply and an Undo of Output, pipeline, step and data source edits; none for panel or dashboard edits), `outputMetaCache.refresh.test.ts`
and `provenanceCache.refresh.test.ts`. Red for these: `evidence/cycle8-jest-red.json` (listener and refresh tests, with the call removed)
and `evidence/cycle8-jest-red-hook.json` (hook tests, with the subscription disabled).

**Another client PATCHes an Output and this tab reloads the board (skeptic follow-up 1), from a run** (probe, `evidence/cycle8-other-client.txt`):
NOT covered, and left alone. A reload right after the PATCH showed the new config (the page's own capture on the way out had not
landed). After leaving the board, waiting for the browser copy to be written, PATCHing from another client and loading the board afresh,
the panel showed the config from before the PATCH: the stored copy is accepted because an Output config change does not move the
dashboard's content signal, and this tab never learned of the change. The apply path cannot reach it (nothing in this tab knows). Main
behaves the same (the skeptic's run). A fix needs the server's change signal to cover an Output config edit.

**Also found, left alone:** nothing else of a different cause. Held history for an Output (`outputHistoryCache`) holds run snapshots that a
config or name edit does not change; the rows window is keyed on the query, not the config; both are untouched by design.

## Tables and Home while the assistant applies (cycle 9, evaluation-8)

**Survey first: what holds its own copy of an Output, panel, dashboard, pipeline or source after mount** (read from the code; "run" means a
Playwright or jest result named here, "not run" means I read it and did not drive it):

| Holder | Holds, seeded | Re-reads | Apply or Undo can land while mounted? | Reaches it now | Known by |
|---|---|---|---|---|---|
| `useOutputMeta` | the Output, from `fetchOutputMeta` | mount, id change, and (cycle 8) an apply or Undo; cycle 9: the mount read is numbered too, failure path included | yes | yes | jest `useOutputMeta.refresh.test.tsx` incl. the old-first-read cases (red `evidence/cycle9-jest-red-b.json`) |
| `outputMetaCache`, `provenanceCache` | Output / provenance by id | cleared on refresh (cycle 8) | yes | yes | cycle 8 jest and e2e |
| `usePanelSortFilter` | the table panel's active sort and filter, seeded when `output.id` changes | now also follows `onSortChange` / `onFilterChange` from the table's adoption | yes | yes | e2e sort and filter cells (red `evidence/cycle9-e2e-red.json`) |
| `useTableRows` / `useSortedRows` | filters and sort, seeded at mount | a saved value that changes later is adopted by `useTablePersistedState` (`setSort`, `setFilters`) | yes | yes | jest `TableRenderer.appliedConfig.test.tsx` (red `evidence/cycle9-jest-red-table.json`) |
| `useTablePersistedState` | pinned count (seeded at mount), pending sort / filter / pin writes | adopts a changed saved sort, filter or pin set; a reorder that arrives by refresh never writes | yes | yes | same jest file and the pins cell (page sent a PATCH before, none now) |
| `filterCapabilitiesStore` | per-Output operators, 5 minute TTL | cleared on refresh, hosts ask again | yes | yes (found in this survey) | jest `filterCapabilitiesStore.test.ts`; not driven in the app |
| `homeSummarySlice` and `HomePage` | the summary, read on mount and on a tab becoming visible | now also when an apply or an Undo lands (`subscribeEditsApplied`, kept data, no loading state) | yes | yes | jest `HomePage.followsApply.test.tsx`, e2e Home cells |
| `useShelfContent` | panels, Output names, units and history of the shelf dashboards, one read per visit | now re-read on the same signal, replacing each dashboard's content once, whole | yes | yes | same; red `evidence/cycle9-e2e-red-home.json` |
| `OutputEditorSheet` / `useOutputKindState` | an editor draft, "seeded once per mount" | never: it is the reader's draft, deliberately local | yes (Ctrl+J opens over it) | no, by design | cycle 6 and 7 stale-draft handling (the draft is flagged, not replaced) |
| `panelStatusStore`, `useSavedOutputRows`, `outputHistoryCache`, `metricComparisonStore`, `insightChromeStore`, `usePipelineOwnership`, `restoreMarkers`, `pipelineRunFanout`, `formSchemaRequests`, `dashboardFoldersSlice.previousFilings` | run status, saved rows, run snapshots, comparison data, ownership by pipeline, in-flight requests | on their own triggers | yes | not changed | read only, NOT run: none holds an Output config, name, panel title or pipeline name that an apply edits (run data and ownership are not what an apply writes) |
| browser stored copy of a board (`warmCache`) | the dashboard and its panels as last left | on a fresh page load | n/a (a page load) | no | HEL-2172 class, not touched; see below |

**Cause for tables, confirmed by a probe before the fix** (`evidence/cycle9-e2e-red.json`, all 9 cells red against the cycle-8 tree): the panel
read sort, filters and pins once; the pin cell showed the page's own `PATCH /api/outputs/:id` right after the apply, with the pin count held
from first mount, so the server ended with one pin.

**Rule chosen for a reader's pending local change when an apply arrives (per field, independent):**
- the saved value of that field is unchanged since the last look: nothing happens (typed filter, reader's own sort, scroll, page, widths,
  selection stay, nothing is sent);
- the saved value changed and equals what the reader has: nothing to adopt;
- the saved value changed and differs: THE APPLIED VALUE WINS. A write pending for that field (inside its debounce) is dropped, so neither
  the debounce nor the unmount flush can put the old value over it. A write pending for another field is kept and goes out as before;
- adoption never writes (the server already holds it); a viewer who cannot write adopts the same way; StrictMode's second effect run sees
  unchanged keys and does nothing;
- the reader's own column reorder still persists the pins (the guard is the refresh flag `configFromRefresh`, set only for an Output a refresh
  read delivered).
Rejected alternative: remount the table on every refresh. It would reset typed filters, scroll, page and widths on a refresh that changed
nothing the reader sees.

| # | Cell | Before (cycle 8 tree) | After | Test |
|---|---|---|---|---|
| T1 | table pins applied over the open card | the page sent `PATCH {"pinnedColumns":["amount"]}`; the server held one pin | no PATCH; the server keeps both pins; the card shows both pinned | e2e `hel2043-table-board.spec.ts` (default run) |
| T2 | table sort applied: card, fullscreen, phone | header `aria-sort` stays "none" | "descending" in all three | same file (opt-in grid) |
| T3 | table filter applied: card, fullscreen, phone | all three rows | only west rows | same file (opt-in grid) |
| T4 | Undo of a table config edit | not driven: the server has no undo for an Output update | n/a | the server refuses (`no undo path for target.kind 'output' op 'update'`) |
| H1 | open Home, pipeline renamed by an apply | old name until Home is reopened | new name, old name gone | e2e (default run) |
| H2 | open Home, key-number panel renamed | old title, and (first try) the strip blinked out while reading | new title, no blink | e2e (opt-in grid) |
| H3 | open Home, Output name, unit, pipeline delete | not driven in the app | the same re-read serves them | jest `HomePage.followsApply.test.tsx` covers the re-read, not each field |
| H4 | Home left before the apply | no request | no request | jest "an unmounted Home makes no request" |

**Not covered, same as main:** HEL-2172 (a fresh page load shows the stored browser copy of a board). Nothing in this cycle touches the stored copy; a table
config edit has the same shape there as a chart edit (cycle 8, `evidence/cycle8-other-client.txt`), and I did not drive it for tables.

### Second round (cycle 10): the table learns from its own writes, and the "read only" holders

**Own writes** (jest `TableRenderer.ownWrites.test.tsx`, red `evidence/cycle10-jest-red-own.json`: 9 of 11 fail against the cycle-9 code for the named
cause; the 2 that passed are "a FAILED own write leaves the known value alone" and "the reader's own reorder still persists pins", both
green on both versions and left as they are). For sort, filter and pins, the parent's `onSortChange` / `onFilterChange` checked:
(a) typing inside the debounce survives a refresh that brings back the value the reader already saved; (b) a refresh that brings the
value the table was mounted with, after the reader saved another, is adopted; an own write in flight when the apply lands: a refresh
bringing the in-flight or the old value changes nothing; an applied value wins on screen, the Output is read again when the write
settles (success or failure), and the screen follows what the server ended on. Driven in the app over a real apply for the filter
(`e2e/hel2043-table-own-writes.spec.ts`, red `evidence/cycle10-e2e-own-red.json`, green `evidence/cycle10-e2e-own-green.json`): the
reader's "west" (write held in flight) survives an unrelated pipeline rename and the server ends on "west"; an apply that clears the
filter replaces the "west" the reader saved after mounting without one.

**The reader's own column reorder after a refresh (CR2, item 2).** Code path: `columnOrder` reaches a mounted table only as
`readTableConfig(output.config).columnOrder` in `OutputPanelContent`, from the Output object the panel holds (`useOutputMeta`, or
`PanelCardBody`'s). That object changes only on a mount or id read, or a refresh read; no table control reorders columns (the Output
editor writes the Output and the open board learns of it only through a refresh or a remount). So an order change is either a refresh
delivery or a remount. The cycle-9 flag stayed true while the panel held a refresh-delivered object, so a remount from the retained
cache, or a panel switched to another cached refresh-delivered Output, would have skipped a pin write it should have made. Now the
number is a change signal, not a state, and the adoption (not a flag) makes the reorder effect see "nothing to write" for a
refresh-delivered order; any other order change writes as before (jest "still persists pins when the order changes without a new refresh").

**Holders the cycle-9 list had only read** (each judged again, with a run or a code fact):

| Holder | Result | How known |
|---|---|---|
| `filterCapabilitiesStore` | FIXED: each load owns the entry object it set; an older load, successful or failed, never lands on a newer one | jest: older lands while the newer loads, after it, and fails (red `evidence/cycle10-jest-red-caps.json`: 2 of 3 failed; the "lands after the newer" case was already green) |
| `panelStatusStore` | FIXED (same cause: held Output-derived state, here the data-invalid badge): reads each listened dashboard at once on refresh; none when nobody listens | jest `panelStatusStore.refresh.test.ts` (a repaired Output clears the badge without waiting 15 s), red `evidence/cycle10-jest-red-holders.json` |
| `useSavedOutputRows` | FIXED (same cause): drops the saved rows, a column still showing them reads again | jest `useSavedOutputRows.refresh.test.tsx`, same red file |
| `outputHistoryCache` + `metricComparisonStore` | already follow, no change: the history view is computed from (history, config) at render, a point from another field or aggregation is dropped; `compare` changes make `useOutputHistory` read again once; the comparison store republishes from the derived view | jest `useOutputHistory.compare.test.tsx` GREEN on the unchanged code (`evidence/cycle10-jest-history.json`), existing `metricHistoryView.test.ts` identity cases |
| `formSchemaRequests` / `FormPanelView` schema | cannot be reached: a dataset's declared schema is not editable by any patch-set edit (a dataSource update is name-only, pipeline and step edits do not change it); the request map holds only in-flight requests and drops each on settle. One related case, same as main: an apply that DELETES the bound source leaves the form showing its schema until remount (a submit then fails) | code fact; not run; not fixed (re-reading would wipe a form being filled) |
| `insightChromeStore` | cannot be reached: it holds what the mounted body publishes (the stored render's time and its refetch); an Output edit does not re-render the insight (only a run or an explicit request does) | code fact; not run |
| `usePipelineOwnership` | cannot be reached: a pipeline's owner is not editable by an apply (pipeline update is name and description); a deleted pipeline's entry is never read again | code fact; not run |
| `restoreMarkers` | cannot be reached: warm-restore markers consumed once on mount, no content | code fact; not run |
| `pipelineRunFanout` | cannot be reached: a registry of run-event listeners by pipeline id, no content | code fact; not run |
| `dashboardFoldersSlice.previousFilings` | cannot be reached: the previous folder of the reader's own in-flight move, for rollback; a patch set cannot move folders | code fact; not run |

**Home, driven** (`e2e/hel2043-table-board.spec.ts`, opt-in): Output unit (stale before, "ZEDS" after), Output delete (the key number is
gone), pipeline delete (gone from the timeline), pipeline rename and panel rename (cycle 9). Red with the notifier made a no-op:
`evidence/cycle10-e2e-red-home.json` (5 of 5). An Output's NAME reaches Home only for a panel without a title, and the server refuses a
blank title, so that case cannot be built from the API; the rename of an Output is covered by the same re-read (jest). Home opened during its
first load when the apply lands: jest "an apply that lands during the first load ends on the new data" (GREEN on the summary path; the shelf
path now starts that load over instead of leaving the status "idle").

### Third round (cycle 11): the store survey, the all-Outputs list, the palette tests

**Survey from the store side** (every field of the root reducer's slices that holds dashboards, panels, Outputs, pipelines, steps,
sources or folders, and every module-level holder of the same; the component survey above missed the first row). "Nobody" is
the answer looked for; each row says what was done.

| Holder (field) | Holds | Loaded by, once? | Shown by | After an apply / an Undo | Proof | Verdict |
|---|---|---|---|---|---|---|
| `outputs.allItems`, `allStatus`, `allError` | every Output the user owns | `useResourceIndexing` (palette open, when idle or failed), `useDashboardProposalReviewData` and `CombinedProposalReviewPage` (when idle): LOAD ONCE | the dashboard proposal card and review page (bound Output names, "not found"), the palette, `storeNameIndex` | NOBODY before this round | jest `refreshListsForEdits.allOutputs.test.ts` (red `cycle11-jest-red-allouts.json`: 5 of 8), e2e `hel2043-card-output-names.spec.ts` (red `cycle11-e2e-red-card.json`) and the three palette cells (red `cycle11-e2e-red-palette.json`) | FIXED: `refreshListsForEdits` reads it again when its status is not idle (apply and Undo), by `refreshAllOutputs`: the shown list and status stay while it is read, a read replaces only if no newer read started (`allRequestId`), a failed re-read keeps the list (and ends `failed` only if it replaced a load that never finished) |
| `outputs.byPipeline`, `listStatus` | Outputs per pipeline | `usePipelinePageLoad` on every page open; `refreshListsForEdits` for the open one | pipeline page, Output sheets | the open pipeline re-read; another pipeline re-read when opened | matrix rows output-* (driven) | no change |
| `outputs.capabilities`, `previewByKey`, `previewStatus` | node capabilities and previews per pipeline/step/Output | `useOutputSheetNode` on every sheet open; previews reset by a run | Output editor sheet, rail chips | re-read at the next sheet open; a step edit does not reset previews of the OPEN page (judged by reading; main: same for the page's own edits made elsewhere) | not run | no change, reported |
| `pipelines.items`, `status` | pipeline summaries | `fetchPipelines` (guarded), `refreshPipelineList` on every palette open and by `refreshListsForEdits` | sidebar, pipelines list, palette | re-read (`refreshPipelineList`) | matrix pipeline-* rows | no change |
| `pipelines.currentPipeline*`, `steps`, `stepsStatus` | the open pipeline and its steps (per-id map) | `usePipelinePageLoad` on every open (not read anywhere else) | pipeline page | the open one re-read and adopted or flagged stale (cycle 6/7); a non-open id is re-read at its next open | matrix step-* rows, `hel2043-stale-exits` | no change |
| `pipelines.runHistory*`, `run*` | run results | page open / a run | pipeline page | an apply does not run anything | -- | cannot be reached |
| `scheduledItems` | next run per pipeline, and the pipeline's NAME in a source row's meta | `ResourceContextList` mount, then at most every 60 s | the sidebar rows (next run; source rows show `pipelineName`) | NOBODY: a pipeline rename or delete applied while the sidebar list is mounted shows the old pipeline name in a source row for up to 60 s (then at the next mount) | read | NOT FIXED: not a screen of the conversation flow; main does the same for a rename on the pipeline page (nothing but the mount and the 60 s age re-reads it). Reported |
| `sources.items`, `status`, `references*` | source list; which pipelines reference a source | `fetchSources` (guarded), page open for references | sidebar, sources page, palette | items re-read by `refreshListsForEdits` (dataSource edits, pipeline create/delete); references re-read at the page open | matrix datasource-* rows | no change |
| `datasetRows`, `sourceSamples` | rows / samples of one source | source page, `useSourceSamples` on the pipeline page | source detail, step previews | a patch set cannot edit rows (a data source update is name-only); samples re-read at the page open | code fact | cannot be reached |
| `dashboards.items`, `selectedDashboardId` | the user's dashboards | `fetchDashboards`; the outcome listener | boards, sidebar, tabs, palette | upserted/removed by `refreshAfterApplied` (apply); Undo by `undoPatchSet` | matrix dashboard-* rows | no change |
| `panels.items`, `loadedDashboardId`, pending overlays | the loaded dashboard's panels | `fetchPanels` | the board | the loaded dashboard re-read (apply and Undo) | matrix panel-* rows | no change |
| `layoutHistory.byDashboard` | undo/redo stacks of layout snapshots per dashboard | drag, resize, tidy | Ctrl+Z / Ctrl+Y in layout edit mode | NOBODY: an apply that creates or deletes panels (or moves their layout) does not clear the stack, so Ctrl+Z can restore a layout from before it. Main: no reset after the reader's own panel add or delete either | read; the skeptic's probe could not drag | NOT FIXED: a different cause (the stack is only reset on sign-out); reported |
| `dashboardFolders`, `resourceFolders` (3 kinds) | folders, item to folder assignments | folder lists at the first use of each list | sidebar, move menus | an assignment for a deleted item stays in the map and is never drawn (rows come from the item lists); a created item is unfiled | code fact | cannot be reached |
| `homeSummary` | the home summary | `HomePage` mount; `loadHomeSummary` | Home | read again while Home is mounted (`notifyEditsApplied`); otherwise at the mount | cycle 9/10 e2e cells | no change |
| `dashboardTabs` (`tabs`, `changeSignals`, `serverOffsetMs`) | tab ids, change signals | hydrate, `refreshChangeSignals` | tab strip and dots | a deleted dashboard's tab is pruned; the dot is a change signal the server computes | `hel1575*`, matrix dashboard-delete | no change |
| `patchSets`, `combinedProposals`, `proposalOutcomes`, `assistantConversations`, `assistantModels` | the assistant's own state | the conversation | cards, chat | not resources | -- | not a holder |
| `onboarding`, `settings`, `shareTokens`, `connectors`, `auditEvents`, `auth`, `toasts` | flags, preferences, tokens, rows of other kinds | their own screens | -- | hold no dashboard, panel, Output, pipeline, step, source or folder content | -- | not a holder |
| module: `outputMetaCache`, `outputFreshness`, `provenanceCache`, `panelStatusStore`, `useSavedOutputRows`, `filterCapabilitiesStore` | Output-derived data | see rounds 1 and 2 | panels | dropped and re-read on refresh | rounds 1 and 2 | no change |
| module: `useDashboardMeta` (local state of the dashboard meta row) | feeding Outputs, pipeline summaries (source names, last run) | mount, a new feeding pipeline, a pipeline's terminal run event | the meta row under the dashboard title | NOBODY before this round | jest `useDashboardMeta.refresh.test.tsx` (red `cycle11-jest-red-meta.json`: 3 of 4; the fourth, "an unmounted board causes no request", was green on the old code and is kept as a guard) | FIXED: re-reads Outputs and feeding pipelines on `subscribeOutputRefresh`; old value shown until the new one arrives, the newest answer wins, nothing when unmounted |
| module: `recentHistoryStore` | the title of a recent visit, written at record time | each visit | palette "Recent" | the title stays old until the next visit (a documented decision in that file: stale beats missing). Main: same | read | not fixed, main behaviour |
| module: `warmCache`, `serverClock`, `tabsPersistence`, `restoreMarkers` | a stored browser copy of boards (HEL-2172), clocks, markers | page load | boards on a fresh load | HEL-2172, main behaves the same | the skeptic's control | not covered, main behaviour |
| module: `dashboardSeenStore`, `refinementConversationIds`, `storyPrefs`, `keptDraft`, `preferencesSaveQueue`, `saveAssistantModelPreference`, `useContextListLayout` | ids, timestamps, UI preferences, the pipeline draft (cycles 6 and 7) | -- | -- | hold no resource content the apply changes | -- | not a holder |

**What the survey fixed, in the conversation flow:** the all-Outputs list (a later dashboard card said "Bound Output not found in
this workspace" for an Output the apply had just created, and showed the old name of a renamed one; the palette did not find a
created or renamed Output and still listed a deleted one) and the dashboard meta row. **What it found and left, with what main does:**
`scheduledItems` (a pipeline name in a source row of the sidebar, up to 60 s; main: same), `layoutHistory` (main: same),
`recentHistoryStore` titles (a decision in that file), the stored browser copy (HEL-2172).

**The palette tests (CR2).** The three palette cells (`output-update`, `output-create`, `output-delete`) now match an Output's own
row (`support/hel2043-palette.ts`: an option that holds the name and is not the `Ask the assistant: "<query>"` row, which echoes the
query and made the old assertion match any name). Red without the all-Outputs fix: 3 of 3 on their real assertions
(`cycle11-e2e-red-palette.json`: the renamed and the created Output not found, the deleted one still listed); green with it
(`cycle11-e2e-green-palette.json`). The earlier statement here that the palette needed no change was wrong: those cells could not
fail.

**Other hel2043 assertions checked for the same weakness** (a locator that also matches the query text, the assistant row, the
card itself or the old name as a prefix):

- **Palette cells (3)**: tightened (above), red 3 of 3 without the fix.
- **The matrix's and the open-page cells' `shows` (exact text, visible, `.first()`)**: probed, not assumed. A probe printed, for every
  text a cell expected to be present, how many visible matches there were on the page and how many of those were inside a
  `.proposal-card` (run over the open-page, stale-exits and refresh-matrix specs, 100 passed). In **12 reads the card was the only
  match**: `Fresh board` (create, apply here and Undo from the toast), `Fresh pipe` (the same), `Src ... v2` (data source rename, the
  same), `Fresh src` (the same), and one `Orders` read. Those cells went green for as long as the client-side navigation had not yet
  replaced `/chat`, i.e. on the card's own link or summary, and said nothing about the list or page they claim to check. They are
  tightened: `shows` (support/hel2043-open-over.ts, used by the matrix too) now matches text on the screen only, not inside a
  proposal card (`onScreen`). Red with the tightened locator: with `refreshListsForEdits` made a no-op and the dashboard upsert of the
  outcome listener removed, 26 of 82 cells fail (`cycle11-e2e-red-screens.json`), among them `dashboard-create` apply here and
  Undo from the toast, the Undo cells of pipeline, data source, Output and step rows, and the second-tab and late-answer cells; green on the final tree
  (`cycle11-grid.json`). The apply-here cells of pipeline and data source rows stayed green under that mutation: their list is also
  re-read by navigating to it (the page's own load), so those cells prove the screen, not the refresh; they were not weaker for it.
- **Card-follow cells** (`hel2043-proposal-card-follow-link`, `-refresh`): five `getByText("Renamed ...").first()` checks after the
  card's link is followed were substring matches that the card's own "Update panel · Renamed ..." summary satisfied; they now use
  `onScreen` (exact, outside the card).
- **Checked and left**: the provenance popover regexes (anchored with `^` and a negative lookahead for the old-name prefix; already
  strict); the `"Orders"` exact checks on the dashboard after Undo (exact text, the card has no such node there); every absence check
  (`toHaveCount(0)` can only be wrong by being too strict); the dashboard card cells (`card.getByText`, scoped to the card by
  design); `Applied` and `Rejected` (card text by design); the table cells (they read an input's value and a header's `aria-sort`).
  Nothing else in hel2043 types a query into a search field (`grep` for `Search commands` and `.fill(` in the hel2043 specs: the palette helper, one panel-title field in open-page (a heading is asserted, not the typed text as a query), and the table filter in own-writes).
