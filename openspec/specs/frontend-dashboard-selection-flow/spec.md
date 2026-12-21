## Purpose
Defines the frontend dashboard selection flow: default selection of the most recently updated dashboard, preserving an existing valid selection, and driving lazy per-dashboard panel loading from a clickable dashboard list.

## Requirements

### Requirement: Most-recent dashboard default selection
The system SHALL, when dashboard data loads and no prior selection exists, select the load target directly, using this precedence (the same precedence tab hydration uses): (1) the dashboard named by the authenticated `/dashboards/:id` URL when it is in the loaded list; (2) the signed-in user's saved active tab when it is in the loaded list; (3) no dashboard, when the user has a stored empty tab set; (4) when saved tabs survive pruning but none is active, the most recently viewed surviving tab; (5) otherwise the landing default: the first dashboard the user owns in the response (the backend sorts by most recently updated), or, when the user owns none, the first listed dashboard. The selection SHALL NOT pass through any other dashboard on the way to that target.

#### Scenario: Newest dashboard is selected by default
- **WHEN** dashboard data is loaded into frontend state with no deep link and no saved tab set
- **THEN** the selected dashboard is the first owned dashboard in the response, or the first listed dashboard when the user owns none

#### Scenario: Existing selection is preserved when still valid
- **WHEN** dashboard data refreshes and the current selected dashboard still exists
- **THEN** the frontend preserves the current selection instead of overriding it

#### Scenario: Deep link is selected directly on load
- **WHEN** the app loads at `/dashboards/B` while dashboard A is the landing default and B is in the list
- **THEN** every value `selectedDashboardId` takes during the load is `null` or `B`, never `A`

#### Scenario: Saved active tab is selected directly on load
- **WHEN** the app loads at `/dashboards` for a user whose saved active tab is C while A is the landing default
- **THEN** every value `selectedDashboardId` takes during the load is `null` or `C`, never `A`

#### Scenario: Surviving saved tabs with no active tab select the most recently viewed tab directly
- **WHEN** the app loads for a user whose saved tabs [D, E] survive pruning, none is active, E was viewed most recently, and A is the landing default
- **THEN** every value `selectedDashboardId` takes during the load is `null` or `E`, never `A`

#### Scenario: A stored empty tab set never selects the landing default
- **WHEN** the app loads at `/dashboards` for a user with a stored empty tab set while A is the landing default
- **THEN** `selectedDashboardId` stays `null` throughout the load

#### Scenario: Grantee deep link to a shared dashboard is selected directly
- **WHEN** a user who owns dashboard A loads `/dashboards/S`, where S is shared with them (editor or viewer) and A is their landing default
- **THEN** every value `selectedDashboardId` takes during the load is `null` or `S`, never `A`, and no request keyed on A (`/api/dashboards/A/...`) is issued during the load

### Requirement: Clickable dashboard selection flow
The system SHALL allow a user to change the active dashboard from a clickable list rendered on the left side of the app shell.

#### Scenario: User selects a dashboard from the list
- **WHEN** a user clicks a dashboard in the selection list
- **THEN** the frontend updates the selected dashboard

#### Scenario: Panel loading remains lazy and selection-driven
- **WHEN** the selected dashboard changes
- **THEN** the frontend requests panels for the newly selected dashboard
- **THEN** the frontend does not eagerly request panels for unselected dashboards

#### Scenario: New dashboard becomes selected after create
- **WHEN** a user creates a dashboard from the dashboard list
- **THEN** the created dashboard becomes the selected dashboard
- **AND** the existing selection behavior continues to apply for later manual changes

#### Scenario: Panel creation uses selected dashboard context
- **WHEN** a user creates a panel from the panel list
- **THEN** the create flow targets the currently selected dashboard
- **AND** the panel refresh flow remains scoped to that selected dashboard

### Requirement: The URL names the shown dashboard
When the dashboard view shows a dashboard because the user picked it — from the Dashboards list, the phone chip
row, the phone title sheet, the desktop breadcrumb picker, the command palette, or the dashboard tab strip — or
because a create, duplicate, import, proposal apply, tab close or delete changed the selection, the system SHALL
leave the address bar at `/dashboards/<id>` of the shown dashboard. A change of shown dashboard SHALL push one
history entry, except that a change caused by the routed dashboard disappearing SHALL replace it. When the selection
becomes empty the URL SHALL be replaced with `/dashboards`. Visiting `/dashboards` while a dashboard is selected
SHALL replace the URL with `/dashboards/<selected id>`. Back and Forward SHALL show the dashboard their URL names. A
`/dashboards/<id>` URL for a dashboard the user cannot see SHALL keep showing "Dashboard not found". Opening a
dashboard in a background tab SHALL NOT change the URL.

