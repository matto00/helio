## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f. The change dir is untracked, so this review covers the
planning artifacts only (ticket.md, proposal.md, design.md, tasks.md, prototype-measurements.md and the four spec deltas),
checked against the live tree.

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/panel-group-kind/HEL-2028`.
  I read lane-constraints.md in full. I started no servers and read no env files.
- Migration number: `git ls-tree origin/main` (after a fetch) shows V156 as the highest migration, so V157 is still free.
- Round-1 change requests, each checked against the current text:
  1. **D2 lock sequence: resolved.** Membership checks now run inside the create, update and batch transactions. The
     lock order is member and group rows in id order, then the dashboard row, then a fresh read. That matches
     `openspec/specs/panel-row-lock-order/spec.md` ("panel rows by id, then dashboard rows by id"). It also matches
     `PanelLayoutPlacement.insertAndAppend`, which takes the dashboard `FOR UPDATE` before the insert. Two creates that
     both list A now serialise on A's row.
  2. **Dangling members: resolved (option b).** The design says how render, the editor, validation and the
     in-another-group check treat dangling ids. The spec has an Output-cascade scenario, and tasks 2.4 and 9.1 cover it.
  3. **Bounding box: resolved.** The "covers no other item" condition is in D3, there is a spec scenario that uses my
     counterexample, and tasks 2.3 and 9.1 cover it.
  4. **Layout/version sync: partly resolved.** An additive `dashboardLayout` was added, which closes the stale-version
     409. But the adoption step it describes is new and drops pending local edits. See CR 2.
  5. **Edit-mode inverse mapping: partly resolved.** The forward and inverse maps are now named, with the drag/resize `h`
     rule and auto-group content-fit. But the inverse as written can produce an overlapping stored layout, and its
     stated property is false. See CR 1.
  6. **Default arrangement and surface reach: resolved.** Auto-groups default to `stack`, so AC1 draws image above text.
     Stored groups default to `auto`. D7 lists every surface. Stored-group members stay out of auto-grouping. Tasks 6.6
     and 9.5 cover it.
  7. **"(or up)": resolved.** The spec now says panels below "move down so that the next panel starts one grid gap
     below the group".
  - Round-1 non-blocking notes: Standing Constraints is filled in, the batch same-batch note is in D2, `warnings` lands
    in `PanelProtocol`, and the Risks section suggests a cycle-1 backend split.
- `LayoutPolicy.onlyPanels` (services/panels/LayoutPolicy.scala:73) silently drops items whose ids are not in the set. So
  D4's statement that "a layout PATCH treats a member item like an unknown id" means it is dropped, not a 400. A stale
  tab is safe.
- The public panel list response embeds the full `panel.schema.json` (schemas/dashboards/public-panel-list-response.schema.json).
  So the D9 public degrade can read the group config and drop its members correctly.
- Backend subtype-match grep (`FormPanel|ImagePanel`): the only files that are not listed are form-specific
  (`PanelBindingChecks`, the `PanelService` form-submit arms, `PublicFormSchemaResolver`, `FormPlacementRule`). The
  registration list is complete.
- The POC `reflowColumns` (story/storyGroups.ts:173-192) computes each item's shift from the items above it in the
  columns it overlaps: `next.y = newAbove + (orig.y - origAbove)`. CR 1 relies on this.
- Client save machinery (`useLayoutSave.ts` header lines 30-62, `dashboardsSlice.setDashboardLayoutLocally` :200-227,
  `panelPlacement.adoptPlacedLayouts`). Today a panel create MERGES the placed items into the client's current local
  layout (class 3, "placement extension"), so a pending local edit survives it. Any other store-layout replacement is
  class 4, which re-baselines and clears pending. CR 2 relies on this.

### Verdict: REFUTE

Five of the seven round-1 items are resolved in substance, not just reworded. Two of the revisions add new mechanisms,
and each one, as written, has a defect a competent implementer would build in faithfully.

### Change Requests

1. **D5: `editToStored` can write an overlapping stored layout, and its stated round-trip property is false.**
   - Counterexample, using the forward map's own shift rule (shift = `newAbove - origAbove` over the items above the
     dropped item in its columns):
     - Group G is in column A, with stored y 0..5 and content-fit display y 0..15.
     - Z spans columns A and B, with stored y 5..8 and display y 15..18.
     - The user drags Y (column B only, h 6) to display y 6..12. That is free in display, so `preventCollision`
       admits it.
     - No item sits above Y in column B, so its shift is 0 and its stored y is 6..12.
     - In stored coordinates Y overlaps Z (5..8) in column B. The server's layout validation then refuses the save, or a
       stored-bad breakpoint is written.
   - The property `toEditLayout(editToStored(...)) == display` also does not hold when the gesture item is a group.
     After a group is moved, the items it used to push keep their stored coordinates, and the forward map draws them
     back up. So the new display differs from RGL's post-gesture layout by design.
   - Revise D5 to say:
     - (a) the guarantee is that the stored result is collision-free, and what the inverse does when the naive
       conversion collides: reject the gesture (snap back, no stage), or push the conflicting stored items down;
     - (b) the correct property: the gesture item's forward-mapped display position equals where it was dropped, every
       untouched item's stored coordinates are unchanged, and the stored layout passes the same overlap check as
       `LayoutValidator`.
   - Add this counterexample as a named case in tasks 0.2 and 6.4.

2. **D3 client sync: adopting the server's `dashboardLayout` silently discards pending local layout edits.**
   - In edit mode a drag or resize is staged locally, and is only persisted by the 30 s autosave, Save now or the
     unmount flush.
   - D3 has the client "adopt" the full server layout from a membership write when its version is the store's + 1, or
     refetch the dashboard otherwise, and refetch after a group delete.
   - Under `useLayoutSave`'s classification, that store change is neither an interaction commit nor a placement
     extension. A membership write removes items, so the prefix/append test fails. It is therefore class 4: re-baseline
     and clear pending.
   - So: drag panel X (unsaved), open the group settings or the add-panel "Group" picker, then save. X's drag is lost
     with no message. A refetch loses it the same way. Today a plain panel create preserves a pending edit (class 3);
     this would be a regression on the same kind of action.
   - Specify one of:
     - (a) apply the membership delta (remove member items, add or keep the group item, append returned members) to the
       client's CURRENT local layout, and adopt the version only under a provable rule like HEL-1525's, as a new named
       baseline class in `useLayoutSave`;
     - (b) flush the pending layout save and await it before any membership write (group create, membership PATCH,
       group delete).
   - Add a jest case and an e2e step to 9.4: drag a panel without saving, then add a member to a group; after the save
     the drag is persisted and no 409 or "changed elsewhere" toast appears.

### Non-blocking notes

- An arrangement-only config PATCH on a group whose stored members include a dangling id: say whether "validates only
  the submitted list" means a PATCH that does not submit `members` skips the 2..8 check over the stored list. If it does
  not skip it, a 1-live + 1-dangling group could never change its arrangement.
- D5 says a resize sets the stored `h` to the display `h` with `minH` = content ceiling at the CURRENT width. At a wider
  breakpoint width, a stored minimum taken from a narrow window then leaves a visible gap below short content. This is
  acceptable, but worth one line in the design as an accepted consequence.
- Scope is still large for three cycles. The Risks section's cycle-1 backend split is the right call.
