## Context

The move-error row, as it is in the code today (verified on c378a43d5):

- `frontend/src/features/folders/state/resourceFoldersSlice.ts` `moveResourceToFolder`: optimistic. It records the
  previous filing, sets the new one, sends `PUT /api/<segment>/<id>/folder`, and on failure restores the previous
  filing and rejects with `extractErrorMessage(err, "Failed to move item.")` (the response body's `error`, else its
  `message`, else the fallback; `frontend/src/services/extractErrorMessage.ts`).
- `frontend/src/features/folders/ui/useResourceFolders.ts` `move`: clears `actionError`, dispatches, and on rejection
  sets `actionError = { itemId, message }`.
- `frontend/src/features/folders/ui/FolderedTableBodies.tsx` `renderItem`: when `actionError.itemId === item.id`, renders
  directly after that item's row `<tr class="folder-table__extra-row"><td colSpan><div class="folder-table__pin
  folder-table__pin--extra"><InlineError error={message} /></div></td></tr>` (InlineError default `variant="text"`:
  no Retry, no dismiss control). The pin is sticky-left and `100cqi` wide (HEL-2078), so at 390 px it stays inside the
  scroller's visible width.
- The row is used by `SourceListTable.tsx`, `PipelineListTable.tsx` and `ConnectorsPage.tsx`/`ConnectorRow.tsx`.
  Jest coverage only: `FolderedTableBodies.test.tsx`, `SourceListTable.folders.test.tsx:158`,
  `PipelineListTable.folders.test.tsx:265`.