#### Scenario: Picking from the Dashboards list changes the URL
- **WHEN** a user on `/dashboards/A` clicks dashboard B in the Dashboards list at 1280x800 or 915x412
- **THEN** B is shown and the URL is `/dashboards/B`

#### Scenario: Picking from the phone title sheet changes the URL
- **WHEN** a user on `/dashboards/A` at 412x915 taps the title and then taps dashboard B in the sheet
- **THEN** B is shown and the URL is `/dashboards/B`

#### Scenario: Back returns to the previous dashboard
- **WHEN** a user has picked B from a picker while on `/dashboards/A` and then presses Back
- **THEN** the URL is `/dashboards/A` and A is shown

#### Scenario: A Back pressed at once after a pick or a tab close still agrees
- **WHEN** a user on `/dashboards/A` picks B (or closes tab A so B is shown) and presses Back before the page has
  finished rendering B
- **THEN** the URL is `/dashboards/A` and A is shown, never A in the address bar with B on screen

#### Scenario: Reload keeps the picked dashboard
- **WHEN** a user has picked B from a picker and reloads the page
- **THEN** B is shown and the URL is `/dashboards/B`

#### Scenario: Bare dashboards URL names the selection
- **WHEN** a user opens `/dashboards` while dashboard A is selected
- **THEN** the URL is replaced with `/dashboards/A`, and after picking B and pressing Back, A is shown

#### Scenario: Deleting the routed dashboard moves to its neighbour
- **WHEN** a user on `/dashboards/A` with tabs [A (active), B] deletes A
- **THEN** B is shown and the URL is replaced with `/dashboards/B`

#### Scenario: Creating a dashboard moves the URL to it
- **WHEN** a user on `/dashboards/A` creates dashboard C
- **THEN** C is shown and the URL is `/dashboards/C`

#### Scenario: Picking from the chip row adds one history entry
- **WHEN** a user on `/dashboards/A` taps chip B and then presses Back once
- **THEN** the URL is `/dashboards/A` and A is shown

#### Scenario: Closing a tab moves the URL to its neighbour
- **WHEN** a user on `/dashboards/A` with tabs [A (active), B] closes tab A and then presses Back
- **THEN** after the close B is shown at `/dashboards/B`, and after Back A is shown at `/dashboards/A`, reopened in
  the active tab in place of B (the existing replace-active-tab rule)

#### Scenario: A first run from the bare drop zone keeps its refine bar
- **WHEN** a user with an empty workspace on `/dashboards` builds a dashboard from a dropped CSV
- **THEN** the URL is `/dashboards/<new id>` and the first-run refine bar is shown

#### Scenario: Closing the last tab leaves the bare dashboards URL
- **WHEN** a user on `/dashboards/A` closes its only tab
- **THEN** the dashboard view shows "No dashboard open" and the URL is `/dashboards`

#### Scenario: An unknown deep link still shows not found
- **WHEN** a user loads `/dashboards/X` where X is not one of their dashboards
- **THEN** "Dashboard not found" is shown and the URL stays `/dashboards/X`

#### Scenario: A background-tab open keeps the URL
- **WHEN** a user on `/dashboards/A` middle-clicks dashboard B in the Dashboards list
- **THEN** A stays shown and the URL stays `/dashboards/A`

### Requirement: A pick is never undone by the route it replaces
A dashboard the user picks right after the URL changed to `/dashboards/A` SHALL stay the shown dashboard: the page's own
follow-up work for A SHALL NOT replace the pick with A. The pick SHALL add exactly one history entry, and the shown
dashboard SHALL NOT switch back to A on the way. This holds for the Dashboards list, the phone chip row, the phone title
sheet, the command palette and the dashboard tab strip.

#### Scenario: A pick at the moment the bare URL has become a dashboard URL
- **WHEN** `/dashboards` has just been replaced by `/dashboards/A` and the user picks C before the page has done its
  follow-up work for A
- **THEN** C is shown, the URL is `/dashboards/C`, and one Back returns to A

#### Scenario: A quick second pick
- **WHEN** a user on `/dashboards/A` picks B and then picks C at the moment B's page has rendered
- **THEN** C is shown, the URL is `/dashboards/C`, B is not shown again, and one Back returns to B
