## MODIFIED Requirements

### Requirement: Folders in the dashboards context list
The dashboards context list SHALL show each folder with a disclosure control, its name and a count of the dashboards it
holds, followed by an "Unfiled" group, with the filter applying across all groups. The user SHALL be able to create a
folder, rename it inline, delete it, collapse/expand it (persisted via the API), move a dashboard to a folder or to
Unfiled from that dashboard's row actions with the keyboard, and move a dashboard by dragging its row onto a folder or
onto Unfiled. When the user arrives at a dashboard filed in a collapsed folder, that folder SHALL be revealed once,
without saving; after that the disclosure control SHALL always toggle what is shown, including for the open
dashboard's folder, and save that state.

#### Scenario: Collapse persists across reloads
- **WHEN** the user collapses "Work" and reloads
- **THEN** "Work" is still collapsed and its count is still shown

#### Scenario: The open dashboard's folder can be collapsed
- **WHEN** the user collapses the folder holding the open dashboard
- **THEN** the folder collapses and `collapsed: true` is saved

#### Scenario: Move a dashboard by drag
- **WHEN** the user drags a dashboard row onto the "Work" folder
- **THEN** the dashboard moves to "Work" and `PUT /api/dashboards/:id/folder` saves it
