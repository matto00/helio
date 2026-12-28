## MODIFIED Requirements

### Requirement: Phone pipeline detail header
At or below 768px, `/pipelines/:id` SHALL show a compact header: a back control to the pipelines list, the pipeline
name in the mono family on one line truncated with an ellipsis (full name in its title), one status line (run status
dot and label · rows written · relative last-run time · truncation badge, or the live run state while a run is queued
or running, followed by the schedule state: "Add schedule", the schedule summary, and a visible "Paused" marker when
paused, with the full state in its title, opening the schedule dialog), and a
"Pipeline actions" menu holding Rename, Edit source (exactly one resolvable root), Add source, Add Outputs from a
shape, Set/Edit schedule, Pause/Resume schedule (when a schedule exists) and Share (owner only). Rename SHALL swap the
name for the "Pipeline name" field with Save, Cancel and the discard confirmation. The cost-verdict denial and the
run-truncation notice SHALL show under the tabs only when present. They SHALL be the first content of the scrolling tab body on every
tab and scroll with it, so that they take no fixed height from the list on a short screen.

#### Scenario: Paused schedule visible
- **WHEN** a pipeline with a paused schedule is opened at 375px
- **THEN** the status line shows the schedule with a visible "Paused" marker

#### Scenario: Never-run pipeline
- **WHEN** a pipeline that has never run is opened at 375px
- **THEN** the header shows the back control, the mono name and the actions menu, and no last-run figures

#### Scenario: Status notices leave room on a short phone screen
- **WHEN** a pipeline that shows the cost-verdict denial and an unread sample offer is opened at 667x375, with or without an unsaved draft
- **THEN** the notice is the first content under the tabs, "Read a sample" is fully visible at some scroll position, and the action bar ends above the navigation

### Requirement: Floating run pills with clearance
The phone page SHALL show a Dry run pill (secondary, opaque) and a Run pipeline pill (the page's only accent-filled
control) in an action bar above the glass bottom navigation. The action bar SHALL paint no background, border or shadow of its own.
Both pills SHALL be disabled while a run is queued or running. The action bar SHALL take part in the page's layout after the scrolling tab
body, so that the tab body ends at the action bar's top edge: at every scroll position, no tappable part of a control in the tab body SHALL
lie under a pill or under a pill's hit area. Scrolled to the end, the last item SHALL end above the action bar with a gap, and the action bar
SHALL end above the navigation's top edge. The action bar SHALL hold a `draft-status` slot before the pills, on their line where the width allows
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
