# app-shell-rail Specification

## Purpose
The desktop and tablet app shell: a 56px icon rail that keeps every section one click away, and a resizable,
collapsible context list beside it whose content depends on the current section (DESIGN.md §9).

## Requirements

### Requirement: Icon rail is always visible above the 768 breakpoint

At viewport widths above 768px (the phone layout applies under the existing `max-width: 768px` query, so 768px itself
stays a phone layout, as every page stylesheet already treats it) the shell SHALL render a 56px icon rail containing,
in order, Home, Dashboards, Data Sources, Data Pipelines, Connectors and Assistant, with Alerts, Settings and the
user's avatar menu at its foot. Every rail item SHALL be a link or button with an accessible name and a `title`
tooltip. The Alerts item SHALL show the number of unread alerts when there are any, in a neutral colour and in its
accessible name. The rail SHALL remain rendered and operable when the context list is collapsed. At 768px and below
the rail SHALL NOT render.

#### Scenario: Every section is one click away with the list collapsed

- **WHEN** the context list is collapsed at a 1280px or an 820px viewport
- **THEN** each of Home, Dashboards, Data Sources, Data Pipelines, Connectors, Assistant, Alerts and Settings is a
  single visible rail control that navigates to its route on one click

#### Scenario: Rail is absent on phones

- **WHEN** the viewport is 390px or 768px wide
- **THEN** no rail renders and the glass bottom nav renders, with Home added as its first tab (see
  `nav-section-registry`)

#### Scenario: Unread alerts on the rail

- **WHEN** three alerts are unread
- **THEN** the Alerts item shows "3" and its accessible name is "Alerts, 3 unread"; with none unread it shows no
  number

### Requirement: The active rail item is marked with the accent and aria-current
The rail item for the current section SHALL carry `aria-current="page"` and SHALL be the only rail item painted with
the accent (`--app-accent-dim` wash, `--app-accent` icon). On `/home` that item SHALL be Home; on `/dashboards` and
`/dashboards/:id` it SHALL be Dashboards. The indicator SHALL be static (no slide) until the motion foundation ships.

#### Scenario: Exactly one active item on a dashboard
- **WHEN** the user is on `/dashboards`
- **THEN** exactly one rail item has `aria-current="page"` and it is Dashboards

#### Scenario: Exactly one active item on Home
- **WHEN** the user is on `/home`
- **THEN** exactly one rail item has `aria-current="page"` and it is Home

### Requirement: Context list resizes by pointer and keyboard within clamps
The context list SHALL have a focusable separator (`role="separator"`, `aria-orientation="vertical"`,
`aria-valuemin=200`, `aria-valuemax=400`, `aria-valuenow` = current width, an accessible name). Dragging the separator
SHALL resize the list; Arrow Left/Right SHALL change the width in steps; Home/End SHALL jump to the minimum/maximum.
The width SHALL always be clamped to 200..400px, and SHALL default to 248px.

#### Scenario: Keyboard resize clamps at the maximum
- **WHEN** the separator is focused and Arrow Right is pressed repeatedly
- **THEN** the list widens and `aria-valuenow` stops at 400

#### Scenario: Pointer drag clamps at the minimum
- **WHEN** the separator is dragged 500px to the left
- **THEN** the list width is 200px

### Requirement: Context list collapses to rail-only and state persists per user
The context list SHALL collapse to rail-only via a labelled button, by double-clicking the separator, and by Enter on
the focused separator; a rail control SHALL re-expand it. The width and collapsed state SHALL persist server-side per
user (see `user-ui-preferences`) and SHALL be applied on the first paint of the authenticated shell, with no visible
jump from a default width or state. A pointer drag SHALL issue at most one preference write, at drag end; keyboard
resizing SHALL be debounced so a burst of key presses issues one write.

#### Scenario: State survives a reload and follows the user to another browser
- **WHEN** the user resizes the list to 320px, collapses it, then signs in on a different browser
- **THEN** the list renders collapsed on first paint, and on expanding it is 320px wide

#### Scenario: A drag writes once
- **WHEN** the user drags the separator across 200px in one gesture
- **THEN** exactly one preference write is sent, after the pointer is released

#### Scenario: Another user on the same browser gets their own state
- **WHEN** a different user, who has never resized the list, signs in on the same browser
- **THEN** the list renders expanded at 248px

### Requirement: Context list content follows the section
The context list SHALL show: on dashboard routes, the dashboard filter and folders (see `dashboard-folders`); on
Data Pipelines routes and on Data Sources routes, a filter and every pipeline (respectively every source) the user
owns, grouped by the user's folders of that kind followed by an "Unfiled" group, with the same folder controls as the
dashboards list (see `resource-folders`); a pipeline with an enabled schedule SHALL show its next run on its row in
mono type, and a source that feeds a scheduled pipeline SHALL show the soonest next run among those pipelines (both
from one `GET /api/pipeline-schedules` request, see `pipeline-schedule-list-api`); on Assistant routes, the existing
conversation list; on Home, Connectors, Settings and review routes, no context list (rail only, without changing the
saved collapsed state). The Sources and Pipelines lists SHALL offer the section's add action. The "View all" link to
the section overview SHALL show only while a detail page of the section is open; on the overview itself it is hidden,
since the rail already leads there.

