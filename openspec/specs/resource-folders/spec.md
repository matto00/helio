# resource-folders Specification

## Purpose
Per-user folders for organising the data sources, pipelines and connectors a user can see, persisted server-side so the
same grouping appears on every device; filing an item never affects any other user, the item itself or any grant.

## Requirements

### Requirement: Resource folders are private to the user who creates them
A source, pipeline or connector folder SHALL belong to exactly one user and one resource kind. No API response SHALL
expose another user's folders or filings, and the database SHALL enforce this with row-level security that holds for a
non-BYPASSRLS session. A folder of one kind SHALL never hold an item of another kind.

#### Scenario: A grantee never sees the owner's folders
- **WHEN** user A files a pipeline shared with user B into A's folder "Finance", and B calls
  `GET /api/pipeline-folders`
- **THEN** B's response contains none of A's folders or filings, and the shared pipeline is unfiled for B

#### Scenario: RLS blocks a cross-user read without application filtering
- **WHEN** a non-BYPASSRLS session with `app.current_user_id` set to B selects from the resource folder tables
- **THEN** no row belonging to A is returned, and an insert or update of a row owned by A is rejected

#### Scenario: A folder of one kind cannot hold another kind
- **WHEN** the user moves a source into one of their pipeline folders
- **THEN** the response is 404 and nothing is filed

### Requirement: Resource folder CRUD
For each kind `source`, `pipeline` and `connector`, `GET /api/{kind}-folders` SHALL return `{folders: [{id, name,
collapsed, createdAt}], assignments: [{itemId, folderId}]}`, folders ordered by creation time, assignments only for
items of that kind the caller can currently see. `POST /api/{kind}-folders` `{name}` SHALL create a folder (201).
`PATCH /api/{kind}-folders/:id` `{name?, collapsed?}` SHALL rename and/or set the collapsed state (400 when neither is
given). `DELETE /api/{kind}-folders/:id` SHALL delete the folder (204) and leave its items unfiled, never deleting an
item. Names SHALL be trimmed, 1..80 characters, unique per user and kind case-insensitively (409 on a duplicate, 400 on
an invalid name). An unknown id, a malformed id, another user's folder or a folder of another kind SHALL return the
same 404.

#### Scenario: Create, rename and reload
- **WHEN** the user creates source folder "Daily", renames it to "Morning", and later lists source folders from
  another browser
- **THEN** one source folder named "Morning" is listed

#### Scenario: The same name is allowed across kinds
- **WHEN** the user has a pipeline folder "Finance" and creates a source folder "finance"
- **THEN** the source folder is created (201)

#### Scenario: Deleting a folder unfiles its items
- **WHEN** a connector folder holding two connectors is deleted
- **THEN** both connectors still exist and appear unfiled

### Requirement: Move an item between folders
`PUT /api/data-sources/:id/folder`, `PUT /api/pipelines/:id/folder` and `PUT /api/connectors/:id/folder` with
`{folderId: string | null}` (the key required, no other key) SHALL file the item in that folder (replacing any
previous filing by the same user) or unfile it when `null`, answering 204. The item SHALL be one the caller can see
under its existing access rules (sources and connectors: the owner; pipelines: the owner or an editor or viewer
grantee), else 404; the folder SHALL be the caller's own folder of the same kind, else 404. Deleting an item SHALL
remove every filing of it.

#### Scenario: A grantee files a shared pipeline in their own folder
- **WHEN** a viewer grantee files a shared pipeline in their pipeline folder
- **THEN** it appears in that folder for the grantee, and the owner's folders and the grant are unchanged

#### Scenario: A stranger cannot file someone else's source
- **WHEN** a user moves a source they do not own into their own folder
- **THEN** the response is the same 404 as for an unknown id and nothing is filed

#### Scenario: A revoked grant hides the filing
- **WHEN** a grantee filed a shared pipeline and the grant is then revoked
- **THEN** the grantee's `GET /api/pipeline-folders` no longer lists that filing

