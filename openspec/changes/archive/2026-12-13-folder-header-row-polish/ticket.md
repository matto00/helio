# HEL-2107: Folder polish: sources header row height and phone-sheet Unfiled alignment

## Description

Found while delivering HEL-2078. Two small visual mismatches:

* On the sources overview table, folder header rows are 60 px tall. On the pipelines and connectors tables they are 52 px.
* In the phone navigation sheet, the Unfiled title is about 1 px out of line with the folder chevrons.

## Acceptance Criteria

* Folder header rows are the same height on all three tables, at 1280 and 390 px, in both themes and both densities.
* The Unfiled title lines up with the folder rows in the phone sheet.
* The measurements are taken against the running app and recorded before and after.

## Driver notes (claims to verify, not facts)

* Measure first in the running app (1280 and 390 px, light and dark, both densities).
* HEL-2106 (138367ac5) keeps the sources table at an 840 px phone layout whenever it has any folder; do not change that
  geometry. `e2e/hel2078-overview-widths.spec.ts` and `e2e/hel2106-empty-folder-width.spec.ts` stay green.
* The 60 px may come from the source rows' Move-to action height rather than the header; decide the right height with
  DESIGN.md's control-height tokens (sm/md).
* Red first: a geometry assertion that fails on the current heights.
* HEL-2108 (folder move-error row e2e) is out of scope.
