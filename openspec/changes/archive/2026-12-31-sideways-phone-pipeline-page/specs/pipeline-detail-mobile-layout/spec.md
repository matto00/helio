## ADDED Requirements

### Requirement: A phone held sideways scrolls the whole page above the run buttons

On the phone layout, when the viewport is in landscape and at most 480px high, the header, any draft notice, the tab strip and the tab body
SHALL scroll together as one area that ends at the action bar's top edge, and the tab body SHALL NOT scroll on its own. No part of a pill
SHALL lie behind the navigation, with or without a draft and a notice. Without a notice, or with a notice of one text line, every step row and
every "Read a sample" button SHALL be fully visible at some scroll position. A draft notice SHALL stay visible at the top of that area while it scrolls, on an opaque background.
With the area scrolled to the top, every control SHALL keep the place and order it has on an upright phone. In every other viewport only
the tab body scrolls and the page is laid out as before.

#### Scenario: Draft and notice at 667x375

- **WHEN** a pipeline with an unsaved draft and the "This pipeline changed since you started editing." notice is shown at 667x375
- **THEN** Discard and Save & run end above the navigation's top edge, and a whole step row can be scrolled into view between the notice and
  the action bar

#### Scenario: Upright phones are unchanged

- **WHEN** the same pipeline is shown at 320x568, 375x812, 390x844 or 430x932
- **THEN** the header, notice and tabs stay fixed and only the tab body scrolls

## MODIFIED Requirements

### Requirement: Floating run pills with clearance
The phone page SHALL show a Dry run pill (secondary, opaque) and a Run pipeline pill (the page's only accent-filled
control) in an action bar above the glass bottom navigation. The action bar SHALL paint no background, border or shadow of its own.
Both pills SHALL be disabled while a run is queued or running. The action bar SHALL take part in the page's layout after the scrolling tab
body, so that the tab body ends at the action bar's top edge: at every scroll position, no tappable part of a control in the tab body SHALL
lie under a pill or under a pill's hit area. Scrolled to the end, the last item SHALL end above the action bar with a gap, and the action bar
SHALL end above the navigation's top edge. On a phone held sideways the scrolling
area that holds the tab body ends there in its place, with the same guarantee (see "A phone held sideways scrolls the whole page above the
run buttons"). The action bar SHALL hold a `draft-status` slot before the pills, on their line where the width allows
and above them otherwise, that is empty and zero-height when there is no draft, and the tab body SHALL give way when the bar grows. While the pipeline has an unsaved draft (see
`pipeline-draft-mode-ui`), the slot SHALL show "Draft · unsaved changes" and the pills SHALL be Discard (secondary, opaque) and Save & run
(the page's only accent-filled control) instead of Dry run and Run pipeline; Save & run SHALL be disabled while a save is in flight or a run
is queued or running.

#### Scenario: Last item clears the pills
- **WHEN** a pipeline with enough steps to scroll is scrolled to the end at 375×812
- **THEN** the last list item's bottom edge is above the action bar's top edge, which is above the nav's top edge

#### Scenario: Read a sample never lies under a pill
- **WHEN** a pipeline over a source billed per read, with its sample not loaded, is scrolled from top to end at 320px or 390px wide
- **THEN** at every position the visible part of "Read a sample" does not intersect the hit area of Dry run or Run pipeline

#### Scenario: Draft pills on a phone
- **WHEN** a step's config is edited in the step sheet at 375px
- **THEN** the action bar's `draft-status` slot shows "Draft · unsaved changes", the pills are Discard and Save & run, and the last list item still clears the action bar
