## Why

HEL-2107 gave every overview folder header one density-driven height, but under the touch gate the header is the 44 px
disclosure row plus the 8 px Comfortable density padding on each side, about 60.5 px at 390 px: taller than every item
row in these tables (42-52.5 px) and than the phone sheet's 44 px folder rows. Separately, the overview Unfiled group
header is reported about 2 px shorter than a folder header, so the two kinds of group header do not line up.

## What Changes

- Under the touch gate (`@media (max-width: 768px), (pointer: coarse)`), the folder header row is the 44 px row the
  disclosure already is: the pin's vertical density padding no longer stacks on top of the 44 px disclosure (planned
  result: 44 px in both densities at 390 px, to be confirmed by measurement). Above the gate nothing changes (density
  padding as HEL-2107 set it).
- The overview Unfiled group header takes the same height as a folder header at every width, density and theme,
  scoped to the overview tables (the dashboards side list's static title is not touched).
- `e2e/hel2107-folder-header-heights.spec.ts` is extended (red first, mutation-checked): phone header height, the 44 px
  disclosure target, and Unfiled header = folder header.
- Measurements before and after at 390 and 1280 px, both themes, both densities, recorded in this change.

## Capabilities

### New Capabilities

### Modified Capabilities

- `resource-folders`: adds a requirement that folder and Unfiled group headers share one height, and that under the
  touch gate the header is the 44 px disclosure row rather than 44 px plus density padding.

## Impact

CSS only in `frontend/src/features/folders/ui/FolderedTableBodies.css` (and, if the measured Unfiled cause lives there,
a scoped rule for the overview's static title); the HEL-2107 e2e guard and any CSS unit test pinning the pin rule. No
API, schema, token or migration change.
