## ADDED Requirements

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
At a 390px-wide viewport on the Data Sources overview page, when the user scrolls the table to reach a row's actions and
chooses "Move to", every option of the picker that opens and its cancel control SHALL lie inside the visible width of the
table's scroll container and the viewport, at the scroll position the user opened it from, and they SHALL meet the
DESIGN.md §3 44px touch floor under a coarse pointer. The picker SHALL be pinned the same way the folder header is. At
1280px the picker SHALL render as it did before this requirement.

#### Scenario: Move to from the sources row actions at 390 px
- **WHEN** the user opens `/sources` at 390px with a folder "Finance", scrolls the table until a source row's actions
  menu is visible, opens it and chooses "Move to"
- **THEN** the "Finance" option and the picker's cancel control are inside the viewport and the scroll container, and
  tapping "Finance" files the source under "Finance"

#### Scenario: Desktop picker unchanged
- **WHEN** the same picker is opened at 1280px with a fine pointer
- **THEN** its position and size match the pre-change rendering
