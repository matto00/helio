## Context

Panel title rules on main (546137808), read from code:

- `POST /api/panels` and `POST /api/panels/batch`: `PanelCreateBuilder.scala:71` (batch builds a `CreatePanelRequest`,
  `PanelBatchWrites.scala:86-93`) calls `RequestValidation.normalizePanelTitle`: trim, and absent/empty/whitespace
  becomes `DefaultPanelTitle = "Untitled Panel"` (`RequestValidation.scala:37,48-49,149-150`). It never refuses.
- `PATCH /api/panels/:id`: `PanelServiceHelpers.resolvePatch` trims and refuses a blank title with
  `400 "title must not be blank"` (lines 22-24). A rename has no "absent means default" case: absent means unchanged.
- Dashboard proposals (`ProposalPanelSupport`, line 40): refuse a blank title (`"title is required"`).
- Patch-set preview: `PatchSetPreviewPanelProjection.scala:51` uses `normalizePanelTitle`. Patch-set panel updates go
  through the PATCH rule, and so do the update inverses used by rollback and undo (`PatchSetApplyRollback.scala:329`,
  `PatchSetUndoInverse.scala:65`, restored via `PatchSetUndoRestorers`): they send `title = Some(prior.title)`, so for a
  panel whose stored title is blank, rollback/undo of a patch set that touched it is refused with
  `400 "title must not be blank"` (skeptic design round 1, CR3). The recreate inverses (`:346`, `:86`) are create
  requests and already normalize.
- `POST /api/dashboards/import`: `DashboardSnapshotImport.scala:99` (validation build) and
  `DashboardSnapshotRepository.scala:185-195` (the write) pass `entry.title` unchanged. No trim, no default, no refusal.
- No maximum title length exists on any path.
- Dashboard duplicate copies stored panel rows verbatim. Panel duplicate (`PanelMutationRepository.duplicate:48-62`)
  builds `"<base> (copy)"`, so a stored blank title becomes `" (copy)"` (skeptic design round 1, CR2).

Since import has been storing blank titles, a stored blank title can exist today, and `GET /api/dashboards/:id/export`
exports it verbatim.

## Goals / Non-Goals

**Goals:** import stores titles under the create rule; the web client never builds a blank label from a stored blank
title; one shared helper owns the fallback.

**Non-Goals:** migrating stored blank titles; changing the create/PATCH/proposal rules; a title length limit; the
ask drawer title (HEL-2053 keeps its own wording).

## Decisions

**D1. Import defaults, it does not refuse.** Import calls `RequestValidation.normalizePanelTitle(Some(entry.title))`
at both sites, so the stored title is trimmed and a blank one becomes `"Untitled Panel"`, byte-identical to create.
Reasons: (a) import is a create path, and create's rule is "default", not "refuse"; the refusal belongs to PATCH,
where "absent" already means "keep". (b) Export/import round-trip is a stated contract (CLAUDE.md). A stored blank
title exists (import wrote them until now; nothing exports a normalized title), so refusing would make such an export
fail to re-import. We cannot show no stored blank exists, which the refusal option would require. (c) No migration is
needed for correctness. Alternative rejected: 400 naming the panel (breaks round-trip of existing exports).

The normalized title must be computed once and used for both the validation build and the write, so the validated
panel and the stored panel cannot disagree. Preferred shape: normalize in `DashboardSnapshotImport` before calling the
repository (pass the normalized entry), or in one helper both sites call. Executor picks; evaluator checks one source.

**D2. No migration.** Stored blank titles render through D3. A data rewrite would change user content without need,
and a later rename (PATCH) already fixes one for good.

**D3. One frontend helper.** New `frontend/src/features/panels/panelDisplayTitle.ts`:
`UNTITLED_PANEL_TITLE = "Untitled panel"` and `panelDisplayTitle(title: string | null | undefined): string` (trimmed
title, or the constant). Sentence case matches the existing client literals (`GroupStep`, `GroupEditor`) and
DESIGN.md copy style; the backend default's capitalisation is left alone (a separate, stored string). Every display
site below uses it; editable inputs (the title edit field, settings form value) keep the raw value.

