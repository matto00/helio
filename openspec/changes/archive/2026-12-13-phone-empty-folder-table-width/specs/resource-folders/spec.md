## ADDED Requirements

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
- **THEN** the table is exactly as wide as its scroll container, as before this change
