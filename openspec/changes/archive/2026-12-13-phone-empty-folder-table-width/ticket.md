# HEL-2106: Phone overview table goes wide when the user's only folder is empty

## Description

Found while delivering HEL-2078.

At phone widths, an overview table that has folders keeps a minimum width of 840 px, so the pinned folder headers
have room. A table without folders keeps its normal phone layout. But when a user's only folder is empty, the table
still gets the wide layout, even though no folder holds anything.

## Acceptance Criteria

- At 375 and 390 px, a table whose folders are all empty is laid out like a table with no folders, unless the design
  decides an empty folder header still needs the wide layout. If so, design.md says why.
- Red first. The tables with folders and items, and the tables without folders, keep their current geometry.

## Links

- Linear: https://linear.app/helioapp/issue/HEL-2106
- Related: HEL-2078 (folders at 390 px, sticky folder header), HEL-2097 (no-folder geometry guard)
- Follow-ons, out of scope: HEL-2107 (folder polish), HEL-2108 (folder move-error e2e)
