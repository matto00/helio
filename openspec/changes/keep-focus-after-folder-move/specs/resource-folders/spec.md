## ADDED Requirements

### Requirement: The Move to picker keeps keyboard focus
On the sources, pipelines and connectors overview tables and on the sources and pipelines side lists, opening an
item's "Move to" picker SHALL move keyboard focus to the picker's first enabled option. Pressing Escape inside the
picker SHALL close it like its Cancel button. Closing the picker with Cancel or Escape SHALL return focus to the
control that opened it. After the user picks a destination, focus SHALL go to the moved item's "Move to" opener in its
new place; when the item is not shown there because its new folder is collapsed, to that folder's header toggle; when
the move fails and the item stays where it was, to the control that opened the picker. Focus SHALL never be left on
the page body. The picker's accessible name and its options' names SHALL be unchanged.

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
- **THEN** focus follows the same rules, and the picker opens where HEL-2078 placed it
