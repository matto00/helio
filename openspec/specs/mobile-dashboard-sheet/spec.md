# mobile-dashboard-sheet Specification

## Purpose
Provides a tappable command-bar title and a top-anchored sheet picker so phone-width viewers can
switch dashboards, sources, pipelines, and registry items — the item-level navigation the collapsed
sidebar used to carry — without forking state or introducing a second overlay mechanism. The sheet
descends from the command bar that triggers it and carries a section-appropriate create action, so
no section is a dead end on phone.

## Requirements

### Requirement: Tappable command-bar title on phone
Below the 768px breakpoint the command bar SHALL render a tappable title control showing the current
dashboard name on `/dashboards` and `/dashboards/:id` (and the current section/item name on `/sources`, `/pipelines`, `/registry`) with a
small chevron glyph so it visibly reads as a control. At 768px and wider the desktop breadcrumb markup and
behavior SHALL be unchanged. The control SHALL open the top-anchored navigation sheet, and SHALL close it
again when tapped while the sheet is open. Its chevron glyph SHALL indicate the sheet's open/closed state.

#### Scenario: Title visible and tappable on phone
- **WHEN** a dashboard is selected and the viewport is narrower than 768px
- **THEN** the command bar shows the dashboard name with a chevron, and tapping it opens the top-anchored
  navigation sheet

#### Scenario: The chevron reflects sheet state
- **WHEN** the sheet is open
- **THEN** the trigger's chevron indicates the open state rather than continuing to point toward an
  unopened sheet

#### Scenario: Desktop unchanged
- **WHEN** the viewport is 768px or wider
- **THEN** the phone title control is not rendered and the existing breadcrumb appears as before

### Requirement: Sheet dismissal and surface compliance
The sheet SHALL be an opaque `--app-surface-strong` surface rendered through the existing overlay infrastructure
(portal + `useOverlay` registration, following the `Modal`/`Popover` patterns — no third overlay mechanism). It SHALL
dismiss on backdrop tap, on a drag toward its anchored edge (upward, past the dismiss threshold), and on Escape, with a
single entrance animation that is disabled when reduced motion is in effect. "Reduced motion in effect" means the user saved Motion = Off, or saved no motion choice while the OS reports `prefers-reduced-motion: reduce` (appearance-preferences). A saved Full or Subtle choice is not reduced motion, whatever the OS reports. The drag affordance SHALL be
presented at the sheet's free edge — the bottom edge — rather than at the pinned top edge, and its pointer-tracked
region SHALL be at least 44px in its drag dimension. Focus SHALL be trapped while the sheet is open and restored to
the control that opened it on close.

#### Scenario: Backdrop dismisses
- **WHEN** the sheet is open and the user taps the backdrop
- **THEN** the sheet dismisses without changing the selection

#### Scenario: Swipe-up dismisses
- **WHEN** the user drags the sheet upward past the dismiss threshold
- **THEN** the sheet dismisses without changing the selection

#### Scenario: The drag strip remains a usable target
- **WHEN** the sheet is open at a 430px-wide viewport
- **THEN** the computed height of the pointer-tracked drag strip is at least 44px

#### Scenario: The sheet clears the floating bottom nav
- **WHEN** the sheet is open with a full list at a 430px-wide viewport
- **THEN** the drag strip's bottom edge sits above the floating bottom nav's top edge, so the sheet neither overlaps
  the capsule nor places its upward dismissal gesture in the home-indicator band

#### Scenario: Reduced motion disables the entrance
- **WHEN** `prefers-reduced-motion: reduce` is emulated on the running application for a user with no saved motion
  choice, or the user saved Motion = Off, and the sheet opens
- **THEN** the computed animation-name is `none` for both the sheet panel and its clipping element — the sheet
  appears in its final position rather than playing a shortened animation

#### Scenario: Initial focus lands on the list, not the create action
- **WHEN** the sheet opens
- **THEN** focus moves to the active item, or the first item when none is active — never to the create action

#### Scenario: Focus returns to the trigger
- **WHEN** the sheet is dismissed by any means
- **THEN** focus is restored to the command-bar control that opened it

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

### Requirement: Sheet rows meet the 44px touch-target minimum
Every tappable element in the sheet SHALL have a rendered height of at least 44 CSS px at phone width —
dashboard rows, section-item rows, the section create action, and the drag strip alike — following the
codebase's established 44px tap-target convention. The minimum SHALL be enforced in CSS and locked by a
static CSS regression test, and SHALL additionally be verified by computed-style measurement on the running
application at 430px and 768px, because a rule that reads correctly can still compute to less.

#### Scenario: Dashboard rows measure at least 44px
- **WHEN** the dashboard picker sheet is open at a 390px-wide viewport
- **THEN** every dashboard row's bounding-client-rect height is at least 44px

#### Scenario: Section item rows measure at least 44px
- **WHEN** the sheet is open on `/sources`, `/pipelines`, or `/registry` at a 390px-wide viewport
- **THEN** every item row's bounding-client-rect height is at least 44px

#### Scenario: Computed measurement confirms the floor
- **WHEN** the sheet is open at 430px and at 768px on the running application
- **THEN** the computed height of every row, of the header create action, of the empty-branch call-to-action
  element, and of the drag strip is at least 44px

