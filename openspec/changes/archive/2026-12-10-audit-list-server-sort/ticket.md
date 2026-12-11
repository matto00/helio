# HEL-2047: Add a server-side sort parameter to the audit history list

## Description

origin_kind: followup
origin_ticket: HEL-2030

The Settings audit history table is server-paged, newest first. HEL-2030 added column sorting, but it sorts only the
page on screen, and a "Sorted within this page" note says so. A real sort across all events needs the server to sort
before paging.

## Acceptance criteria

- [ ] The audit events list route accepts a sort field and direction, validated against an allow-list of columns. Any
      other value is a `400`, never ignored.
- [ ] Paging stays stable under each sort, with a tiebreak on id, and the schema and a seam test cover the new
      parameters.
- [ ] Sorting a column in the Settings audit table re-fetches the first page sorted by the server, and the "Sorted
      within this page" note is removed.

## Driver brief (claims to verify, not facts)

- Allow-list of sortable columns; any other field or direction is a 400 (never ignored, never clamped).
- Stable paging under every sort with an id tiebreak (keyset or offset: design.md says which and proves page
  boundaries do not repeat or drop rows).
- Check whether the query needs an index for each sort (EXPLAIN on a realistic row count); add a migration only if
  measured to need one, re-checking the highest V on origin/main before adding it and immediately before merge.
- RLS/tenancy: sorting never widens what a caller can see; re-prove the access rule under each sort.
- UI: sorting re-fetches page 1 sorted by the server and the note is removed; prove it in the running app in both
  themes at 1280 and 390 px, red-first.
- Avoid HEL-2035 (folders: list pages, side lists) and HEL-2029 (dashboard backgrounds, appearance) files.
