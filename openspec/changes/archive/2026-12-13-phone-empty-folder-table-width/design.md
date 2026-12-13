## Context

The 840 px phone rule is `@media (max-width: 640px) { .source-list-table--foldered { min-width: 840px } }` in
`frontend/src/features/sources/ui/SourceListTable.css` (HEL-2078). `SourceListTable.tsx` adds `--foldered` when
`folderState.folders.length > 0`. Only the sources table has a folder-keyed width: pipelines (700 px) and connectors
(`ConnectorsPage.css`, 880 px) carry their own phone min-widths with or without folders (pinned by
`e2e/hel2078-overview-widths.spec.ts` "each table keeps its base geometry", HEL-2097), and the dashboards folder list is
not a table and has no folder-keyed width. So the ticket's "overview table" is, in practice, the sources table.

`FolderedTableBodies.tsx` renders a header row for every folder, empty or not, and sets `canMove = folders.length > 0`,
so with any folder each row gets the "Move to" action. The header's `.folder-table__pin` is `position: sticky; left: 0;
width: 100cqi` (`FolderedTableBodies.css`): it can only stay put while its cell (as wide as the table) is wider than the
scroller, i.e. while the table itself, not just overflowing cell content, is what scrolls.

Running-app probe (`.concertino/runs/HEL-2106/evidence/planning-probe-measurements.md`), 2 sources, one empty folder:

| 390 px (375 px)                    | no folder    | empty folder, today | empty folder, 840 rule removed |
| ---------------------------------- | ------------ | ------------------- | ------------------------------ |
| table / scrollable                 | 342/7 (327/10) | 840/498 (840/513) | 342/79 (327/82)                |
| source row height                  | 53           | 42                  | 71                             |
| folder name left at scroll end     | -            | 62 (62)             | -17 (-20), scroller edge at 24 |

## Goals / Non-Goals

**Goals:** decide whether an all-empty-folders table needs the wide layout; state it; guard it so the decision cannot
be undone silently.

**Non-Goals:** changing the 840 px value, the pinned-header mechanism, pipelines/connectors/dashboards, HEL-2107,
HEL-2108.

## Decisions

**D1. An empty folder header still needs the wide layout; keep `--foldered` keyed off "has any folder".**
Why: (a) the existing `resource-folders` requirement "Folder headers stay reachable at phone width" applies to every
folder header, and an empty folder's header is real UI (disclosure, name, count, actions menu, and it is a drop and
"Move to" target); with the rule removed the probe shows its name pushed 41-44 px past the scroller's left edge at
scroll end and the whole header shifting by the scroll offset: the HEL-2078 defect. (b) Removing the rule would not give
the no-folder layout the ticket asks for anyway: the rows keep the "Move to" action (an empty folder is a valid move
target), so rows are 71 px tall, not 53, and the table still scrolls 79-82 px. Matching the no-folder layout would mean
hiding the user's folder or its move target, which removes the feature.
Alternatives rejected: key the rule off "a folder holds at least one visible item" (breaks the pin, see above); a
smaller `min-width: max-content` for the all-empty case (still not the no-folder geometry, adds a third layout to
keep in sync, and the pin needs the table wider than the scroller, which is the same condition the 840 px rule meets);
hide empty folders at phone width (loses the move target and diverges from desktop and the phone sheet).

**D2. Revoked pipeline grant emptying a folder.** The pipelines table has no folder-keyed width (700 px with or without
folders), so a folder emptied by a revoked grant changes nothing about its geometry; its header stays pinned by the
700 px base width. Sources folders hold only the user's own sources (no grants), so "empty" there only means the user
moved or deleted the items. With D1 the rule never depends on item visibility, so no grant path can flip it.

**D3. Red first means a mutation red.** D1 keeps the shipped behaviour, so no test can be red on the base commit. The
guards are labelled as guards and each is proven failable by the mutation D1 rejects, applied temporarily in
`SourceListTable.tsx` (`--foldered` only when some row is in a folder): the jest case goes red and the new e2e spec goes
red at 375 and 390 px. The red run under the mutation is committed as `.txt` evidence before the comments are written,
and the mutation is reverted.

**D4. Guards.** Jest (`SourceListTable.folders.test.tsx`): with folders that are all empty the table still has
`source-list-table--foldered`. E2e (new spec `e2e/hel2106-empty-folder-width.spec.ts`, kept short, per-test users): at 375
and 390 px, one empty source folder and two unfiled sources: table offsetWidth >= 840, and folder name and actions
trigger inside the scroller at the same x at scroll start and end. Existing `hel2078-overview-widths` (folders with
items, and no folders) must stay green unchanged.

**D5. Comments.** The CSS comment above the rule and the class decision in the tsx say that an empty folder counts and
why, pointing at this change.

## Risks / Trade-offs

- A user who creates a folder and never fills it keeps a wide, scrolling sources table on a phone. Accepted: it is
  the layout every foldered table has, and the alternative breaks the folder header.

## Planner Notes

- Self-approved: scope narrowed to the sources table (the only folder-keyed width); D1 outcome is explicitly allowed by
  the ticket's acceptance criteria, so no escalation.