#### Scenario: The pipelines list shows every pipeline by folder
- **WHEN** a user with 30 pipelines, 3 of them filed in "Finance", opens `/pipelines`
- **THEN** the context list shows "Finance" holding those 3 and an "Unfiled" group holding the other 27

#### Scenario: Move a pipeline from its context-list row by keyboard
- **WHEN** a user with a folder "Finance" focuses a pipeline row's actions menu in the context list, opens it with the
  keyboard, chooses "Move to…" and activates "Finance"
- **THEN** the pipeline is listed under "Finance" in the context list and on the overview table, and the move survives
  a reload

#### Scenario: Pipelines list no longer duplicates the table
- **WHEN** a user opens `/pipelines`
- **THEN** each context-list row shows only the pipeline's name (and its next run when scheduled), never the overview
  table's other columns

#### Scenario: Scheduled pipelines show their next run
- **WHEN** the user owns a pipeline with an enabled schedule whose next run is 14:00
- **THEN** that pipeline's row in the Pipelines context list shows its next run time in mono type

#### Scenario: Sources show the soonest scheduled run
- **WHEN** a source feeds two of the user's scheduled pipelines, next running at 14:00 and 09:00
- **THEN** that source's row in the Sources context list shows 09:00 and the pipeline running then

#### Scenario: Home has no context list
- **WHEN** the user opens `/home` with the context list expanded
- **THEN** no context list renders, and returning to `/dashboards` shows it expanded again

#### Scenario: Connectors still has no context list
- **WHEN** the user opens `/connectors`
- **THEN** no context list renders; connector folders appear on the Connectors page only

