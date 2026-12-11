# pipeline-detail-resizable-panes Specification

## Purpose
Lets a user size each pane of the desktop pipeline detail page (steps list, step editor and row preview, live Output) to
what they are looking at, keeps the page inside the viewport, and remembers the sizes per user.

## Requirements

### Requirement: Every desktop pane has an accessible resize handle

At desktop widths (any width that does not use the phone layout) the pipeline detail page SHALL render a resize handle
for each of: the steps list (horizontal), the step editor against the step row preview (vertical, rendered only while a
step is selected), and the live Output pane (horizontal in the three-column layout; vertical, between the centre column
and the opened Output section, in the narrow-desktop disclosure layout, rendered only while that section is open). Each
handle SHALL expose `role="separator"`, the correct `aria-orientation`, a pane-named accessible label,
`aria-controls` naming the pane it sizes, and `aria-valuenow`, `aria-valuemin` and `aria-valuemax` in CSS pixels of that
pane's size, SHALL be focusable, and SHALL show the shared focus ring when focused.

#### Scenario: Handles present at 1280x800
- **WHEN** a user opens a pipeline with a selected step at 1280x800
- **THEN** three separators are present, labelled "Resize steps list", "Resize step editor and preview" and "Resize
  output pane", each focusable with `aria-valuenow` between its `aria-valuemin` and `aria-valuemax`

#### Scenario: Handles present in the narrow-desktop layout
- **WHEN** a user opens a pipeline with a selected step at a desktop width below the three-column threshold and opens
  the Output section
- **THEN** the steps-list and editor/preview separators are present and the Output separator is a horizontal-bar
  (vertically resizing) separator labelled "Resize output pane"

### Requirement: Handles resize by pointer and keyboard and reset by double-click

Dragging a handle SHALL resize its pane, following the pointer, within the pane's range. On a focused handle the arrow
keys along the handle's axis SHALL move the handle 16px in the arrow's direction (64px with Shift), Home and End SHALL
move it to the size limits, and the pane's size SHALL update accordingly. A double-click on a handle SHALL reset that
pane to its default size and forget its stored size.

#### Scenario: Keyboard resize of the steps list
- **WHEN** the steps-list separator is focused and the user presses ArrowRight
- **THEN** the steps list is 16px wider (unless already at its maximum) and `aria-valuenow` reports the new width

#### Scenario: Keyboard resize of the Output pane
- **WHEN** the Output separator in the three-column layout is focused and the user presses ArrowLeft
- **THEN** the Output pane is 16px wider (unless already at its maximum)

#### Scenario: Double-click reset
- **WHEN** the user has resized a pane and double-clicks its handle
- **THEN** the pane returns to its default size and a reload shows the default size

### Requirement: Minimum and maximum sizes hold, also across window resizes

Each pane SHALL have a fixed minimum and a maximum that depends on the live page size so the other panes keep their
own minimum (the centre column keeps at least 320px of width, the step preview keeps at least its title row plus some
rows of space). No drag, key press or stored value SHALL size a pane outside its range. When the window (or the page)
is resized, the applied size of every pane SHALL be clamped into the new range immediately, and the handle's
`aria-valuenow`/`aria-valuemax` SHALL reflect the clamped value.

#### Scenario: Drag past the limit
- **WHEN** the user drags the steps-list handle far past the right edge of the page
- **THEN** the steps list stops at its maximum and the centre column is still at least 320px wide

#### Scenario: Window shrink clamps a stored size
- **WHEN** the user has widened the Output pane to its maximum at 1600px and the window is then narrowed to 1280px
- **THEN** the Output pane's applied width is within the new range and the centre column is still at least 320px wide

#### Scenario: A resize after a window shrink does not spend a neighbour's stale size
- **WHEN** the Output's stored size is larger than the room after a window shrink and the user then drags the steps list narrower and back to where it was
- **THEN** the steps list returns to its starting width and the Output's applied width does not change (a user resize re-bases the other panes' stored sizes to their applied sizes)

### Requirement: Sizes persist per user

Pane sizes SHALL be stored per signed-in user in local storage and SHALL be applied on the next visit to any pipeline
detail page by the same user in the same browser. A missing, malformed or out-of-range stored value SHALL fall back to
the default (or be clamped), never break the page. Another user signing in on the same browser SHALL NOT see the first
user's sizes.

#### Scenario: Reload keeps sizes
- **WHEN** a user widens the steps list and reloads the page
- **THEN** the steps list has the same width after the reload

#### Scenario: Different user, default sizes
- **WHEN** a different user signs in on the same browser and opens a pipeline
- **THEN** every pane has its default size

### Requirement: The page fits the viewport at desktop widths

At desktop widths the pipeline detail page and its scroll containers above it SHALL never scroll: their scroll height
SHALL equal their client height, whatever the length of the step list or the height of a step's configuration. Content
taller than its pane SHALL scroll inside that pane.

#### Scenario: Long step list and tall step config
- **WHEN** a pipeline with a long step list (enough steps to overflow the steps pane) has a step with a tall
  configuration selected at 1280x800
- **THEN** the page container's scrollHeight equals its clientHeight, and the steps pane and the editor pane each
  scroll inside themselves

### Requirement: A larger Output pane draws a larger chart, live

In the three-column layout, making the Output pane wider SHALL make a chart Output rendered in it both wider and taller
(its card keeps a 3:2 aspect between a 220px and a 480px height), and the chart SHALL resize while the handle is being
dragged, before the pointer is released. Output cards that are not charts SHALL keep their current height. In the
narrow-desktop disclosure layout the chart card keeps its current height and the handle sizes the Output section.

#### Scenario: Chart grows mid-drag
- **WHEN** a chart Output is shown in the three-column Output pane and the user drags its handle 120px to the left
  without releasing
- **THEN** the chart's drawn width and height are both larger than before the drag began

#### Scenario: A stored Output width does not leak into the narrow-desktop layout
- **WHEN** the user has stored a wider Output pane and the page is then shown in the narrow-desktop disclosure layout
- **THEN** the body has no non-zero third column and the centre column takes the width the steps list leaves

### Requirement: A resized vertical pane keeps the chosen height

The step editor and the narrow-desktop Output section SHALL be content-sized (up to today's caps) until the user resizes
them; after that, the stored size SHALL be a fixed height applied to every step. A resize SHALL start from the pane's
current rendered height, so a press and release without movement changes nothing. A double-click on the handle SHALL
return the pane to content sizing.

#### Scenario: Fixed editor height across steps
- **WHEN** the user drags the editor/preview handle and then selects a step with a shorter configuration
- **THEN** the editor has the same height on both steps and the preview fills the rest of the column

#### Scenario: Click without drag
- **WHEN** the user presses and releases the editor/preview handle without moving
- **THEN** the editor's height and the stored sizes are unchanged

### Requirement: Dragging does not re-render the pipeline editor per pointer move

A pointer drag SHALL NOT re-render the step editor, the step list or the preview table on each pointer move; the size
change SHALL be committed once when the drag ends.

#### Scenario: Pointer moves during a drag
- **WHEN** the user drags a handle across many pointer moves
- **THEN** the step editor and the step list render no additional times until the pointer is released

### Requirement: Phone widths keep the stacked layout

At phone widths the pipeline detail page SHALL keep its stacked phone layout with no resize handles.

#### Scenario: 390px wide
- **WHEN** a user opens a pipeline at 390x844
- **THEN** the page shows the stacked phone layout and no element with `role="separator"` for these panes is rendered
