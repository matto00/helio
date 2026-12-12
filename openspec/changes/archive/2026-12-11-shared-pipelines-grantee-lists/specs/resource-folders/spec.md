## MODIFIED Requirements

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
