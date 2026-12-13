## MODIFIED Requirements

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

## ADDED Requirements

### Requirement: The dashboards list Move to picker names the item
The dashboards list's Move to picker group SHALL have the accessible name "Move <dashboard name> to folder", like the
other surfaces' pickers.

#### Scenario: Dashboards picker accessible name
- **WHEN** the user opens "Move to" on dashboard "Sales"
- **THEN** the picker's group is named "Move Sales to folder"