**D5. Panel duplicate normalizes its base.** `PanelMutationRepository.duplicate` computes the copy base from
`RequestValidation.normalizePanelTitle(Some(baseTitle(source.title)))` (strip the copy suffix FIRST, then normalize;
normalizing first would turn a legacy `" (copy)"` into `"(copy)"`, which the regex no longer matches), so a stored
blank title duplicates as `"Untitled Panel (copy)"` instead of `" (copy)"`. Titled panels are unchanged except that
the base is trimmed: `"Revenue  (copy)"` or a legacy padded import title now duplicates from the trimmed base (for
example `"Revenue (copy)"`), which is the create rule applied to the new title. New backend tests go in a new spec
file (`ApiRoutesDuplicateExportImportSpec.scala` is already 380 lines).

**D6. Patch-set update inverses normalize the prior title.** Two independent functions on two paths:
`PatchSetApplyRollback.fullPanelInverse(prior: Panel)` (apply-failure rollback, applied at `:81`) sends
`Some(RequestValidation.normalizePanelTitle(Some(prior.title)))`, and `PatchSetUndoInverse.fullPanelInverse(response:
PanelResponse)` (user undo, applied at `PatchSetUndoRestorers.scala:37`) sends
`Some(RequestValidation.normalizePanelTitle(Some(response.title)))`. Each is tested separately. Undo/rollback of a
patch set that touched a
stored-blank panel then succeeds and leaves the panel titled `"Untitled Panel"` (a blank title is not restorable under
the PATCH rule, and the default is the create/import value). A titled prior keeps its text (only trimmed, which PATCH already did). Fixed in
scope because it is the same stored-blank hazard this ticket exists for, and it is two call sites.

**D4. Sweep (grep `panel.title`, `panelTitle`, `group.title`, `p.title`, `member.title`, `item.title`, `\.title\b` and
derived maps such as `titles`/`titleOf`/`titleById` in `frontend/src`, non-test).** Sites that build a label,
aria-label, tooltip, heading, link text or announcement from a panel/group title, each switched to
`panelDisplayTitle`:

- `features/panels/ui/PanelCardHeader.tsx` 142 heading + `title`, 162 cancel delete, 191 refresh, 207 fullscreen,
  214 actions menu `"<t> panel actions"`, 223-224 move.
- `PanelFullscreenOverlay.tsx` 197, 199, 205, 270; `PanelInspectView.tsx` 143 (via its `panelTitle` source);
  `PanelCardBody.tsx` 294 refresh announcement; `PanelCard.tsx` 273.
- `grid/story/StoryLayout.tsx` 58; `StoryMemberBody.tsx` 145; `StoryStackCard.tsx` 97, 109;
  `StoryPanelCard.tsx` 244, 253, 258-259, 272, 277, 295, 338.
- `grid/MobilePanelStack.tsx` 351 (mobile heading).
- `renderers/FormRenderer.tsx` 31; `renderers/GroupRenderer.tsx` 17 (the `titles` map: blank must not survive `??`),
  29, 32; `removed/RemovedPanelStackItem.tsx` 34, 41.
- `editors/AppearanceEditor.tsx` 69, 78, 103 (resolve at the `panelTitle` prop source);
  `detailModal/PanelDetailModal.tsx` 56-57, 218-219, 329; `detailModal/OutputPanelSection.tsx` 57.
- `provenance/PanelProvenance.tsx` 25 (`ProvenanceTrigger` already falls back on falsy only; whitespace still leaks).
- `features/dashboards/ui/PublicPanelBody.tsx` 178, 180, 188; `PublicPanelGrid.tsx` 124; `PublicRemovedPanel.tsx`
  23, 25; `PublicStoryCard.tsx` 116, 196, 207.