### Requirement: Delete lives on the overview rows
Pipelines and sources SHALL be deletable from their overview tables: the Data Pipelines and Data Sources
overview tables SHALL offer Delete as a row action on every row, and the detail pages SHALL NOT offer it (owner
ruling 2026-10-14). The action SHALL be reachable by keyboard and named with the item (for example "Delete Sales
Pipeline"), and SHALL sit behind the same confirmation the sidebar rows had. A pipeline delete SHALL warn that panels
bound to its Outputs will stop working. A source delete SHALL show the server's reference warning and, on a refused
delete, the conflict notice. A successful delete SHALL leave the user on the overview with the row gone; a refused one
SHALL leave the row in place and say why.

#### Scenario: Delete a pipeline from the overview
- **WHEN** the user opens `/pipelines`, chooses Delete on a row and confirms
- **THEN** the pipeline is deleted, the row disappears and the browser stays on `/pipelines`

#### Scenario: Refused source delete shows the conflict notice
- **WHEN** the user deletes a source still referenced by a pipeline from `/sources` and the server answers 409
- **THEN** the conflict notice renders on the overview and the source row remains

#### Scenario: Detail pages offer no Delete
- **WHEN** the user opens `/pipelines/:id` or `/sources/:id`
- **THEN** the header actions contain no Delete item

### Requirement: The overview row Delete confirm stays put under a double-click and opens in view
Wherever the page can scroll enough to compensate, opening, re-rendering or switching the row Delete confirm on the
Data Pipelines and Data Sources overviews SHALL NOT move the activated row's Delete button under the pointer: both presses of a double-click SHALL land on the same
button, and exactly one confirm, naming that row, SHALL open, including on rows created moments earlier whose
relative-time labels are still in their first minute. Relative-time labels in these tables SHALL change only on a
shared periodic tick, never because of an unrelated re-render. A keyboard activation SHALL reveal the confirm
immediately; a pointer activation SHALL reveal it once the double-click window has passed. At phone widths every
reveal SHALL leave the confirm's bottom at or above the top of the floating BottomNav. Where the page cannot scroll far
enough to hold the row still (near the top, or a page that does not scroll), the confirm's Confirm and Cancel SHALL
ignore the second click of a double-click, so no press of a double-click on Delete can delete or cancel anything.

#### Scenario: Double-click on a freshly created row at 375px
- **WHEN** the user double-clicks the Delete of a source created seconds ago, at 375px, with the row near the
  viewport bottom
- **THEN** both presses land on that row's Delete, the row's top moves by less than 2px, and one confirm naming that
  row opens

#### Scenario: Keyboard reveal clears the BottomNav
- **WHEN** at 375px the user presses Enter on a Delete near the bottom of the visible area
- **THEN** the confirm is scrolled into view with its bottom at or above the BottomNav's top, and it holds focus

#### Scenario: Pointer reveal of a bottom row
- **WHEN** the user clicks the Delete of the last visible row whose confirm would open below the viewport
- **THEN** the row does not move during the double-click window, and afterwards the confirm is fully in view (above
  the BottomNav at phone widths)

#### Scenario: Switching the confirm to another row
- **WHEN** a confirm is open under one row, the page can scroll far enough to compensate for the closing confirm, and
  the user double-clicks the Delete of a row below it
- **THEN** both presses land on the second row's Delete and only its confirm is open

#### Scenario: Switching near the top of the page deletes nothing
- **WHEN** a confirm is open under row A, the page is scrolled to the top, and the user double-clicks the Delete of
  the row below A
- **THEN** no delete request is sent and exactly one confirm is open

### Requirement: The document never scrolls on an authenticated desktop route
At viewport widths above 768px, on every route rendered behind sign-in (every route inside `AppShell`, plus the
`/connect/mcp` consent page), the document SHALL NOT be a scroll container: `document.documentElement.scrollHeight`
SHALL NOT exceed `window.innerHeight` and `window.scrollY` SHALL stay 0, regardless of how long the page content or the
context list is. Vertical scrolling SHALL belong to the page's own inner regions. A Playwright guard SHALL enforce this
at 1440x900 and 1280x800, and its route list SHALL be checked against the router so a new authenticated route is
covered or the guard fails.

#### Scenario: Every authenticated route fits at both desktop viewports
- **WHEN** a signed-in user with a 30+ item pipeline list, a pipeline with a long step list and a pipeline with a short
  step list opens each authenticated route at 1440x900 and at 1280x800, the long content is actually rendered (30+
  context-list items, the seeded dashboard panels, the long pipeline's inner region overflowing its height) and no
  request was rate-limited
- **THEN** on every route `document.documentElement.scrollHeight` is at most `window.innerHeight` and `window.scrollY`
  is 0

#### Scenario: Wheel over the step spine scrolls only the inner region
- **WHEN** the user wheel-scrolls down over the step spine of a pipeline with a long step list at 1440x900
- **THEN** `window.scrollY` stays 0 and the shell (command bar, rail, context list) does not move
- **AND** an inner scroll region under the pointer has scrolled

#### Scenario: A new authenticated route is not silently skipped
- **WHEN** a route is added inside `AppShell` in `AppRoutes.tsx` without being added to the guard's route list
- **THEN** the guard fails, naming the missing route

### Requirement: Shared pipeline schedules in the pipelines side list
The pipelines side list SHALL load schedules with `GET /api/pipeline-schedules?include=shared` (one request,
whatever the number of pipelines) and SHALL show a shared pipeline's next run with the same "next <time>" meta an
owned pipeline shows. The side list SHALL offer no control that writes a schedule, for owned or shared rows; schedule
writes stay on the owner's pipeline detail page (a grantee sees the read-only chip there). The sources side list SHALL
be unchanged.

#### Scenario: Grantee sees the next run of a shared pipeline
- **WHEN** a grantee opens the pipelines side list and a pipeline shared with them has an enabled schedule with a next run
- **THEN** that row shows "next <time>" exactly as an owned scheduled row does, alongside its "Shared" marker

#### Scenario: No schedule write from the side list
- **WHEN** a grantee interacts with a shared row in the side list (row link, "Move to…", drag)
- **THEN** no request to `PUT` or `DELETE /api/pipelines/:id/schedule` is reachable, and the detail page the row opens
  shows the schedule read-only

#### Scenario: Revoked grant
- **WHEN** the grant is revoked and the side list reloads
- **THEN** neither the row nor its next-run meta is shown

### Requirement: The rail fits a short window

When the window is too short for the rail at its normal spacing, the rail SHALL reduce the space around and between its
items and SHALL NOT shrink any item: every link and button stays 40px, the avatar control 28px. With the context list
open, a window 400px high SHALL show every rail item without a page scroll. With the "Expand list" control shown,
a window of 440px or less SHALL hide the logo, whose destination the Home item directly below it shares, unless the
logo holds the focus; a window 400px high SHALL then show every other rail item without a page scroll. The
logo SHALL NOT be hidden in any other state. In a window taller than the rail needs at its normal spacing, its layout SHALL NOT change.

#### Scenario: 400px high, list open

- **WHEN** the window is 1280x400 with the context list open, in either theme
- **THEN** the page does not scroll, and every rail item from the logo to the avatar lies inside the window at full size

#### Scenario: 400px high, list collapsed

- **WHEN** the window is 1280x400 with the context list collapsed
- **THEN** the page does not scroll, the logo is neither visible nor in the tab order, and every other rail item, "Expand
  list" included, lies inside the window at full size

#### Scenario: Just tall enough for the logo

- **WHEN** the window is 1280x441 with the context list collapsed
- **THEN** the page does not scroll and every rail item, the logo included, lies inside the window at full size

#### Scenario: The logo has the keyboard focus

- **WHEN** the list is collapsed, the logo holds the keyboard focus and the window becomes 400px high
- **THEN** the logo keeps the focus and stays visible until the focus moves on, and after that the active highlight lies on the active item

#### Scenario: Normal height

- **WHEN** the window is taller than 460px (508px with "Expand list" shown)
- **THEN** the rail keeps its normal spacing
