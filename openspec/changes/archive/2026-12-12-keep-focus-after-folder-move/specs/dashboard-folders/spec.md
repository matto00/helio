## ADDED Requirements

### Requirement: The dashboards Move to picker keeps keyboard focus
In the dashboards context list, opening a dashboard's "Move to" picker SHALL move keyboard focus to the picker's first
enabled option. Pressing Escape inside the picker SHALL close it like its Cancel button. Closing the picker with
Cancel or Escape SHALL return focus to the control that opened it (the dashboard's actions menu button). After the
user picks a destination, focus SHALL go to the moved dashboard's actions menu button in its new place; when the
dashboard is not shown there because its new folder is collapsed, to that folder's header toggle; when the move fails
and the dashboard stays where it was, to its actions menu button. Focus SHALL never be left on the page body. The
picker's accessible name and its options' names SHALL be unchanged.

#### Scenario: Focus follows the moved dashboard
- **WHEN** a keyboard user moves dashboard "Sales" from Unfiled into the expanded folder "Work"
- **THEN** focus is on the "Sales actions" button inside "Work"

#### Scenario: Escape returns focus to the actions button
- **WHEN** a keyboard user opens "Move to" on "Sales" and presses Escape
- **THEN** the picker closes and focus is on the "Sales actions" button