### Requirement: Folders on the sources, pipelines and connectors overview pages
The Data Sources, Data Pipelines and Connectors overview pages SHALL group their rows by the caller's folders of that
kind: each folder with a disclosure control, its name and a count of its items, followed by an "Unfiled" group. The
user SHALL be able to create a folder, rename it inline, delete it with a confirm, collapse or expand it (saved via the
API and shared with the context list), move an item to a folder or to Unfiled from the item's row actions with the
keyboard, and move an item by dragging its row onto a folder or onto Unfiled. The "Move to" control SHALL be on every
row the list shows. The Data Pipelines overview and the pipelines context list SHALL show the caller's own pipelines
and every pipeline shared with them through a named viewer or editor grant, so a grantee's shared pipeline is a row
that offers "Move to" and can be dragged; the Data Sources and Connectors lists still show only the caller's own
items. Groups SHALL stay in folder creation order followed by Unfiled, and a column sort SHALL order the rows inside
each group without reordering the groups. A failed write SHALL roll back and show an inline error. The look SHALL
match the dashboard folders in both themes at desktop and phone widths.

#### Scenario: Sorting orders rows within each folder
- **WHEN** the user sorts the pipelines table by name
- **THEN** each folder's rows, and the Unfiled rows, are ordered by name, and the folders keep their order

#### Scenario: A grantee files a shared pipeline from the overview
- **WHEN** a viewer grantee of a pipeline owned by someone else opens `/pipelines`, chooses "Move to" on the shared
  pipeline's row and picks their own folder "Shared work", then reloads
- **THEN** the shared pipeline is listed under "Shared work" for the grantee, and the owner's folders, the owner's
  filing of that pipeline and the pipeline itself are unchanged

#### Scenario: A grantee files a shared pipeline through the API only
- **WHEN** a viewer grantee files a shared pipeline with `PUT /api/pipelines/:id/folder` (no UI involved) and then
  opens `/pipelines`
- **THEN** the API filing still works as before, and the shared pipeline now also has a row, shown in that folder in
  the overview and the context list (the API path is no longer the only way to file it)

#### Scenario: A grantee drags a shared pipeline in the context list
- **WHEN** an editor grantee drags the shared pipeline's row in the pipelines context list onto their own folder
- **THEN** the pipeline moves to that folder and the move is saved

#### Scenario: Move a connector from its actions menu with the keyboard
- **WHEN** the user opens a connector row's actions menu with the keyboard, chooses "Move to" and picks "Vendors"
- **THEN** the connector is listed under "Vendors"

#### Scenario: Move by keyboard and survive a reload
- **WHEN** the user opens a pipeline row's actions with the keyboard, chooses "Move to" and picks "Finance", then
  reloads
- **THEN** the pipeline is listed under "Finance"

#### Scenario: Move by drag
- **WHEN** the user drags a source row onto the "Vendors" folder
- **THEN** the source moves to "Vendors" and the move is saved

#### Scenario: Collapse persists across reloads
- **WHEN** the user collapses a connector folder and reloads
- **THEN** the folder is still collapsed and its count is still shown

### Requirement: Folder headers stay reachable at phone width
At a 390px-wide viewport, on the Data Sources, Data Pipelines and Connectors overview pages, each folder header's
disclosure control, name, count and actions menu SHALL lie inside the visible width of the table's scroll container
without any horizontal scroll, whatever the horizontal scroll position of that table, and SHALL NOT shift sideways when
the table is scrolled. A rename input, delete confirm or inline error shown in the header SHALL be pinned the same way.
(The dashboards folder list and the sources/pipelines context lists are not rendered at phone width; on a phone their
folders are shown by the phone item sheet.) Every folder header control SHALL meet the DESIGN.md §3 44px touch-target
floor under a coarse pointer, on the overview tables and on the desktop side lists alike. At 1280px with a fine pointer
the folder header SHALL render as it did before this requirement.

#### Scenario: The folder menu is reachable at 390 px without scrolling sideways
- **WHEN** the user opens `/pipelines` at 390px with a folder "Finance" and the table is at its leftmost scroll position
- **THEN** the "Finance folder actions" button's bounding box lies within the viewport and within the table's scroll
  container, and it can be tapped without scrolling

#### Scenario: The header stays pinned after scrolling the table sideways
- **WHEN** the user scrolls the sources overview table to its rightmost position at 390px
- **THEN** the folder's disclosure control and actions menu are still fully inside the visible width, at the same
  x position as at the leftmost scroll position

#### Scenario: Header controls meet the touch floor
- **WHEN** a folder header is rendered under a coarse pointer at 390px on the three overview pages, or at 1024px on the
  dashboards and sources/pipelines side lists
- **THEN** the disclosure control's and actions menu's touch targets are at least 44px tall and wide (expander or box)

