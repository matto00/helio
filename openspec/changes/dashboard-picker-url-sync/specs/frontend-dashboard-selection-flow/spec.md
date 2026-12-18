## ADDED Requirements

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
