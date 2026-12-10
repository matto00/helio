## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `808113a9363c44792d81d348937c12c1f05703c9` against base `cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f` (resolved live with
`resolve-review-base.sh`). Scope: slice 1 of HEL-2028 (owner ruling 2026-12-09).

Evidence directory: `/home/matt/Development/helio/.concertino/runs/HEL-2028/evidence/.concertino/scratch/HEL-2028/` (each file
below was persisted with `persist-evidence.sh` when it was captured). No claim in this report rests on file mtimes or directory
order. Each rests on a measured DOM value, an HTTP status or body, or a cited line.

### Gates I ran myself (fresh, in WORKTREE_PATH)

| Gate | Result |
| -- | -- |
| `npm run lint` | pass (0 warnings) |
| `npm run format:check` | pass |
| `npm run typecheck` | pass |
| `npm run check:schemas` + `check-schema-drift.selftest.mjs` | pass |
| root jest | 128 suites / 1309 tests pass |
| frontend jest (3 workers) | 1133 suites / 11650 tests pass |
| `npm --prefix frontend run build` | pass |
| `sbt testFull`, 8 shards (`HELIO_TEST_SHARD_COUNT=8`, `nice -n 19 sbt -J-Xmx3g`) | all 8 shards green: 12,793 tests succeeded, 0 failed (16 canceled, pre-existing assumption cancels) |
| targeted `testOnly PanelGroup* PanelSpec PanelTypeSpec *DashboardLayoutRepair* *PatchSetPreview* *DashboardSnapshot* *AutoLayout*` | 243 pass |
| `e2e/hel2028-panel-groups.spec.ts` (2 workers, lane DB) | 5/5 pass |
| e2e regression sample after default-on auto-grouping: hel1587 public viewer, hel1023, hel1028, hel1457, hel1578 home, hel1657, hel1861 share token | 23/23 pass |
| file length | no changed file is over 400 lines (largest: `dashboardsSlice.ts` 398, was 378) |

All gates are green. The failures below are spec, behaviour and UI findings, not gate failures.

### Phase 1: Spec Review — FAIL

Issues:

1. **AC not met: the `auto` arrangement does not exist.** The slice-1 ruling names "roles and the render-time layout (`auto` +
   at least `stack` / `media-left` / `media-right` / `overlay`)". `StoryPanelCard.tsx` maps a stored `auto` to `stack`
   (`stored.arrangement === "auto" ? "stack" : stored.arrangement`). So the spec scenario "Stored group default" (auto, at least
   8 columns at lg, text drawn beside the image) fails. Measured in the running app: a 12-column stored image+markdown group at lg
   (grid 1568 px) draws the image above the text. Evidence: `eval1-lg1920-dark-view.png`. Task 6.1 is honestly unchecked, but
   the AC is not met. There is no headline strip, no hero main area, no body width cap and no supporting row.
2. **The ticket's role defaults are not wired.** `groupRoles.ts` `defaultGroupRoles` and `resolveGroupRole` are imported only by
   `groupRoles.test.ts` (grep: no production importer). Rendering still uses the POC's `useStoryRoles` kind roles plus
   `storyRoleOfGroupRole`. So the red-first role tests (0.2) prove a function the product never calls. Spec requirement:
   "Members get a default role from their kind".
3. **Edit mode clips groups (spec: "in view mode and in layout edit mode … SHALL never clip its content").**
   - (a) **Automatic groups clip.** In edit mode the News overview auto-group is drawn at its 308 px stored box, while its content
     needs 627 px in view: the "Lead" text and the footer are cut off. Its item is also resizable (`react-resizable-handle-se`
     present). D5 requires auto-groups to be content-fit in edit mode with resize disabled, and task 6.4 claims "auto-groups
     content-fit, no auto-group resize". Evidence: `eval1-lg1920-dark-edit.png`.
   - (b) **A group created while in edit mode clips until reload.** After "Add panel → Group" in edit mode, the new stored group
     stays at 308 px with `story-card__content` scrollHeight 585 over clientHeight 266, measured 3 s after create. After a
     reload it is content-fit (628 px). Evidence: `eval1-newgroup-edit-clipped-dark.png`.
4. **The hero warning is never shown to the user** (spec: "saving SHALL … surface a `400` message or a hero warning"). I set two
   members to Hero and saved. The server answered `warnings: ["More than one member has the hero role…"]` (verified with a
   second PATCH), but the modal switched to its view mode, which unmounted `GroupEditor` and its `warnings` state. Nothing was
   shown.