**"Retry or dismiss behaves as designed" — what the code designs.** There is no Retry button and no dismiss button.
The row is cleared by:
1. `startMove` (choosing "Move <name>" / the connector menu's "Move to…" on any item): `clearActionError()` then opens
   the picker. Quote: `startMove: () => { clearActionError(); setMovingId(item.id); }`.
2. Any later `move(...)` or `setCollapsed(...)` call (`setActionError(null)` first).
So the designed retry is: open "Move to" again on the item (the row disappears), pick the folder again; when the save
succeeds the item is filed there and no error row returns. The designed dismiss is the same "open Move to" (or a
folder collapse); cancelling the re-opened picker leaves no error row. The spec asserts exactly that and invents no
other control.

## Goals / Non-Goals

**Goals:**
- One fast Playwright spec covering the three overview tables at 1280 x 900 and 390 x 844 (touch).
- Assert: error row on the right item, readable, item stays in its original group, designed recovery works.
- A committed red run under named mutations.

**Non-Goals:**
- No new Retry/Dismiss control (that would be a product change the ticket does not ask for).
- The dashboards list's own move error (`useDashboardListState`) is a different component; out of scope.
- The phone nav sheet's side list (`MobileNavSheetFolderList`) has no move error row; out of scope.
- No edits to `e2e/hel2078-move-picker-pinned.spec.ts` or any `e2e/hel2097-*` spec (HEL-2114 lane).

## Decisions

**D1. One new file, `e2e/hel2108-folder-move-error.spec.ts`, under ~400 lines.** `mode: "parallel"`. Tests:
for each kind in `sources | pipelines | connectors`, one test at 1280 x 900 and one at 390 x 844
(`isMobile: true, hasTouch: true`), six tests. Each registers its own user (`registerAndLogin(..., { isolate: true })`,
distinct `label`), so no test shares the 120 req/min per-user `/api` budget. Light theme only (theme is not what is
under test; HEL-2078's own specs cover both themes for the pin).

**D2. Seeding** reuses `e2e/support/resourceFolders.ts` (`seedSource`, `seedPipeline`, `seedFolder`, `file`, `post`)
and the connector `POST /api/connectors` shape `hel2078-move-picker-pinned.spec.ts` uses (copied, not imported, since
that file belongs to another lane). Per test: two folders ("Raw", "Finance"), three items: one filed in "Raw"
("neighbour", directly adjacent so a wrong-item attachment is observable), the item under test filed in "Raw" too, and
one unfiled item. Moving the item under test from "Raw" to "Finance" is what fails.

**D3. Failure injection.** `page.route` matching exactly `**/api/<segment>/<movingId>/folder` (segment
`data-sources | pipelines | connectors`), method `PUT` only (others `route.continue()`), fulfilled with `status: 500`,
`contentType: "application/json"`, body `{"message":"HEL-2108 injected move failure"}`. The expected visible text is
therefore exactly that string (extractErrorMessage reads `message`). The test also counts that the route was hit
exactly once per pick, so a pass cannot come from a request that never left the page. The backend is never broken.

**D4. Assertions after the failed pick** (both widths):
- (a) Right item: the row immediately following the item's row (`xpath=following-sibling::tr[1]` of the item's `tr`)
  is a `.folder-table__extra-row` whose text is the injected message; the neighbour's following row is not an error
  row; exactly one element with the message exists in `main`.
- (b) Readable: the message's `p` is `toBeVisible()`, `toBeInViewport()`, and its bounding box lies within the nearest
  `overflow-x: auto` scroller's box (left/right) and within the viewport width; its top is at or below the bottom of
  the pinned (sticky) "Folder Raw" header row's box, so the header does not cover it; its height is > 0 and its
  computed `visibility`/`opacity` are visible/non-zero. At 390 px it is measured both at scrollLeft 0 and after
  scrolling the table to its right end (the pin keeps it in view).
- (c) Stays where it was: the item's row is inside the `rowgroup` "Folder Raw" and not inside "Folder Finance", and
  this still holds after the error appears (the optimistic move was rolled back).
- (d) No phantom layout regression: at 390 px on `/sources` the table keeps its foldered phone layout (HEL-2106): this
  is implied by (b); no separate width assertion is added (that is HEL-2106's own spec).

**D5. Designed recovery** (both widths, D-context items 1-2):
- Re-open "Move to" on the same item (sources/pipelines: the "Move <name>" button; connectors: "<name> actions" ->
  "Move to…"): the error row is gone (`toHaveCount(0)`) immediately.
- `page.unroute(...)`, pick "Finance": the item is in "Folder Finance", "Folder Raw" no longer contains it, no error row
  is present, and a `page.reload()` keeps it in "Finance" (the save was real).
At 390 px the picker is the HEL-2097 bottom sheet (a dialog with the group); the test finds the group by its accessible
name `Move <name> to folder`, as `hel2078-move-picker-pinned.spec.ts` does.

**D6. Red evidence (C12).** Before the spec is considered done, run it against two temporary, uncommitted mutations of
`FolderedTableBodies.tsx` and record both runs as committed `.txt` files under
`openspec/changes/folder-move-error-e2e/evidence/`:
- M1 (hide): the item error row gets `hidden` (or the `InlineError` is not rendered). Every test must fail on (a)/(b).
- M2 (wrong item): the condition compares against the previous/neighbour item (e.g. render the row after the item
  whose index is off by one, or `actionError?.itemId !== item.id` restricted to items in the same group). At least the
  "right item" assertion must fail.
- M3 (optional, cheap): drop the rollback in `moveResourceToFolder` (no `assignmentSet(previous)`): (c) must fail.
Then revert, and record the green run. Mutations are never committed to product code.

**D7. Speed.** No screenshots in the default path except one evidence screenshot per test written through
`evidencePath("HEL-2108", ...)`; no fixed waits; Playwright 30 s default timeout per test, raise to 60 s only if a test
measurably needs it (state which).

**D8. If the e2e finds a real defect** (e.g. the error row is clipped by the pinned header, or the item jumps groups),
fix it in this PR in the smallest product change, name it in the PR body and tasks.md, and keep the red run that
exposed it.

## Risks / Trade-offs

- [Connector seeding shape changes] -> copied from the current spec on main; if the API refuses it, read the connector
  create schema rather than guessing.
- [Shared /api budget] -> per-test users (D1).
- [Shard weighting] -> six short tests in one new file; keep each test under ~10 s locally.

## Design-gate refinements (skeptic-design-1 CONFIRM, non-blocking notes adopted)

- D4(b) amended: the folder header is sticky only horizontally (`left: 0`), so "top >= header bottom" cannot fail; it
  may stay as a sanity check but is NOT cited as evidence of readability. Add `p.scrollWidth <= p.clientWidth` (text
  not overflowing its block, e.g. an inherited `nowrap`). At 390 px call `scrollIntoViewIfNeeded()` on the item row
  before `toBeInViewport()`, and scroll the table's own `overflow-x: auto` scroller (not the window) to its right end.
- D6 M2 made concrete: in `FolderedTableBodies.tsx` `renderItem`, replace `actionError?.itemId === item.id` with
  `rows[rows.indexOf(item) - 1]?.id === actionError?.itemId` (the row renders under the item AFTER the failing one).
  Record the exact diff of every mutation in its evidence file.
- D5 adds the dismiss path: after the error row appears, re-open "Move to" (row gone), Cancel the picker, and assert
  no error row comes back; then re-open and re-pick for the retry path.
