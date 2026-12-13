## Why

HEL-2106 reports that at 375/390 px the sources overview table takes the 840 px foldered layout when the user's only
folder is empty, and asks for it to be laid out like a table with no folders unless the design decides an empty
folder header still needs the wide layout. A running-app probe (`.concertino/runs/HEL-2106/evidence/
planning-probe-measurements.md`) shows it does: without the 840 px rule the empty folder's header scrolls 41-44 px
off the scroller's left edge (the HEL-2078 defect returns), and the rows still carry the "Move to" action, so the
table could not match the no-folder geometry anyway. The behaviour is correct but unstated and unguarded: nothing
stops a later change from keying the rule off "a folder holds an item" and silently breaking the pinned header.

## What Changes

- Keep the 840 px foldered layout for a sources table whose folders are all empty; record why in design.md and in
  the rule's comment in `SourceListTable.css` / the class decision in `SourceListTable.tsx`.
- Add guards that go red under the "key it off a folder holding an item" mutation: a jest case (all-empty folders
  still mark the table `--foldered`) and an e2e spec at 375 and 390 px (an all-empty-folders sources table keeps the
  840 px layout and its empty folder header stays pinned at scroll start and end).
- No change to pipelines or connectors (their phone min-widths, 700/880 px, are not folder-keyed) or to the
  dashboards list (not a table, no folder-keyed width).

## Capabilities

### New Capabilities

### Modified Capabilities
- `resource-folders`: states that an empty folder's header is pinned at phone width like any other, so a sources
  table whose folders are all empty keeps the foldered phone layout.

## Impact

- `frontend/src/features/sources/ui/SourceListTable.tsx` / `.css` (comments only, unless the guard finds a defect).
- `frontend/src/features/sources/ui/SourceListTable.folders.test.tsx`, one new e2e spec.

## Non-goals

- Changing the 840 px value or the foldered layout itself; folder polish (HEL-2107); move-error e2e (HEL-2108).