- `editors/GroupEditor.tsx` 66 (the `titleOf` map), feeding 141, 145, 158, 166, 174 (member name, "Role of",
  "Move up/down", "Remove from the group" labels), and 193 (existing literal); `GroupStep.tsx` 121 (existing literal).
- `features/sources/ui/SourceDeleteConflictNotice.tsx` 79 (link text) and `features/sources/utils/sourceReferences.ts`
  53: both format stored form-panel titles from the server references summary, so both use the helper.
- `shared/resourceNames/entries.ts` 10, 27: `str` today treats `""` as absent but keeps `"   "`. Change: trim the
  name before `str`, so a whitespace title falls to its existing fallback (not the panel helper: the assistant step
  names have their own wording).
- `PatchSetReviewPage.tsx` 290 (demo patch-set synthesizer, `Rename "<title>"`): use the helper.
- Left as is: `patchSets/ui/createSummary.ts` 51 (`New panel "<title>"` labels a PROPOSED title from a patch set, not
  a stored one; the server normalizes it on apply).
- Left as is, with reason: `home/utils/keyNumbers.ts` 48 and `home/hooks/useRecentChanges.ts` 38 (already fall back to
  the Output name, a better label there); `ask/askPanelTitle.ts` (HEL-2053's own wording); `ProposalReview.tsx` and
  `CombinedProposalReview.tsx` (proposal panels cannot have blank titles, `ProposalPanelSupport`); `toastListeners.ts`
  120 (server-normalized create response); the command palette (indexes no panels).

The executor re-runs the grep and adds any site this list missed to design.md's Planner Notes.

## Risks / Trade-offs

- Two capitalisations of the default ("Untitled Panel" stored, "Untitled panel" displayed). Accepted: the stored one is
  real user-visible data only after import/create, and changing the backend default is out of scope.
- `PanelDetailModal.tsx` is 395 lines: adding an import must not push it past ~400; if it does, split per CONTRIBUTING.
- "Untitled panel panel actions" reads awkwardly but is unambiguous and never blank.

## Planner Notes

- Self-approved: D1 default over refuse (grounded in create's existing rule and round-trip), D2 no migration,
  D5/D6 in scope (skeptic design round 1 CR2/CR3; small and the same stored-blank hazard).
- Red-first (C12) overrides the tasks template's "tests last" ordering: group 3's red tests run and are committed first.

## Executor Notes (task 2.4 re-grep, HEL-2134)

- Re-ran the sweep over all non-test `frontend/src` (`(panel|Panel|p|member|item).title`, `panelTitle`, `titleOf`, `titles`);
  no display site was missed beyond the D4 list.
- Where D4 lists several sites that feed one receiver, the fallback was applied at the receiver, once: `PanelInspectView`
  (`Inspect <title>` label; callers `PanelCard`, `PanelFullscreenOverlay`, `StoryMemberBody`, `PublicStoryCard` unchanged),
  `AppearanceEditor` (`panelTitle` prop: three aria-labels), `ProvenanceTrigger` (trims, so a whitespace title falls to
  "Data provenance"; callers `PanelProvenance`, `PublicPanelBody`, `OutputPanelSection`, `PanelDetailModal` unchanged).
- Every `group.title` site (`StoryPanelCard`, `StoryStackCard`, `PublicStoryCard`, `StoryLayout` title prop) is fixed once at
  its producer, `storedGroups.ts` (`title: panelDisplayTitle(panel.title)`); derived story groups come from trimmed,
  non-blank member titles (`storyGroups.ts`) and need no change.
- `MobilePanelStack.story.test.tsx` asserted a heading text of `"launch "` (trailing space); the display title is trimmed
  (design D3), so the expectation became `"launch"`.
- No additional site found beyond D4; left as designed: `createSummary.ts`, `keyNumbers.ts`, `useRecentChanges.ts`,
  `askPanelTitle.ts`, proposal reviews, `toastListeners.ts`, command palette.