#### Scenario: Desktop is unchanged
- **WHEN** the overview pages and the side lists are rendered at 1280px with a fine pointer in light and dark themes
- **THEN** the folder header's layout matches the pre-change rendering

### Requirement: The Move to picker opens in view on the sources table at phone width
At a 390px-wide viewport (the phone shell width, `(max-width: 768px)`), on every surface that renders the shared Move to
picker (the dashboards list, the sources and pipelines side lists, and the sources, pipelines and connectors overview
tables) wherever that surface is reachable at that width, choosing "Move to" on an item SHALL open the picker as a
modal bottom sheet whose title names the item being moved ("Move <item name> to"). Every option of the sheet and its
cancel control SHALL lie inside the viewport, and they SHALL be full-width rows meeting the DESIGN.md §3 44px touch
floor; the sheet SHALL be the shared bottom sheet sized to its content. Above the phone shell width, with a fine
pointer, the picker SHALL render as it did before this requirement (same placement, same size), and on the overview tables its compact options
and cancel control SHALL meet the 44px touch floor under a coarse pointer by a sized `::after` hit expander with the
tiling gap when that keeps every bisected hit extent at or above 44px, otherwise by the painted 44x44 boxes HEL-2078
shipped.

#### Scenario: Move to from the sources row actions at 390 px
- **WHEN** the user opens `/sources` at 390px with a folder "Finance", reaches a source row's "Move to" control and
  activates it
- **THEN** a sheet titled "Move <that source's name> to" opens with the "Finance" option and the cancel control inside
  the viewport, and tapping "Finance" files the source under "Finance"

#### Scenario: Every picker surface at 390 px
- **WHEN** the user opens "Move to" on an item at 390px on any surface that renders the shared picker at that width
- **THEN** the picker is a sheet that names that item, in both the light and dark themes

#### Scenario: Desktop picker unchanged
- **WHEN** the same picker is opened at 1280px with a fine pointer
- **THEN** its position and size match the pre-change rendering and no sheet opens

### Requirement: The Move to picker keeps keyboard focus
On the sources, pipelines and connectors overview tables and on the sources and pipelines side lists, opening an
item's "Move to" picker SHALL move keyboard focus to the picker's first enabled option. Pressing Escape inside the
picker SHALL close it like its Cancel button. Closing the picker with Cancel, Escape or, for the phone-width sheet, any
other dismissal of the sheet (its close button, a backdrop tap, a swipe) SHALL return focus to the control that opened
it. After the user picks a destination, focus SHALL go to the moved item's "Move to" opener in its
new place; when the item is not shown there because its new folder is collapsed, to that folder's header toggle; when
the move fails and the item stays where it was, to the control that opened the picker. Focus SHALL never be left on
the page body. The picker group's accessible name and its options' names SHALL be unchanged on these surfaces. These
rules SHALL hold both for the in-place picker and for the phone-width sheet.

#### Scenario: Focus follows the moved item
- **WHEN** a keyboard user opens "Move to" on pipeline "Alpha" (Unfiled) and picks the expanded folder "Work"
- **THEN** focus is on Alpha's "Move to" opener inside the "Work" folder

#### Scenario: Moving into a collapsed folder
- **WHEN** a keyboard user moves source "Orders" into the collapsed folder "Archive"
- **THEN** focus is on the "Archive" folder's header toggle, and the folder stays collapsed

#### Scenario: Cancel and Escape return focus to the opener
- **WHEN** a keyboard user opens "Move to" on connector "Stripe" and presses Escape (or activates Cancel)
- **THEN** the picker closes and focus is on the control that opened it

#### Scenario: A failed move returns focus to the opener
- **WHEN** the move request fails and the item is restored to its original folder
- **THEN** focus is on the control that opened the picker and the error is shown

#### Scenario: Phone width
- **WHEN** a keyboard user moves an item on an overview table at 390 px
- **THEN** the picker opens as the sheet that names the item, and focus follows the same rules

### Requirement: The dashboards list Move to picker names the item
The dashboards list's Move to picker group SHALL have the accessible name "Move <dashboard name> to folder", like the
other surfaces' pickers.

#### Scenario: Dashboards picker accessible name
- **WHEN** the user opens "Move to" on dashboard "Sales"
- **THEN** the picker's group is named "Move Sales to folder"

