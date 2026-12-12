## ADDED Requirements

### Requirement: The phone sheet groups items by folder
When the caller has at least one folder of the section's kind, the phone item sheet for dashboards, sources and
pipelines SHALL group its items like the desktop side list: each of the caller's folders of that kind in folder
creation order, with a disclosure header showing the folder name and item count (an empty folder still shows its header
with count 0), followed by an "Unfiled" group when there are unfiled items. Folders and filings SHALL be the caller's own
only; a pipeline shared with the caller SHALL keep its "Shared" subtitle and SHALL appear under the caller's folder it is
filed in, or under Unfiled, never under the owner's folder. Each folder SHALL show the same saved collapsed state the
desktop side list shows; toggling it in the sheet SHALL save it, and a failed save SHALL roll back and show an inline
error in the sheet. Each time the sheet opens, the folder holding the active item SHALL be shown expanded for that open
session even if it is saved collapsed, without changing the saved state; the user can still collapse it. When the caller
has no folders of that kind the sheet SHALL list items flat, as before. Every folder header SHALL be at least 44px tall.
Folder data for the sheet SHALL be requested only at phone width and only for the current section's kind, so desktop
routes make no additional folder requests.

#### Scenario: Pipelines sheet shows folders
- **WHEN** the user has a folder "Finance" holding pipeline "Revenue" and an unfiled pipeline "Ops", and opens the
  pipelines sheet at 390px
- **THEN** the sheet shows a "Finance" header with count 1 and "Revenue" under it, then an "Unfiled" group with "Ops"

#### Scenario: A grantee sees only their own folders
- **WHEN** a grantee who filed a shared pipeline in their own folder "Shared work" opens the pipelines sheet
- **THEN** the pipeline is under "Shared work" with its "Shared" subtitle, and no folder of the owner appears

#### Scenario: Collapse state matches the side list
- **WHEN** a folder is saved collapsed and does not hold the active item
- **THEN** the sheet shows its header collapsed with its items hidden, and tapping the header expands it and saves
  the expanded state

#### Scenario: The active item's folder is revealed on every open
- **WHEN** the active pipeline is in folder "Finance", the user collapses "Finance" in the sheet, closes the sheet and
  opens it again on the same pipeline
- **THEN** "Finance" is shown expanded with the active pipeline visible, and its saved state is still collapsed

#### Scenario: Grouped rows keep today's row behaviour
- **WHEN** the dashboards sheet is grouped by folders
- **THEN** each dashboard row keeps its active marking, its "Shared" subtitle when shared, its "Share" secondary action,
  and selecting it still selects the dashboard and closes the sheet; the footer action row still appears once, after
  every group

#### Scenario: An empty section still shows the empty state
- **WHEN** the caller has folders of the section's kind but no items
- **THEN** the sheet renders the section's `EmptyState`, not empty folder headers

#### Scenario: No folders keeps the flat list
- **WHEN** the user has no folders of the section's kind
- **THEN** the sheet renders the flat item list exactly as before

#### Scenario: Desktop requests no new folders
- **WHEN** the user loads `/dashboards` and `/pipelines` at 1280px
- **THEN** the set of folder API requests is the same as before this change

## MODIFIED Requirements

### Requirement: Same sheet mechanism for section item navigation
The frontend SHALL reuse the same title control and sheet component on `/sources`, `/pipelines`, and
`/registry` at phone width to list that section's items (the data `SidebarItemList` renders), navigating on
tap and exposing no editing affordances beyond the section's create action and the folder disclosure toggle (a saved
view state, not an edit of any item or folder). The frontend MUST NOT introduce
a second overlay/list mechanism for this. When a section has no items, the sheet SHALL render the shared
`EmptyState` primitive rather than a bare paragraph, carrying that section's create action as its
call-to-action where one exists. The empty-state icon, title and description SHALL come from a single shared per-section
table consumed by the sheet, and a test SHALL lock that table against the desktop sidebar's rendered copy
for the sections the sidebar owns, so the two cannot drift.

#### Scenario: Pick a pipeline on phone
- **WHEN** the user is on `/pipelines` at phone width and opens the sheet
- **THEN** the pipelines list appears, tapping one navigates to/selects it, and the sheet dismisses

#### Scenario: Empty section offers a way forward
- **WHEN** a section with a create action has no items and the user opens the sheet
- **THEN** the shared `EmptyState` primitive is rendered with that section's create action as its CTA, and
  the sheet can be dismissed normally

#### Scenario: Empty section without a create action is still not a dead end
- **WHEN** a section with no create action has no items and the user opens the sheet
- **THEN** the shared `EmptyState` primitive is rendered with its message and no CTA, and the sheet can be
  dismissed normally

#### Scenario: Phone and desktop empty states agree
- **WHEN** the same section is empty on the phone sheet and in the desktop sidebar, for a section whose
  sidebar empty state is owned by the shared sidebar body
- **THEN** both render the same empty-state icon, title and description

#### Scenario: Folder disclosure does not close the sheet
- **WHEN** the user taps a folder header in the sheet
- **THEN** the folder collapses or expands, nothing is navigated, and the sheet stays open