5. **Membership-write ordering requirement only partly met** (spec panel-group-type: "Before any of these writes the client
   SHALL wait for any pending or in-flight layout save to settle"; design D3):
   - (a) Group delete does not flush. `panelThunks.ts` `deletePanel` calls no `flushLayout` before `deletePanelRequest`, then
     `fetchDashboards()` replaces the store layout, so a staged drag can be discarded.
   - (b) A failed flush does not abort. D3 specifies `LayoutFlush` resolving `"ok" | "failed"`, with `"failed"` (a rejected save,
     or a 409 rebase that leaves the layout pending) aborting the membership write with a message. The implementation is
     `Promise<void>` (`usePanelUpdatesFlush.ts`, `useLayoutSave.ts` `.then(() => undefined)`), and a rejected
     `updateDashboardLayout` resolves just the same. The membership write proceeds and `dashboardLayoutAdopted` then overwrites
     the unsaved layout. The Planner Notes do not record this as a deliberate deviation.
6. **Slice-2 "no lost panel" path broken: an import is refused.** Spec: "a group left with fewer than 2 members by that drop SHALL
   be accepted". `GroupConfigRemap.validateImportShape` was written to accept fewer than 2 members, but it is dead on that path,
   because `DashboardSnapshotImport.validateImportPanels` first runs `panel.validateConfig`, which is `validateShape` (2..8).
   Reproduced against the lane backend:
   1. Make a group [P, Q] and delete P with the panel route.
   2. Duplicate the dashboard. The copy's group has 1 member (correct).
   3. Export the copy and import it: `400 {"message":"panel '…': A group needs 2 to 8 members, got 1"}`. The whole dashboard is
      refused.

   Evidence: `eval1-slice2-output.txt`. `PanelGroupSurvivalSpec` misses it because it uses 3 members, so the copy keeps 2.
7. **Auto-grouping precedence on the other surfaces (task 6.6, open).** Spec: "A panel that is a member of a stored group SHALL
   never take part in an automatic group" on the desktop grid, phone stack, public/share, home thumbnails and tidy. Only the
   desktop grid uses `automaticCandidates`:
   - On the phone, the two members of a stored group that share a title were merged into one auto-story (measured at 390 px).
   - `PublicDashboardViewerPage` drops the group panel but feeds its members to `computeStoryGroups`.
   - `iconBlocks.ts` passes every panel, groups included.

   Nothing is lost on any of these surfaces: the phone showed all content (2 images, both texts) and the share view showed all
   5 member/ungrouped panels (`eval1-share-light.png`). But the stated precedence rule is not implemented there.
8. **Tasks and planning artifacts do not match the implementation.**
   - Task 6.4 is checked but its auto-group half is not done (item 3a).
   - Task 9.3 is checked ("mutations recorded") but no mutation result is recorded anywhere: not in the change dir, not in
     `.concertino/runs/HEL-2028/evidence/`, not in the commits. `red-run-backend.txt` lists the mutations still "to record".
   - Tasks 6.1, 6.5, 6.6, 7.3, 9.7 and 9.8 are open.
   - D5's "minH = content ceiling" and the inline snap-back hint ("This spot overlaps a panel moved down by a group") are not
     implemented. The hint string is absent from `frontend/src`.
9. **CONSTRAINTS C1 not honoured** ("mutations recorded for every new guard (C12)"). See item 8. The red run itself was committed
   first (c65ffcaaa holds only tests and planning artifacts). The `-n` bypass is disclosed in the commit message, and the
   implementation commits ran with hooks on.

Passed: the server validation AC on create (fewer than 2 or more than 8 members, a repeated id, an unknown role or arrangement,
nesting, a panel already in a group, foreign and unknown ids answering one message, two heroes accepted with `warnings`, the
concurrent claim); batch refusals (a documented simplification); single group duplicate answers `400`; the drift guard and the
agent exclusion with a reason; the members leave and return to the grid (create, PATCH, delete); the repair and layout-PATCH
grid set; schemas updated; the news-overview AC (one card, one title and footer, image above text, no group scrollbar, the panel
below one 12 px gap under it: measured group bottom 1826, below panel at 1838).

### Phase 2: Code Review — FAIL

Issues:

1. **Unstyled controls (DESIGN §5 button recipes, §6 shared components).** `GroupEditor.tsx:143,152,161` and `GroupStep.tsx:120`
   use the classes `ui-button`, `ui-button--secondary`, `ui-button--xs` and `ui-button--primary`. None of them exists in any
   stylesheet (`grep -rn "\.ui-button" --include=*.css frontend/src` returns 0 hits), so the buttons render as bare native
   buttons. The "Create group" primary has no accent fill. `group-editor__members`, `group-editor__member`,
   `group-editor__member-title`, `group-step__list` and `group-renderer` also have no CSS, so the lists show browser bullets and
   native checkboxes. The PR adds no `.css` file at all. Evidence: `eval1-group-settings-dark-2.png`, `eval1-groupstep-dark.png`.
2. **A function is stored in a Redux action.** `panelGroupThunks.ts:17` puts `flushLayout` (a function) in the thunk `arg`, so
   RTK's serializability middleware logs `A non-serializable value was detected in an action, in the path:
   meta.arg.flushLayout` as a console error on both `pending` and `fulfilled` of every group save (seen in the running app).
3. **Unmemoised selector.** `GroupRenderer.tsx:10` `useAppSelector(state => Object.fromEntries(...))` returns a new object on every
   call. It logs react-redux's "Selector unknown returned a different result when called with the same parameters" warning (seen
   in the running app) and re-renders on every store change.
4. **Silent failure.** `StoryPanelCard.tsx` `setArrangement` for a stored group does
   `void dispatch(updatePanelGroup(...))`: a rejected PATCH (`403`/`400`/network) gives the user no message and no revert.
5. **Tests do not cover the update path.** `PanelGroupRouteSpec` covers the rejection cases on create only. A PATCH that adds a
   panel already in another group, adds a group (nesting), adds the group itself, adds a foreign or unknown id, or leaves fewer
   than 2 members has no test. Removing the `validateMembers` call from `PanelGroupDbio.changeMembers` would pass every current
   test. The spec requires these rejections on "single update".
6. **A dangling id resubmitted unchanged is accepted.** `PanelPatchOps.membershipChange` skips validation when the submitted id
   set equals the stored set, so resubmitting a deleted member id answers `200` (probe in `eval1-slice2-output.txt`). Design D3
   says "a dangling id that is submitted gets the not-found 400".
7. **Orphaned doc comment.** `PanelServiceHelpers.scala:114-115`: the new `validateBatchGroupMembers` doc was inserted under the
   existing "Cross-type batch lock" doc, so that doc now sits on the wrong function and `validateBatchTypeMatch` lost its doc.
8. Dead code: `defaultGroupRoles` and `resolveGroupRole` in `groupRoles.ts` (Phase 1 item 2).

Fine: the lock order matches D2 (members in id order, then the dashboard row, then a fresh re-read). The tolerant read path in
`PanelRowMapper`. `gridPanelIdsInternal` is reused across repair, layout writes and auto-layout. The seam is real:
`PanelGroupSeamSpec` drives the real create and PATCH routes and compares the bodies to `shared-test-fixtures/panel-group/*.json`,
and `groupSeam.test.ts` reads those files.

### Phase 3: UI Review — FAIL

Run on DEV_PORT 7460 / BACKEND_PORT 10367 (started by `start-servers.sh` with the lane DB, fresh processes), flat canvas, dark and
light themes, 1920 / 1440 / 390.

Issues:

1. Console errors in the group-save flow (Phase 2 items 2 and 3).
2. Edit-mode clipping of auto-groups and of a group created in edit mode (Phase 1 item 3).
3. The group settings editor and the "Create a group" step are visibly unstyled in the running app: bullets, plain-text
   Up/Down/Remove, a primary button with no fill. Both picker rows read "News overview" with no kind to tell them apart (Phase 2
   item 1).
4. The hero warning is not visible after save (Phase 1 item 4).
5. The stored group card's menu button is named "Stored story story panels" (`StoryPanelCard`'s label reuses the POC's "story
   panels" wording for stored groups).

Passed: view mode at lg in both themes (`eval1-lg1920-dark-view.png`; light view checked in the running app) with no group
scrollbar and the panel below one gap under it; the share-token view and the phone stack lose no panel; home loads with no
console error; the e2e sample above is green.

### Overall: FAIL

### Change Requests

1. Implement the `auto` arrangement in `planStory`/`StoryLayout`: headline strip, hero main area, body beside the hero at 8 or
   more lg-equivalent columns (else under it) capped at about 68ch, detail full width, supporting in an even row. Stop mapping
   stored `auto` to `stack` in `StoryPanelCard.tsx`. Add a jest test, red first, for the "Stored group default" scenario at both
   widths, and assert "text beside image at w 12 lg" in `e2e/hel2028-panel-groups.spec.ts`.
2. Wire the ticket's role defaults into rendering: use `defaultGroupRoles`/`resolveGroupRole` where the card computes roles, or
   delete them and test the roles the card actually uses. A role test must fail when the production mapping changes.
3. Edit mode: give auto-groups the content-fit forward map too (`toEditLayout` over their box, `expandCompositeItems` after the
   inverse) and set `isResizable: false` on auto-group items. Make a stored group created or regrouped during edit mode report
   its content height, so it is content-fit without a reload. Add e2e assertions for both: content `scrollHeight <=
   clientHeight + 1` in edit mode for an auto-group, and for a group created via Add panel while editing.
4. Show the hero warning after save: keep the warning in state that survives the modal's switch to view mode (or show it as a
   toast). Add a component test.
5. Make `LayoutFlush` resolve `"ok" | "failed"` as D3 specifies, and abort the membership write with a visible message on
   `"failed"`. Call it before a group delete in `deletePanel` (when the panel is a group). Add tests: a rejected save aborts the
   PATCH, and delete waits for the flush.
6. Fix the import refusal. In `DashboardSnapshotImport.validateImportPanels`, validate a group entry with
   `GroupConfigRemap.validateImportShape`, not `panel.validateConfig`, so a group with fewer than 2 members imports. Extend
   `PanelGroupSurvivalSpec` with the 2-member case: delete one member, duplicate, export the duplicate, import it, expect `201`
   with a 1-member group and no lost panel.
7. Finish task 6.6 or record an owner-visible deviation: apply `automaticCandidates` (no groups, no members) on the phone stack,
   the public/share viewer and `iconBlocks.ts`, each with a test.
8. Style the new UI with the existing recipes and primitives. Replace the nonexistent `ui-button*` classes with the repo's real
   button recipes (or `IconButton` for Up/Down/Remove). Add CSS for the member list and the picker list (no browser bullets, token
   spacing). Show each picker row's kind so two same-title panels can be told apart. Verify in both themes.
9. Remove the function from the thunk argument: read `flushLayout` before dispatch (await it in the caller), or register the
   path as ignored in the serializable check, with a reason. There must be no console error on save.
10. Memoise `GroupRenderer`'s selector (select `state.panels.items` and build the map in `useMemo`).
11. Handle a failed stored-group arrangement change in `StoryPanelCard.setArrangement`: show the error, and keep the previous
    arrangement.
12. Add PATCH-path rejection tests to `PanelGroupRouteSpec`: added member already in another group, a group added as a member,
    the group itself as a member, foreign and unknown ids, fewer than 2 and more than 8 members. Each must change nothing in the
    stored layout. Record the mutation of each guard, at least removing `validateMembers` from `changeMembers` and dropping
    `lockRows` in `createGroup`, with its red output, committed as `.txt` (C1/C12).
13. Validate a resubmitted dangling member id (`PanelPatchOps.membershipChange`): when `members` is present, run membership
    validation on the submitted list even if the id set is unchanged, so a deleted id answers the not-found `400`.
14. Fix the orphaned doc comment at `PanelServiceHelpers.scala:114-115`.
15. Bring `tasks.md` in line with the code (6.4's auto-group half; 9.3 "mutations recorded"). Complete 6.5 (or record why not),
    7.3 (viewer test: no arrangement menu, no edit controls) and 9.7. State in `design.md` "What slice 2 inherits" any change in
    what this cycle hands over.

### Non-blocking Suggestions

- The stored group's menu label: use "<title> group actions" rather than "story panels".
- A stored group with zero live members (every member deleted) is not drawn and cannot be reached from the grid
  (`storedStoryGroups` skips `live.length === 0`). Consider drawing an empty-state card so the owner can delete it.
- `PanelService` uses `panel.isInstanceOf[GroupPanel]`. A pattern match would read better.
- The `markdown-panel` member inside a group is capped at 512 px and scrolls inside its slot. The spec allows this ("A member MAY
  scroll inside its own slot"), but it sits uneasily with the "shows its whole content" scenario. Worth a skeptic or owner look.
- The drift selftest has no explicit case for "group removed from `panel.schema.json` → fails naming `missing: group`" (the spec
  scenario). Adding one is cheap.

### Process notes

- I piped one frontend jest run's output through `grep` for a summary. Lane constraint C13 forbids pipes on test runs. It changed
  nothing (the summary was read from the full run), and every later run wrote to the tool output file instead.
- I stopped every server I started (`stop-servers.sh`, `STOPPED ports=7460,10367`). I deleted my throwaway user by exact id with
  `buildUserDeleteSql`. I deleted the local share token and cookie jar from scratch. The worktree was clean at the end.
