# HEL-2127: Folder headers at phone width: match item row height and the Unfiled header

## Description

After HEL-2107, all three overview tables share one folder header height. Two mismatches remain:

* At 390 px in Comfortable density, folder headers are 60.5 px while item rows are 42-52.5 px. The 44 px touch toggle sits inside the 8 px density padding.
* The overview Unfiled group header is 2 px shorter than a folder header (pre-existing).

## Acceptance criteria

* Decide with DESIGN.md (density, touch targets) the right phone header height, keeping the 44 px touch target, and record the measurements before and after at 390 and 1280 px, both themes and both densities.
* The Unfiled header matches a folder header's height.
* HEL-2107's height guard (`e2e/hel2107-folder-header-heights.spec.ts`) is updated and stays failable.

## Driver brief notes

* Read HEL-2107's archived change (`openspec/changes/archive/2026-12-13-folder-header-row-polish`), HEL-2035 (resource folders) and HEL-2078 (overview widths).
* Re-measure on current main before deciding.
* `e2e/hel2078-overview-widths.spec.ts:162` is a candidate flake on these same tables: do not make it worse; do not "fix" it unless the change touches it.