### Requirement: An empty folder's header is pinned at phone width like any other
On the Data Sources overview page at 375px and 390px, a folder that holds no visible item SHALL still be rendered as a
folder header (it is a valid "Move to" and drop target), and that header SHALL satisfy "Folder headers stay reachable at
phone width" exactly as a folder with items does. Consequently a sources table whose folders are all empty SHALL use
the same foldered phone layout (at least 840px wide inside its scroll container) as a table whose folders hold items;
whether the table uses the foldered layout SHALL depend on whether the user has any source folder, not on whether any
folder holds an item. A sources table with no folders SHALL keep its no-folder geometry (as wide as its scroll
container).

#### Scenario: Only folder is empty at 390 px
- **WHEN** a user with two unfiled sources and one empty source folder "Empty one" opens `/sources` at 390px
- **THEN** the table is at least 840px wide, and at the table's leftmost and rightmost scroll positions the folder
  name "Empty one" and the "Empty one folder actions" button lie inside the scroll container's visible width at the
  same x positions

#### Scenario: Only folder is empty at 375 px
- **WHEN** the same user opens `/sources` at 375px
- **THEN** the same holds as at 390px

#### Scenario: No folders keeps the no-folder geometry
- **WHEN** a user with sources and no source folder opens `/sources` at 375px or 390px
- **THEN** the table is exactly as wide as its scroll container, as before this change (guarded by
  `e2e/hel2078-overview-widths.spec.ts` "each table keeps its base geometry")

### Requirement: Folder header rows have one height on every overview table

A folder header row SHALL render at the same height on the sources, pipelines and connectors overview tables, at
1280 px and at 390 px viewport width, in the light and dark themes and in both densities (Comfortable and Compact).
Within one density the three tables' folder header rows SHALL differ by at most 1 px. The sources table's phone
layout with folders (its 840 px table width) and every table's item row height SHALL be unchanged by this requirement
unless the measured cause of the mismatch is the item row itself.

#### Scenario: Sources matches pipelines and connectors at desktop width

- **WHEN** a user with one folder of each kind, each holding one item, opens the sources, pipelines and connectors
  overview pages at 1280 px in the Comfortable density
- **THEN** the folder header row on each of the three tables has the same rendered height, within 1 px

#### Scenario: Heights match at phone width and in Compact density

- **WHEN** the same user opens the three overview pages at 390 px, and again with the Compact density, in the light
  and the dark theme
- **THEN** within each density and width the three tables' folder header rows have the same rendered height, within
  1 px

### Requirement: Overview group headers are one 44 px row under the touch gate and match the Unfiled header

On the sources, pipelines and connectors overview tables, a folder header row SHALL keep a disclosure control at least
44 px tall under the touch gate (`max-width: 768px` or a coarse pointer), and SHALL NOT add the density row padding on
top of that 44 px disclosure: at 390 px viewport width the folder header row SHALL be the 44 px disclosure row plus its row border and 0.5 px of
hit-region compensation (at most 46 px), the same height in both
the Comfortable and Compact densities and both themes. Above the touch gate the folder header row SHALL keep its
density-driven height. While a folder header shows its rename input or delete confirm, its controls SHALL keep the density inset around them
(the 44 px row applies to the resting header only). The vertical inset of a table's extra rows (a folder's message row, an item's Move to picker
row and failed-move message row) SHALL be unchanged under the touch gate. The Unfiled group header SHALL have the same rendered height as a folder header row on the same
table (within 1 px) at 1280 px and 390 px, in both densities and both themes. Item row heights SHALL be unchanged.

#### Scenario: Phone folder header is the 44 px row in both densities

- **WHEN** a user with a folder holding one item on each of the three overview tables opens them at 390 px, in the
  Comfortable and then the Compact density, in the light and the dark theme
- **THEN** each table's folder header row is the 44 px disclosure row plus its 1 px row border and 0.5 px of hit-region
  compensation (45 to 45.5 px measured; at most 46 px), identical in both densities, and its disclosure control is at
  least 44 px tall

#### Scenario: Desktop folder header keeps its density height

- **WHEN** the same user opens the three tables at 1280 px with a fine pointer
- **THEN** the folder header row heights are the ones recorded before this change (within 1 px) in each density

#### Scenario: Unfiled header matches a folder header

- **WHEN** a table shows a folder and the Unfiled group, at 1280 px and at 390 px, in either density and theme
- **THEN** the Unfiled group header row and the folder header row have the same rendered height within 1 px
