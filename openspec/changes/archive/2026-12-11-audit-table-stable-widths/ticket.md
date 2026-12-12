# HEL-2075: Settings audit table: stable column widths across sorts, and no wrap at 390 px

## Description

Found while delivering HEL-2047. The problem was already there before HEL-2030.

The Settings audit history table has two layout problems:

* **Columns jump when you sort.** Every re-sort re-fetches page 1, and the column widths change with whatever text is on the new page.
* **Long resource ids wrap at 390 px.** At 390 px wide, a long resource id wraps against the edge of the table's scroll area.

## Acceptance Criteria

* Column widths stay the same across every sort and direction on a full page of results.
* At 390 px, a long resource id either truncates with its full value still reachable, or scrolls inside the table's scroll area. It never wraps at the scroll area's edge.
* Check in both light and dark themes against the running app, following DESIGN.md.

## Driver notes (claims to verify, not facts)

* Frontend-only layout ticket unless proven otherwise.
* Reproduce both defects in the RUNNING app before changing code (red evidence): page-1 column widths for every sort key and direction, and a 390 px screenshot of a long resource id.
* Widths must not depend on page contents (no JS measurement re-run per fetch). A truncated id keeps its full value reachable by keyboard and screen reader, not only on hover.
* Prove in both themes in the running app. A layout guard, if added, is a Playwright spec shown failing on the old CSS; a new e2e spec has no shard-weight row yet (HEL-2087 regenerates them).
