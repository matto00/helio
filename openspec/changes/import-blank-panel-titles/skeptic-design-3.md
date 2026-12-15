## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 5461378083b5d878c97ab3bd45ee053cda281dec (origin/main, no implementation; change dir untracked).
I judged the current artifacts against the code and the existing specs in `openspec/specs/`, not against earlier rounds.

### What I verified (with evidence)

- **Premise / Context.** `RequestValidation.scala:37,48-49,149-150`: `normalizePanelTitle` trims, and a blank or absent
  title becomes `"Untitled Panel"`. It never refuses. `PanelServiceHelpers.resolvePatch:22-24` refuses a blank title.
  Import: `DashboardSnapshotImport.scala:99` (`title = entry.title`) and `DashboardSnapshotRepository.scala:185-195`
  (all seven constructors take `entry.title`). The Context section matches the code.
- **D1 (default, not refuse).** This is sound. Import is a create path, export emits stored blanks verbatim, and
  `importSnapshot` (`DashboardSnapshotImport.scala:27-43`) has one point before both validation and the repository
  write where the payload can be normalized once. No import JSON schema constrains `title`, so no schema delta is
  needed. Test 3.1 is red on current code: `""` and `"   "` decode and persist unchanged.
- **D5 (duplicate).** Checked against `PanelMutationRepository.scala:48-77`. Today `baseTitle("")` returns `""`, which
  gives the copy `" (copy)"`, so test 3.5(a) is red. The ordering `normalizePanelTitle(Some(baseTitle(title)))` is
  correct:
  - Applied to a legacy `" (copy)"`, `baseTitle` returns `""`, normalizing gives `"Untitled Panel"`, and the copy is
    `"Untitled Panel (copy)"`.
  - With the order reversed, `" (copy)"` becomes `"(copy)"`, the regex does not match, and the copy is
    `"(copy) (copy)"`.

  Infrastructure already imports `com.helio.api.*` and `com.helio.services.*` (`PanelMutationRepository.scala:3,7`),
  so this adds no new layering direction.
- **D6 (two inverse sites).** Both sites are correct:
  - `PatchSetApplyRollback.scala:327-333` sends `title = Some(prior.title)` and is applied at `:81` via
    `panelService.update`.
  - `PatchSetUndoInverse.scala:63-69` sends `title = Some(response.title)` and is applied at
    `PatchSetUndoRestorers.scala:37`.

  Both reach `resolvePatch`, so a stored-blank prior gets a 400 today, and tests 3.5(b) and 3.5(c) are red. The
  recreate inverses (`:346`, `:86`) are create requests that already normalize. The rollback-failure setup exists in
  `PatchSetApplyServiceSpec.scala:65-100,165-190` (panel update, then a failing later edit, outcome `rolledBack`).
  Task 3.4 now reverts each D6 site separately. `PatchSetApplyRollback.scala` is 382 lines, so the change stays under
  ~400.
- **D4 sweep.** I re-ran the grep over `frontend/src` (non-test, using `\.title\b|panelTitle|titleOf|titleById|titles\b`
  plus destructured `title` props). Every cited line exists with the cited content:
  - `PanelCardHeader` 142/214/223, `GroupRenderer` 17/29/32, `GroupEditor` 66/193, `entries.ts` 10/27.
  - `sourceReferences.ts` 53, `SourceDeleteConflictNotice` 79, `PatchSetReviewPage` 290.

  I checked the hits D4 does not list:
  - `storedGroups.ts:45` and `storyGroups.ts:139` produce `group.title`, which flows only into the `StoryPanelCard` and
    `StoryStackCard` sites D4 lists. Derived story groups skip blank titles (`isDefaultTitle("")`).
  - `PatchSetEditRow.tsx:30` (`textOf`) already rejects blank values.
  - `RemovedPanelCard:103` and `usePanelDetailEditState` are edit values.
  - `AskDrawer` uses `askPanelTitle`.
  - The rest are not panel titles.

  No display site is missing. `PanelDetailModal.tsx` is 395 lines, and the design records that risk.
- **AC coverage.**
  - AC1 is covered by D1 and D2/D3.
  - AC2 is covered by D3/D4.
  - AC3 is covered by 3.1 (backend red) and 3.2 (jest red). On current code the accessible name of
    `"   panel actions"` computes to `"panel actions"`, so asserting `"Untitled panel panel actions"` fails as it should.
- **Contract deltas.** I compared the planned behaviour with the existing specs. See CR1.

### Verdict: REFUTE

### Change Requests

1. **D6 contradicts two written requirements, and the plan has no spec delta for either.**
   - `openspec/specs/patch-set-apply/spec.md:108-118` ("A failure rolls back every already-applied edit") says an update
     is undone "by reapplying its captured full prior state". Its scenario requires every touched resource's
     **CONTENT to match its state before `apply`**.
   - `openspec/specs/patch-set-undo/spec.md:12` says "Undo SHALL atomically restore every journaled edit's pre-apply
     state".

   After D6, a stored-blank panel is restored as `"Untitled Panel"`, not `""`. That is a deliberate exception, and it
   is reasonable. But the archived specs would then state the opposite of the shipped behaviour, and a final-gate
   reviewer checking those requirements would find the divergence.

   The repo already has a precedent for recording exactly this kind of restore exception:
   `patch-set-undo/spec.md:118,141` ("Restored Output configs SHALL NOT reintroduce V117/V118-repaired ..."). Add
   `specs/patch-set-undo/spec.md` and `specs/patch-set-apply/spec.md` deltas to the change, each with an ADDED
   requirement and a scenario. The requirement: restoring a panel whose captured prior title is empty or
   whitespace-only sets the title to `"Untitled Panel"`, and the restore succeeds instead of being refused. Update the
   proposal's Capabilities and Impact to match.
2. **The D5 ordering is a stated design decision, but no test checks it.** Test 3.5(a) seeds `""`. That case gives
   `"Untitled Panel (copy)"` in either order:
   - normalize first: `""` -> `"Untitled Panel"`, the regex does not match, and the copy is `"Untitled Panel (copy)"`.
   - strip first: the result is the same.

   So the "revert 1.3" mutation in task 3.4 cannot catch the wrong-order implementation that D5 explicitly warns
   against. Add a case to 3.5(a): duplicating a stored `" (copy)"` title (the legacy value today's blank duplicate
   writes) gives `"Untitled Panel (copy)"`. It is red on current code (today's result is `" (copy)"` again) and red
   under the normalize-first ordering (`"(copy) (copy)"`). Add the same scenario to the `panel-duplication` delta, and
   have 3.4 also apply the normalize-first mutation and show this case going red.

### Non-blocking notes

- `backend/src/test/.../ApiRoutesDuplicateExportImportSpec.scala` is already 380 lines. Put the 3.1 and 3.5(a) tests
  in a new spec file rather than growing it past ~400 (the Fix-in-PR file-length rule).
- D5's "Titled panels are unchanged" is slightly overstated. `baseTitle` is greedy, so a user-typed
  `"Revenue  (copy)"` yields base `"Revenue "`. Normalizing trims it, so the copy becomes `"Revenue (copy)"`, not
  `"Revenue  (copy)"`. This is harmless and arguably better, but the sentence should say "titled panels are unchanged
  apart from trimming".
- `patchSets/ui/createSummary.ts:51` labels a proposed create body's `after.title`, which can be `""`, as
  `New panel “”`. That value is a proposed body, not a stored title. Leave it, or fold it in with a Planner Note under
  2.4.
