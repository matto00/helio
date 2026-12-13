## Why

A failed "Move to folder" on the sources, pipelines and connectors overview tables shows an inline error row under the
item (HEL-2035, pinned to the scroller at 390 px by HEL-2078). Only jest covers it, so nothing proves the row is
actually readable in a real browser at desktop and phone widths, sits under the right item, and that the optimistic
move is rolled back.

## What Changes

- Add one Playwright spec, `e2e/hel2108-folder-move-error.spec.ts`, that fails the folder move with `page.route`
  (a `500` on `PUT /api/<segment>/<id>/folder`) on each of the three overview tables at 1280 x 900 and at 390 x 844
  (touch, phone sheet picker), and asserts: the error row is on the moved item, visible and within the table scroller
  and viewport (not under the pinned folder header), the item stays in its original group, and the designed recovery
  (re-opening "Move to" clears the row; a re-pick with the route removed files the item) works.
- Record a red run (mutations hiding the row and attaching it to the wrong item) as committed evidence.
- No product code change unless the e2e exposes a real defect; any such fix is named in the PR.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None: test-only (`skip_specs: true`). The behaviour under test is already specified by `resource-folders`.

## Impact

- New file `e2e/hel2108-folder-move-error.spec.ts` (kept under ~400 lines, fast: new files are weighted at the shard
  median).
- No API, schema or migration change.
