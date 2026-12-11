## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `1ecd9d41113b27e4d9e2b7321eebdebb697db1e3`, which merges origin/main. The review base `76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c` was resolved live with `resolve-review-base.sh`, and it equals the current `origin/main`.

### What I verified (with evidence)

**Setup**
- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/resource-folders-sources-pipelines-connectors/HEL-2035`.
- Merge from main:
  - The merge brought in 0 files that the branch also changed. I checked this by intersecting `git diff --name-only fffb9a747 1ecd9d411` with the branch's own file list.
  - The highest migration on origin/main is V157, so V158 is still free (C19).

**Gates I ran myself, after the merge**
- Frontend: `npm ci`, then lint (exit 0), typecheck (exit 0) and format:check (exit 0).
- Frontend jest, 3 workers: 1159 suites and 11819 tests passed, exit 0.
- Root jest: 128 suites and 1309 tests passed.
- `check-schema-drift.mjs`: exit 0.
- `openspec validate resource-folders --strict`: valid.
- Backend, `nice -n 19 sbt -J-Xmx3g testOnly`, run against the lane DB:
  - ResourceFolder{Routes,Seam}Spec, ResourceFolderRlsSpec, RlsPolicyGuardSpec, ExistenceNotLeaked* and V119OwnerFkMigrationSpec: 271 succeeded, 0 failed.
  - A second run of the folder specs alone: 47 of 47 passed. It includes "hide it when revoked" and both NOSUPERUSER NOBYPASSRLS cases.

**AC1: create a folder, move an item, and the filing persists across a reload and a device**
- I tested in the running app on port 7467, with the servers started with the lane DB exported in the same command, and `assert-phase servers` returned PASS.
- Keyboard move on `/pipelines`:
  1. Focus "Move Churn model" and press Enter. The picker `Move Churn model to folder` opens.
  2. Tab to "Owner Finance" and press Enter.
  3. `GET /api/pipeline-folders` (curl, a separate client) shows the new assignment.
- Drag: DragEvents on the "Stock levels" row onto a row of the folder body.
  - During the drag-over, the body carries `folder-table__body--drop`.
  - After the drop, the row is listed in the folder.
  - After a reload it is still there.
- Collapse:
  - Collapsing on the overview saves the collapsed state.
  - The side list shows the same collapsed state.
  - Opening `/pipelines/:id` for an item in a collapsed folder reveals that folder once, with the item active.
- Sources: I created a folder from the side list's "New folder" button.
- Side-list keyboard move on `/sources`: Tab to the row actions, press Enter, choose "Move to…" and press Enter. The picker `Move Orders CSV to folder` opens.
- Connectors: I filed a connector through the API, and the page rendered it grouped under its folder.

**AC2: deleting a folder unfiles its items**
- In the UI, deleting "Owner Finance" (which held 3 pipelines) and confirming left the API with `{"assignments":[],"folders":[]}`, and all 3 pipelines still exist.
- Backend specs also cover this for all three kinds.

**AC3: a grantee never sees the owner's folders**
I tested this with curl as two users, with the backend running.
- The owner shares P1 with B as a viewer. B's list is `{"assignments":[],"folders":[]}`.
- B filing into the owner's folder gets `404 Folder not found`.
- B filing the unshared P2 and B filing an unknown id both get the identical `404 {"message":"Not found"}`.
- B filing P1 into B's own folder gets 204, and A's own filing is unchanged.
- B sending PATCH or DELETE to A's folder gets 404.
- A sending A's folder id through `/api/source-folders` gets 404.
- Bad bodies get 400, a blank name gets 400, and a duplicate name in a different case gets 409.
- After A revokes the grant, the lane backend still listed B's filing of P1. That is because the dev DB role is a superuser (`rolsuper=t` in the lane DB), so RLS does not apply; MISTAKES.md describes this trap. The behaviour that matters in prod is proven by `ResourceFolderRoutesSpec` "…hide it when revoked", which runs on a NOBYPASSRLS pool. I re-ran it and it is green.
- B's move of the revoked P1 is already 404 in dev.

**AC4: schemas, the seam test and RLS**
- There are 6 schemas under `schemas/folders/` and 7 seam fixtures.
- `ResourceFolderSeamSpec` asserts that the real routes write the committed fixtures. It is green.
- V158 has FORCE RLS plus a USING / WITH CHECK owner policy on both tables, a composite FK `(folder_id, owner_id, kind)` and a kind CHECK.
- Both tables are in the `RlsPolicyGuardSpec` allowlist.

**AC5: interactions match dashboard folders**
- I compared the side lists of `/dashboards` and `/pipelines` live:
  - Same header with chevron, name and mono count, and the same kebab.
  - Same Unfiled group.
  - Same row rhythm.
- Light and dark parity holds at 1280 px on pipelines, sources and connectors.
- Focus lands on `<body>` after a pick, and after choosing "Move to…" in a side-list menu. This also happens on the dashboards list on main, so these surfaces match their reference (see the notes below).

**Screenshots**
All are under `/home/matt/Development/helio/.concertino/runs/HEL-2035/evidence/.concertino/scratch/HEL-2035/skeptic/`:
- `pipelines-1280-light.png`
- `pipelines-1280-dark.png`
- `dashboards-1280-dark.png`
- `sources-1280-dark.png`
- `connectors-1280-dark.png`
- `connectors-390-light.png`
- `pipelines-390-light.png`

**Measurement caveat**
On every route (`/settings` too), the MCP browser's first screenshot after a navigation showed the root spinner. It is a property of this capture tool, not of the branch, and I discarded those frames.

### Verdict: REFUTE

The backend, contract, access rules and behaviour are sound, and all five ACs trace to evidence. The refutal is two concrete violations of the design standard in new controls. Both are small fixes.

### Change Requests

1. **`frontend/src/features/folders/ui/FolderCreateControl.css:40-45`: "New folder" sets `min-height: 44px` on a painted button.** DESIGN.md §3 "Control metrics" says: "Inflating painted buttons was the ORIGINAL approach and it was wrong … Do not reintroduce `min-height: 44px` on a button."
   - What you see: at 390 px, on all three overview pages and in both themes, "New folder" is a 44 px box beside a 28 px "New pipeline" / "Add source" and a 32 px "Add connector". It is the heaviest control in the toolbar (`pipelines-390-light.png`, `connectors-390-light.png`).
   - Fix: replace it with the `::after` hit expander from `shared/ui/tapTarget.css`. Its sibling `.pipelines-page__create-btn` already does this: `position: relative`, then a 44 px full-width strip.
   - Fix: make the button the same control height and type size as its primary neighbour on each page. HEL-2034, just merged, made "buttons in one group share one control height" a measured rule (`e2e/hel2034-button-groups.spec.ts`).
     - Pipelines and sources already match (28 px, 12 px, measured).
     - On Connectors, "Add connector" measures 32 px / 14 px against "New folder" at 28 px / 12 px at 1280, so there it needs `--control-md` and `--text-sm`. The simplest route is a size prop or a modifier class.
   - Fix: add an e2e or jest assertion that the toolbar buttons are equal in height at 1280 and 390.
2. **The pipelines table's new "Move to" button has no 44 px touch target.**
   - It reuses `pipeline-list-table__share-btn` (`PipelineListTable.tsx`). At 390 px it measured 25 px tall, with `::after` content `none` and `position: static`.
   - The only touch-gated expander in `PipelineListTable.css:77-94` covers `.pipeline-list-table__delete-btn`.
   - The sources table's new `source-list-table__move-btn` does get the 44 px strip (`SourceListTable.css:159-178`), so the two tables disagree.
   - DESIGN.md §3 requires every touch-reachable control to clear 44x44.
   - Fix: give the pipelines Move to button the same touch-gated expander, either as its own class or by adding it to the existing rule. Covering Share in the same rule is optional, since that gap predates this change.
   - Fix: add an `expectTapExpander()`-style assertion of the kind the other tables use.

### Non-blocking notes
- **390 px folder menu off-screen.** The folder header's count and kebab (rename, delete) sit at the far right of a horizontally scrolling table, so on a phone they need a sideways scroll. On Connectors this is especially visible, because the row kebabs there are sticky.
  - This has precedent (Share and Delete on the pipelines rows also need the scroll), and the control can be reached, so I am not refuting it.
  - The phone context sheet lists items flat, with no folders, so the scrolled table is the only phone path to rename or delete a folder.
  - A sticky-left header content box would fix it. Consider it for the follow-up.
- **Focus is dropped after a move.** It lands on `<body>` after a picker choice, and on the side lists after choosing "Move to…" from the row menu.
  - This matches the dashboards list on main (I measured it live), so parity holds.
  - Now that MovePicker is shared, one focus-management fix (focus the first enabled option on open, and return focus to the row's trigger on pick or cancel) would fix all five surfaces.
- **Drop highlight.** `useFolderDrag` clears it on `dragleave` from a child cell, and the next `dragover` sets it again. At most this is a one-frame flicker; the drop itself is unaffected.
- **Collapsed table reflows columns.** A collapsed folder with no visible rows lets the auto table layout widen the columns, so the header columns jump between the expanded and collapsed states (compare `pipelines-1280-dark.png` with the collapsed state).
- **RLS is the only filter in the list join.** `ResourceFolderRepository.list` hides a revoked grantee's filing through RLS alone, with no explicit visibility predicate. That is correct in prod and proven by the NOBYPASSRLS spec, but in dev and CI (superuser) the stale filing id is still listed. It exposes only an id the grantee already filed. An `EXISTS` grant/owner predicate for pipelines would make dev match prod.
- **Spec wording vs reality.** The app-shell-rail MODIFIED "Delete lives on the overview rows" only drops the "after the full lists leave the sidebar" clause, which is correct now that the lists are back. Its "every pipeline … the user can see" wording overstates reality: the lists show only the user's own pipelines, which predates this change and is disclosed in design D8.
- **Process, my own.** I piped `tail` on two test invocations (root jest, sbt) against C13/C16's no-pipe rule. Both reported their totals and exit status. This was disclosed by me, and no evidence depends on the truncated part.
- **Residue.** Two throwaway users (`skeptic-a-1796965456@example.test`, `skeptic-b-…`) remain in the lane DB, which is dropped at Delivery. The servers were stopped with stop-servers.sh, and ports 7467 and 10374 are free. The shared browser was left on about:blank.
