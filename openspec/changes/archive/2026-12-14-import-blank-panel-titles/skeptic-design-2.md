## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 5461378083b5d878c97ab3bd45ee053cda281dec (origin/main, no implementation yet). Judged the current
artifacts against the code, not against skeptic-design-1.md.

### What I verified (with evidence)

- **Premise.** `RequestValidation.scala:37,48-49,149-150`: `normalizePanelTitle` = trim, blank/absent -> `"Untitled Panel"`,
  never refuses; called by `PanelCreateBuilder.scala:71` and `PatchSetPreviewPanelProjection.scala:51`.
  `PanelServiceHelpers.scala:22-24` refuses a blank PATCH title. Import: `DashboardSnapshotImport.scala:99`
  (`title = entry.title` in the validation build) and `DashboardSnapshotRepository.scala:185-195` (all seven kind
  constructors use `entry.title`). No title check anywhere in between. Design Context is accurate.
- **D1 (default, not refuse): sound.** The AC delegates the choice to design; create is the rule for a create path, and
  the round-trip argument holds (export emits stored blanks verbatim). Normalizing once in `importSnapshot` before both
  `validateImportPanels(payload, …)` and `dashboardRepo.importSnapshot(repairImportedLayoutGeometry(payload), …)` is a
  one-source fix (lines 37-41 of `DashboardSnapshotImport.scala`). Layering is fine: `infrastructure/**` already imports
  `com.helio.api.*` (e.g. `DashboardSnapshotRepository.scala`, `PanelMutationRepository.scala`).
- **D5 (duplicate base): correct and minimal.** `PanelMutationRepository.duplicate:48-62`: `baseTitle("")` returns `""`
  (regex needs `\s+\(copy…\)`), so today the copy is `" (copy)"`. Normalizing the base gives `"Untitled Panel (copy)"`.
  One call site. 212-line file, no length risk.
- **D6 (patch-set update inverses): correct, right call sites.** `PatchSetApplyRollback.scala:327-333`
  (`fullPanelInverse(prior: Panel)`, title `Some(prior.title)`), applied at `:81` via `panelService.update`;
  `PatchSetUndoInverse.scala:63-69` (`fullPanelInverse(response: PanelResponse)`, title `Some(response.title)`), applied at
  `PatchSetUndoRestorers.scala:37` via `panelService.update`. Both reach `resolvePatch`, so a stored-blank prior is a
  `400 "title must not be blank"` today. The recreate inverses (`:346`, `:86`) are `CreatePanelRequest`s and already
  normalize. No frontend path PATCHes a prior title (grepped `title: prior|prev|old|before` in `frontend/src`: none).
- **D4 sweep: complete for display sites.** My own grep (`\.title\b|panelTitle|titleOf|titleById|titles\b`, non-test,
  135 hits) plus destructured-`title` props (`StoryFullscreen`, `StoryLayout:215`, `FormPanelView:262,281`,
  `PanelDetailModal:331`) all trace to sources already listed in D4 (`group.title` in `StoryPanelCard`,
  `FormRenderer:31`, `PanelDetailModal`). Every cited line exists with the cited content. Unlisted hits are editable
  values (`PanelCard:175`, `RemovedPanelCard:103`, `usePanelDetailEditState`), non-panel titles (conversation, palette,
  page header, empty states), state reducers, server-normalized preview bodies (`createSummary.ts:51`,
  `PatchSetEditRow.tsx:30` already treats blank as absent), or `storyGroups.ts` (detected groups exclude a blank title via
  `isDefaultTitle("")`; `"untitled panel"` is also a default there, so imported defaults never form a story).
  `storedGroups.ts:45` yields a blank `group.title` for a stored-blank group panel, which is covered at the
  `StoryPanelCard`/`PublicStoryCard` use sites D4 lists. One cosmetic miss (non-blocking, below).
- **Tests red on current code.** 3.1: import stores `""`/`"   "`/`"  Revenue  "` verbatim today -> red. 3.2:
  `PanelCardHeader.tsx:214` gives `"   panel actions"` and `:143` an empty heading; `GroupRenderer.tsx:17,32`
  `titles.get` returns `""` (not undefined, so `??` does not fire) -> red. 3.5 duplicate -> `" (copy)"` today, red; undo of
  a stored-blank panel -> 400 today, red. No existing test pins a blank title through import/duplicate/undo (grep: only
  `CombinedProposalServiceValidateSpec.scala:136`, a proposal path, unaffected). `PatchSetUndoInverseSpec` compares the two
  inverse builders; changing both identically keeps it consistent.
- **File length.** `PanelDetailModal.tsx` is 395 lines; design names the risk and the split rule. Others have headroom
  (`PatchSetApplyRollback` 382, `PatchSetUndoInverse` 153, `DashboardSnapshotImport` 132, `StoryPanelCard` 350,
  `GroupEditor` 215, `PanelCardHeader` 238). No mechanical max-lines gate exists, so the evaluator must check by hand.

### Verdict: REFUTE

### Change Requests

1. **Task 3.5 must prove both D6 sites, not "undo (or rollback)".** `PatchSetApplyRollback.fullPanelInverse` and
   `PatchSetUndoInverse.fullPanelInverse` are two independent functions on two different paths (apply-failure rollback
   vs. user undo). As written, an executor can test only undo, and task 3.4's "revert 1.4" mutation then cannot detect a
   revert of the rollback site. Revise 3.5 to require a red-first test for each: undo of a patch set touching a
   stored-blank panel succeeds, AND an apply whose later edit fails rolls back an earlier update of a stored-blank panel
   (rollback-failure infrastructure already exists in `PatchSetApplyServiceSpec`). Revise 3.4 to revert each D6 site
   separately and show the matching test go red. While there, correct D6's text: the undo site sends
   `Some(response.title)` (a `PanelResponse`), not `prior.title`.

### Non-blocking notes

- D5 ordering: normalize the base AFTER stripping the copy suffix, i.e.
  `normalizePanelTitle(Some(baseTitle(source.title)))`. Normalizing first turns a legacy `" (copy)"` title (left by
  today's blank duplicate) into `"(copy)"`, which the regex no longer matches, giving `"(copy) (copy)"`; strip-then-normalize
  gives `"Untitled Panel (copy)"`.
- D4 `entries.ts` wording "it trims too" reads like a claim about current code; `str` does not trim today
  (`entries.ts:10`). Say the change: trim the name before `str` so a whitespace title falls to the existing fallback.
- `PatchSetReviewPage.tsx:290` (demo patch-set synthesizer) builds `Rename ""` from a stored-blank first panel. Cosmetic,
  dev/demo surface; use the helper or leave with a Planner Note.