#### Scenario: CSS lock guards the minimum
- **WHEN** the sheet-row rule in `MobileNavSheet.css` loses its at-least-44px minimum
- **THEN** a static CSS regression test fails

### Requirement: Sheet is anchored to the top-chrome seam and descends from its trigger
The phone navigation sheet SHALL be anchored to the top edge of the content area, positioned from the
shared `--app-top-chrome-height` seam declared in `theme.css`, so that its top edge coincides with the
bottom edge of the command bar carrying the control that opens it. The sheet MUST NOT re-derive
`env(safe-area-inset-top)` itself, and its **top anchor** MUST NOT be derived from `--bottom-nav-height` or
any other bottom-nav token. Its **bottom extent** SHALL clear the floating bottom nav and the bottom
safe-area inset, for which those tokens are the correct input. The entrance animation SHALL originate at that top
edge, and the control that opened the sheet SHALL remain visible and un-occluded for the entire entrance.

#### Scenario: Sheet top edge tracks the claimed safe-area inset
- **WHEN** the sheet is open at phone width and the claimed top inset is 0px, 47px, or 59px
- **THEN** the sheet's measured bounding-client-rect top coincides with the command bar's measured bottom
  edge in each case, the three measured values differ from one another, and no sheet row is occluded by the
  status-bar region

#### Scenario: The command bar is not covered or dimmed by the sheet
- **WHEN** the sheet is open or opening
- **THEN** the backdrop's top edge starts at the top-chrome seam, so the command bar is neither dimmed by
  the scrim nor overlapped by the panel at any frame, and the control that opened the sheet remains
  hit-testable

#### Scenario: The trigger toggles the sheet closed
- **WHEN** the sheet is open and the user taps the control that opened it
- **THEN** the sheet dismisses, preserving the behaviour today's full-viewport backdrop provides

#### Scenario: Nothing else outside the sheet is reachable while it is open
- **WHEN** the sheet is open
- **THEN** the command bar's other controls are inert, and focus remains trapped within the sheet

#### Scenario: The sheet is never painted over by its own backdrop
- **WHEN** the sheet is open
- **THEN** the sheet's panel is rendered above its own backdrop, notwithstanding any stacking context
  introduced by the clipping element used to constrain the entrance

#### Scenario: No independent inset derivation
- **WHEN** the sheet's stylesheet is inspected
- **THEN** it contains no `env(safe-area-inset-top)` occurrence, and no bottom-nav token appears in its top
  anchor

### Requirement: Top-anchored item picker
Tapping the title on `/dashboards` or `/dashboards/:id` SHALL open the navigation sheet listing all dashboards, sourced from the existing
`state.dashboards` selectors used by `DashboardList` (no forked state). Tapping an entry SHALL select that
dashboard via the same selection action `DashboardList` dispatches, and dismiss the sheet. The current
dashboard SHALL be visually indicated. The sheet SHALL contain no rename, delete, duplicate, import, export,
or actions-menu affordance. It SHALL expose at most one create affordance, as specified by
"Section-appropriate create action in the sheet".

#### Scenario: Switch dashboard from the sheet
- **WHEN** the user opens the sheet and taps a dashboard other than the current one
- **THEN** that dashboard becomes selected, its panels load, and the sheet dismisses

#### Scenario: Create is the only mutation affordance
- **WHEN** the sheet is open
- **THEN** no rename, delete, duplicate, import, export, or actions-menu affordance is present

### Requirement: Section-appropriate create action in the sheet, with full desktop parity
The mobile nav sheet SHALL offer a create action for every destination that has one on desktop, including Assistant ("New chat") — no destination's mobile entry point is silently dropped relative to desktop. Where a create action exists, it SHALL run the shared creation hook's flow, take its label and glyph from that hook, never show two create affordances at once, meet the 44px tap-target floor, and show a visible, human-readable failure if the create action fails without leaving a stale failure state or letting the sheet dismiss out from under a pending create — unchanged from the section's existing create-action behavior.

#### Scenario: Assistant has a mobile create action
- **WHEN** the mobile nav sheet renders the Assistant destination
- **THEN** a create ("New chat") action is present, matching desktop parity

#### Scenario: Create action runs the shared hook's flow
- **WHEN** the user activates a section's create action in the sheet
- **THEN** the same creation hook desktop uses for that section runs

#### Scenario: Never two create affordances at once
- **WHEN** the sheet renders a section with a create action
- **THEN** only one create affordance is shown for that section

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

### Requirement: The phone sheet's Unfiled title lines up with the folder rows

In the phone navigation sheet grouped by folder, the "Unfiled" group title SHALL share the folder header rows' left
edge and text inset: the left edge of the Unfiled title's first glyph box SHALL be within 0.5 px of the left edge of a
folder header's leading chevron, and the title row SHALL have the same left edge and height as a folder header row.

#### Scenario: Unfiled title aligns with a folder chevron

- **WHEN** a user with one folder holding one item and one unfiled item opens the navigation sheet for that section at
  390 px
- **THEN** the "Unfiled" title row's left edge equals the folder header row's left edge, and the title text's left
  edge is within 0.5 px of the folder chevron's left edge
