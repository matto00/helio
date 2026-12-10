## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f. The change dir is untracked, so this review covers the
planning artifacts only. There is no code diff yet.

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` printed READY, branch feature/panel-group-kind/HEL-2028.
- Read ticket.md, including the owner's two-slice ruling. Also read proposal.md, design.md, tasks.md,
  prototype-measurements.md and all four spec deltas.
- Migration number: origin/main's highest migration is V156 (`V156__soften_dashboard_appearance_presets.sql`), so V157
  is correct today. Task 1.1 already says to re-check it.
- Kind changes cannot orphan members: `PanelPatchApplier` enforces a cross-type lock and `type` is never written. A
  member cannot become a group, and a group cannot become another kind.
- Registration sites. The backend `FormPanel`/`ImagePanel` grep matches design.md's list, except for files that are
  specific to form panels. The frontend `"form"` switch sites (`panel.ts`, `panelNarrowing.ts`, `panelPayloads.ts`,
  `mobilePanelHeights.ts`, `OutputPicker.tsx`) are all listed.
- D4 server sites: `DashboardLayoutRepair.isIncomplete`, `LayoutPolicy.onlyPanels`/`resolveOnLive` (called from
  `DashboardWrites`, `PatchSetPreviewDashboardProjection`, `PatchSetUndoConflictCheck`), `AutoLayoutService` and
  `DashboardLayoutRepairWrite` all read `panelIdsInternal`. D4's claim about these sites is accurate.
- D4 client sites: `resolveDashboardLayout` is called in `DesktopPanelGrid`, `MobilePanelStack`, `PublicPanelGrid`,
  `PublicDashboardViewerPage`, `useLayoutSave`, `repairPatch` and the skeletons. `tidyLayout` is called from
  `layoutHistoryThunks.ts:62` with `state.panels.items`, so tidy does need the grid set, as D4 says.
- POC behaviour, from `storyPrefs.ts`, `storyPlan.ts`, `useStoryLayout.ts` and `storyEditLayout.ts`:
  - auto-groups default to `stack` (`readStoryArrangement` returns "stack");
  - edit mode draws a story at its members' stored box;
  - `expandCompositeItems` maps the edit layout back onto member items.
- The POC flag is read by more surfaces than the desktop grid: `MobilePanelStack.tsx`, `PublicDashboardViewerPage.tsx`,
  `PublicStoryCard.tsx`, `home/ui/IconThumbnail.tsx`, `home/utils/iconBlocks.ts` and `tidyLayout.ts`.
- Transactions: `PanelCreateBuilder.constructPanel` is pure and builds the panel without touching the DB.
  `PanelUpdateValidation.validate` runs before `PanelPatchApplier`'s transaction. The only transactional,
  dashboard-locking write is `PanelLayoutPlacement` (dashboard `FOR UPDATE`, then insert) in `PanelMutationRepository`.
- Panel deletes: V122's header lists the paths that remove panel rows. They are `PanelRepository.delete`,
  `deleteByOutputIdInternal`, `replaceContents`, and the FK cascade `panels.output_id -> outputs ON DELETE CASCADE`
  (V94) reached from pipeline, step, root and data-source deletes. The cascade runs no application code, which is why
  V122 strips layout items with a trigger.
- Client layout/version invariant: in `dashboardsSlice.ts` (HEL-1525/1457), `setDashboardLayoutLocally` adopts a
  `placedLayoutVersion` only when it equals the store's version + 1 **and the layout grew in every breakpoint**. Every
  other server-side layout change leaves the store's `layoutVersion` stale, and the next save then gets a 409 and a
  rebase or a conflict toast.

### Verdict: REFUTE

The core model is sound and most of it is well grounded: a stored kind, roles derived at render time, members leaving
the grid, a single grid-set helper, and the slice-2 degrade. Six points remain, though. Each is a place where the
design names the wrong mechanism, or where two competent implementers would build incompatible things.

### Change Requests

1. **D2: the named validation sites are not transactional, and the stated lock does not serialize the spec's race.**
   - `constructPanel` and `PanelUpdateValidation.validate` both run before any transaction. A membership check placed
     there is a TOCTOU (time-of-check to time-of-use) race whatever lock comes later.
   - "Lock the dashboard's group rows before the membership read" does not serialize two concurrent creates of NEW
     groups that both list panel A. Both lock the same set of existing group rows (possibly empty), both read "A is in
     no group", and both insert. That violates the "Concurrent claims of one panel" scenario.

   Revise D2 to name the repository-level transaction where the check runs (alongside `PanelLayoutPlacement` / the
   update and batch transactions), with an exact lock sequence that serializes every membership write on a dashboard.
   The simplest sequence that fits `panel-row-lock-order`:
   - lock, in one id-ordered `FOR UPDATE` statement, the group and every member panel row it adds or removes;
   - then lock the dashboard row `FOR UPDATE`, which create already takes;
   - then run the membership read as a fresh statement, so READ COMMITTED sees the winner;
   - then write config and layout.

   State the same sequence for batch create/update and for member-delete pruning. Pruning makes a single-panel delete a
   two-panel writer, so it must lock {member, group} in id order.

2. **D3: member-delete pruning misses most of the delete paths.** D3 prunes only in the service path. Panels are also
   removed by `deleteByOutputIdInternal`, by `replaceContents`, and by the V94 FK cascade from Output, pipeline, step,
   root and data-source deletes. None of these run panel-service code. A member bound to an Output that is deleted
   upstream would leave a dangling `panelId` in `group_config`. Pick one, and state it in design.md and the
   panel-group-type spec:
   - (a) a trigger on `panels` AFTER DELETE that prunes `group_config`, following the V122 precedent and its
     SECURITY DEFINER / RLS bracket; or
   - (b) explicitly tolerate dangling member ids on every read and write. Render skips them, validation ignores them
     for 2..8 and in-another-group checks, and the next config write drops them.

   Add a spec scenario for a member removed by an Output (or pipeline) delete cascade, and a matching task under 2.4
   and 9.1.

3. **D3: bounding-box placement can write an overlapping layout.** "Places the group at the members' bounding box at
   each breakpoint where all members have items" is safe only when the box covers no non-member item. Members do not
   have to be adjacent: A at (0,0) and B at (6,10) with C at (0,5) gives a box over C. This would write a stored-bad
   breakpoint, or be refused by `LayoutValidator`, depending on the path. Add the condition "and the box intersects no
   non-member item; otherwise default placement", with a backend test case.

4. **D3/D8: the client's (layout, layoutVersion) store is not kept in sync after membership writes.**
   - A group create removes N member items and adds one. That fails `setDashboardLayoutLocally`'s
     "appendedEverywhere" check, so the store keeps a stale `layoutVersion`.
   - A group config PATCH that adds or removes members rewrites the stored layout and bumps the version. The panel
     PATCH response carries neither the layout nor the version.
   - In both cases the next autosave gets a 409, and then a rebase or the "changed elsewhere" toast. A removed member
     is also drawn locally at a fallback position that differs from the server's `insertPlaced` item.

   Specify the contract. Either the group create/update response carries the dashboard's new layout and
   `layoutVersion` (an additive field, added to the response schemas in 4.1) and the client adopts it, extending the
   HEL-1525 adoption rule; or the client re-reads the dashboard after every membership write. Add a task, and an e2e
   step in 9.4: create a group, edit its members, then drag and save, with no 409 toast.

5. **D5: the mapping from edit mode back to the stored layout is unspecified.** In edit mode RGL holds the group at
   its content-ceiled height and the items below pushed down. Any gesture-stop save of RGL's reported layout therefore
   persists:
   - the group's `h` as the content height (at this viewport width), so the "minimum" ratchets up on the first drag of
     any panel;
   - every pushed-down item's inflated `y`, so when the content later shrinks or is viewed at another width within the
     breakpoint, view mode shows a gap that push-down-only reflow can never close.

   "A resize writes the group's own h (the user's minimum)" also conflicts with `minH` = the content ceiling, under
   which a resize can never set a minimum below the content. Define the inverse mapping explicitly, as `expandLayout`
   does for the POC:
   - which `h` is staged for the group on a drag versus a resize;
   - how the `y` of items below the group is converted back from the pushed coordinates to stored coordinates (or a
     statement that pushed positions are persisted on purpose, with the gap consequence accepted);
   - pure-function tests for the mapping in 0.2 / 6.4.

   Separately, D7 keeps auto-groups on HEL-2030's edit behaviour. prototype-measurements Q3 measured that behaviour
   clipping the markdown by 650 px with `overflow:hidden`. That is the AC's own news-overview case, and it contradicts
   the owner requirement that a group "always grows to show all its content". Apply the D5 edit treatment to
   auto-groups too, or justify the exception and raise it with the owner.

6. **D6/D7: the default arrangement for the AC case is ambiguous, and so is the reach of the default-on flip.**
   - The ticket's `auto` puts body beside the hero "when wide". D6 sets that at 8 or more columns. A 6+6 news-overview
     pair has a 12-column bounding box, so if auto-groups adopt the new `auto` default the AC1 pair renders side by
     side. That violates "image on top, text below, by default". State the default arrangement for auto-groups (keep
     the POC's `stack`) and for stored groups. Keep, or deliberately change, the panel-group-rendering scenario's
     hedge "too narrow ... or stack", so it matches AC1.
   - Turning the flag on by default changes six surfaces, not only the desktop grid: phone (`MobilePanelStack`), public
     and share (`PublicDashboardViewerPage` / `PublicStoryCard`), home thumbnails (`IconThumbnail`, `iconBlocks`) and
     tidy. D7 must say which of these get default-on auto-grouping. Together with D9, it must also say how a phone or
     public view treats stored-group members: D9 draws them as ordinary panels, so they must also be excluded from
     auto-grouping there. Add the surfaces to task 6.6 and to the e2e re-run list in 9.5.

7. **Spec/design contradiction.** panel-group-rendering spec, "A group never scrolls": "panels below ... SHALL move
   down (or up)". D5 says panels below only ever move down, because the stored `h` is a minimum and pull-up is removed
   by construction. Remove "(or up)" and state that the next panel starts one grid gap below the larger of the group's
   stored box and its content.

### Non-blocking notes

- tasks.md has an empty "## Standing Constraints" heading. Either fill it in from lane-constraints.md (C12 red-first
  commit, C13 scratch location) or drop it.
- Batch create: state that a group cannot list members created in the same batch, because member ids are
  server-assigned.
- `warnings` on the create and update responses needs its Scala protocol case class. "Response `warnings`" in 4.1
  covers the schema only; list the protocol file too.
- Scope is large for three execution cycles: backend migration, validation, layout and duplicate/import; frontend
  rendering, edit mode and editor; and e2e in two themes. Consider asking the executor to land the backend plus the
  seam test in cycle 1.
