# HEL-2108: e2e coverage for the folder move-error row

## Description

Found while delivering HEL-2078.

When moving an item to a folder fails, the overview tables show an error row. Only a jest test covers it today.

## Acceptance Criteria

* An e2e test makes the move request fail and checks that the error row appears on the right item and is readable. Run it at 1280 and 390 px.
* The test checks that the item stays where it was, and that a retry or dismiss behaves as designed.
* A mutation that hides the error row turns the test red.

## Driver notes (claims, verified in design.md)

- Test-only unless the e2e finds a real defect (then fix it in this PR and name it).
- Make the move fail with `page.route` on `PUT /api/{data-sources,pipelines,connectors}/:id/folder`, never by breaking the backend.
- Readable = visible, inside the table scroller at 390 px, not clipped by the pinned folder header or the HEL-2106 840 px phone layout.
- Red: a mutation that hides the error row (and one that attaches it to the wrong item) turns the test red.
- Do not edit e2e/hel2078-move-picker-pinned.spec.ts or hel2097-* specs (HEL-2114 lane).
