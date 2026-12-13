## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD c378a43d52f480fa5286d4b813c82df13043cf42 (branch task/folder-move-error-e2e/hel-2108; the change
artifacts are uncommitted planning files). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **Move thunk and message source.** `resourceFoldersSlice.ts:186-201`: `moveResourceToFolder` records `previous`, does an
  optimistic `assignmentSet`, sends the PUT, rolls back to `previous` on failure, and throws
  `extractErrorMessage(err, "Failed to move item.")`. `extractErrorMessage.ts` reads `data.error` and then `data.message`.
  So a body of `{"message": "..."}` shows exactly that string (design D3 is correct). `httpClient.ts` only intercepts
  401, with no 5xx retry, so "route hit exactly once per pick" is a sound assertion.
- **Segments.** `resourceFolderService.ts` `ITEM_SEGMENT` = `data-sources | pipelines | connectors`, and the route is
  `PUT /api/<segment>/<id>/folder`. This matches D3.
- **Error-row placement.** In `FolderedTableBodies.tsx:52-94`, `renderItem` emits `renderRow(...)`, then the picker
  row (only while `movingId === item.id`), then the error row (`actionError?.itemId === item.id`). `onPick` calls
  `setMovingId(null)` before `move` (lines 73-76), so the picker row is gone by the time the error row renders. The
  three `renderRow`s (`SourceListTable.tsx:167-250`, `PipelineListTable.tsx:184-290`, `ConnectorRow.tsx`) each emit one
  `tr` plus an optional `rowExtra`/`conflict` row that the test never triggers. So `following-sibling::tr[1]` of the
  item's row is the error row exactly when the code is right, and D4(a) catches both a hidden row and a row on the
  wrong item. "Exactly one message in `main`" also catches a row duplicated onto other items.
- **Rollback and grouping.** After the rollback, `folderOf(item)` is "Raw" again, so the item and its error row both
  render inside the `tbody[aria-label="Folder Raw"]` (lines 101-137). D4(c) is meaningful: M3 (no rollback) would
  leave the item in "Folder Finance".
- **"Retry or dismiss behaves as designed".** There is no Retry or dismiss control. `InlineError` with the default
  `variant="text"` renders a bare `<p class="inline-error">` (`InlineError.tsx`, final return). The error is cleared by
  `startMove` (`clearActionError(); setMovingId(item.id)`, lines 58-61) and by `move`/`setCollapsed`
  (`useResourceFolders.ts`, `setActionError(null)` first). Design.md's reading matches the code exactly. D5 asserts the
  clear-on-reopen and a real re-pick after `unroute`, then checks persistence across `reload()`. Not inventing a Retry
  button is the right call for a test-only ticket.
- **Openers.** Sources and pipelines both have `aria-label="Move <name>"` buttons, rendered when `showActions` is true,
  which is the case once folders exist (`SourceListTable.tsx:86`, `PipelineListTable.tsx:122`). Connectors use the
  `ActionsMenu` labelled `<name> actions` with the "Move to…" item (`ConnectorRow.tsx:68`). This matches D5.
- **"Readable" at 390.** The error pin is `.folder-table__pin--extra` (sticky `left: 0`, `width: 100cqi`,
  `FolderedTableBodies.css:19-35`). Asserting that the `<p>` box lies within the `overflow-x: auto` scroller both at
  `scrollLeft` 0 and at the right end is a real test of the HEL-2078 pin: if `sticky` is removed, the box leaves the
  scroller after scrolling. The `scrollerBox` walk already exists in the pattern spec.
- **Seeding pattern.** The connector `POST /api/connectors` shape and the `seedSource`/`seedPipeline`/`seedFolder`/
  `file` helpers exist (`e2e/support/resourceFolders.ts`; pattern spec lines 35-64). Pipelines need a source; the
  pattern shows how.
- **AC coverage.** AC1 (fail, right item, readable, 1280 and 390) is covered by D1, D3 and D4. AC2 (stays put,
  retry/dismiss) is covered by D4(c) and D5. AC3 (hiding mutation goes red) is covered by D6 M1. I found no scope
  drift and no contract change.

### Verdict: CONFIRM

### Non-blocking notes

1. **D4(b): the "pinned header" clause is vacuous.** `.folder-table__header-row` is sticky only horizontally
   (`left: 0`); there is no `top` stickiness. The error row is therefore always below the header in normal flow, so
   "top >= header bottom" can never fail. Keep it if you like, but do not cite it as evidence that the row is not
   clipped. The overlay that actually exists at 390 is the connectors sticky actions column (`right: 0; z-index: 1`).
   It sits in a different `tr`, so it cannot cover the message.
2. **"Readable" does not detect clipped text.** The `<p>` is a block, so its box equals the pin's content box whether
   or not the text overflows it. Also assert `p.scrollWidth <= p.clientWidth`. That catches a `nowrap` inherited from
   a table `td` rule, which would push the text past the pin while the box check still passes. The injected message is
   short enough to fit at 390, so this guards future regressions rather than a known defect.
3. **D6 M2: pick one concrete mutation.** It is written as two loose alternatives, and `renderItem` has no index to
   be "off by one" with. A single, deterministic form would be clearer, for example
   `rows[rows.indexOf(item) - 1]?.id === actionError?.itemId`, or keying on the neighbour's id. Record the exact diff
   in the evidence file.
4. **`toBeInViewport()` does not scroll.** At 390 x 844, call `scrollIntoViewIfNeeded()` on the item row first.
   Make the horizontal scroll that follows (to the right end) operate on the scroller element, not on the window.
5. **D5 recovery.** Optionally also assert the "dismiss" path: cancel the re-opened picker and confirm that no error
   row comes back. Context names it but D5 does not test it. It is a one-line addition.
