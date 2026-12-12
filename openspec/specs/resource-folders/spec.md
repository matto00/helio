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
