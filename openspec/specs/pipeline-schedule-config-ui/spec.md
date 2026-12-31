# pipeline-schedule-config-ui Specification

## Purpose
Defines the frontend schedule config surface in the pipeline editor — the schedule bar and dialog
that let a user set, edit, enable/disable, and clear a pipeline's cron/interval schedule, backed
by the HEL-414 schedule CRUD routes.

## Requirements

### Requirement: Schedule bar shows current schedule state
For the pipeline owner (HEL-1837: grantees get the read-only chip defined in "Schedule write controls are owner-only" instead), the pipeline detail page's single header region SHALL show the schedule summary, compactly, on
one line, alongside the bound-source and bound-type information: "No schedule set" when the
pipeline has no schedule, or the schedule's kind/expression, enabled state, and next-run time
(formatted as a local date/time) when one exists. The corresponding action — "Set schedule" when
no schedule exists, "Edit schedule" when one does — SHALL be available as an item in the header's
single actions menu (see `pipeline-editor-page`'s "Header actions consolidate into one menu"
requirement), not as its own always-visible button.

**Layout scope (HEL-1579).** The paragraphs above and the scenarios below describe the phone layout (at or below 768px, the river view), which is unchanged. On desktop there is no schedule bar: the header's schedule chip shows the state. "Add schedule" when there is none; otherwise the expression summary with "next <time>" (or "no next run yet"), and a muted "Paused" marker when disabled. Activating the owner's chip opens the schedule dialog. The chip's narrow forms key off the pipeline page's own content width (the viewport minus the rail and the 200–400px context list), not the viewport: at 800px of content width or less the chip is compact (expression ellipsized, the "next run" text moved into its title, "Paused" kept); at or below 600px of content width an active schedule's chip collapses to its icon and a paused schedule's chip shows only its "Paused" word, each with the full state in its title. For the owner it is never hidden. On desktop and phone, a schedule the system set to one minute SHALL show a "Slowed" marker with
the reason as its title.

#### Scenario: No schedule set
- **WHEN** `GET /api/pipelines/:id/schedule` resolves to no schedule (404)
- **THEN** the page header shows "No schedule set", the header's actions menu offers "Set
  schedule", and no next-run time is displayed

#### Scenario: Schedule exists and is enabled
- **WHEN** the pipeline has a schedule with `enabled: true` and a non-null `nextRunAt`
- **THEN** the page header shows the schedule's expression and the next-run time

#### Scenario: Schedule exists but has no computed next run yet
- **WHEN** the pipeline has a schedule with `enabled: true` and `nextRunAt: null`
- **THEN** the page header shows the schedule's expression without a next-run time, and does not
  render an error

#### Scenario: Desktop schedule chip
- **WHEN** the pipeline has a disabled interval schedule on desktop
- **THEN** the header chip shows "Every <interval>" with a "Paused" marker

#### Scenario: Slowed schedule
- **WHEN** the schedule carries `slowedReason`
- **THEN** the schedule state shows "Slowed", and the owner's dialog says what the interval was and why it changed

### Requirement: User can set a new schedule
The user SHALL be able to open a schedule dialog and create a schedule for a pipeline with no
existing schedule by choosing a kind (interval or cron), entering an expression, choosing a
timezone, and saving. On save, the frontend SHALL call `PUT /api/pipelines/:id/schedule`.
For an interval under 60 seconds the dialog SHALL state the 5-second minimum and how many live schedules the account has left, and
SHALL hint that the provider's own limits apply when the pipeline reads a REST, SQL or Twitch source.

#### Scenario: Interval schedule created via friendly picker
- **WHEN** the user selects kind "interval", enters a number and unit (e.g. 15 / minutes), and
  saves
- **THEN** `PUT /api/pipelines/:id/schedule` is called with `expression: "15m"` and the header's
  schedule section reflects the new schedule after the call resolves

#### Scenario: Cron schedule created
- **WHEN** the user selects kind "cron", enters a 5-field cron expression, and saves
- **THEN** `PUT /api/pipelines/:id/schedule` is called with that expression and the header's
  schedule section reflects the new schedule after the call resolves

#### Scenario: Account without live schedules
- **WHEN** a free-tier owner enters an interval in seconds
- **THEN** the dialog says that live schedules are not included and that one minute or slower is

### Requirement: User can edit an existing schedule
The user SHALL be able to open the schedule dialog for an existing schedule pre-filled with its
current kind, expression, enabled state, and timezone, change any field, and save via
`PUT /api/pipelines/:id/schedule`.

#### Scenario: Editing an existing schedule pre-fills the form
- **WHEN** the user opens the schedule dialog for a pipeline with an existing schedule
- **THEN** the kind, expression, enabled toggle, and timezone fields are pre-filled with the
  schedule's current values

#### Scenario: Saving an edit persists the change
- **WHEN** the user changes the expression and saves
- **THEN** `PUT /api/pipelines/:id/schedule` is called with the updated fields and the header's
  schedule section reflects the new expression after the call resolves

### Requirement: User can enable or disable a schedule
The page header and the schedule dialog SHALL each provide a way to toggle `enabled` without
altering the `kind`/`expression`/`timezone` fields, persisted via
`PUT /api/pipelines/:id/schedule`.

**Layout scope (HEL-1579).** The paragraphs above and the scenarios below describe the phone layout (at or below 768px, the river view), which is unchanged. On desktop the enable/disable control is a menu item in the header's "Pipeline actions" menu ("Pause schedule" / "Resume schedule") instead of a visible switch; it sends the same PUT with the unchanged kind, expression and timezone.

#### Scenario: Disabling from the header
- **WHEN** the user toggles the enabled control in the page header's schedule section
- **THEN** `PUT /api/pipelines/:id/schedule` is called with `enabled: false` and the same
  `kind`/`expression`/`timezone` as before

#### Scenario: Desktop pause and resume
- **WHEN** the user chooses "Pause schedule" from the header menu on desktop
- **THEN** a PUT is sent with the unchanged kind, expression and timezone and `enabled: false`

### Requirement: User can clear a schedule
The schedule dialog SHALL provide a "Clear schedule" action that calls
`DELETE /api/pipelines/:id/schedule`. After a successful delete, the page header's schedule
section SHALL return to the "No schedule set" state.

#### Scenario: Clearing an existing schedule
- **WHEN** the user clicks "Clear schedule" in the dialog for a pipeline with an existing schedule
- **THEN** `DELETE /api/pipelines/:id/schedule` is called and, after it resolves, the page header
  shows "No schedule set"

### Requirement: Invalid expressions and timezones are surfaced inline
When `PUT /api/pipelines/:id/schedule` responds with 400 or 409, the schedule dialog SHALL display the
response's `message` field as an inline error near the offending field's input, and SHALL NOT
close the dialog or clear the user's entered values.

#### Scenario: Invalid cron expression shows inline error
- **WHEN** the user saves a cron schedule and the backend responds 400 with a message identifying
  the malformed field
- **THEN** that message is displayed inline in the dialog and the dialog remains open with the
  user's input intact

#### Scenario: Invalid timezone shows inline error
- **WHEN** the user saves a schedule with a timezone the backend rejects as not a valid IANA zone
  id
- **THEN** the backend's error message is displayed inline in the dialog

### Requirement: Backward compatible — no schedule renders as today
Pipelines without a schedule SHALL render the pipeline editor's header and footer regions exactly
as they render for a pipeline with a schedule, aside from the schedule section itself showing
"No schedule set" instead of an expression/next-run summary.

#### Scenario: Existing editor layout unaffected
- **WHEN** a pipeline with no schedule is opened in the editor
- **THEN** the single header region, river view, and single footer region render exactly as they
  would for a pipeline with a schedule, and the header's schedule section shows only
  "No schedule set", with "Set schedule" available as an item in the header's actions menu

### Requirement: Schedule write controls are owner-only
The pipeline page SHALL offer schedule write controls (the interactive schedule chip including "Add schedule", the
"Set schedule"/"Edit schedule"/"Pause schedule"/"Resume schedule" menu items, the schedule dialog, and the
pause/resume action) only to the pipeline's owner (HEL-1837: read all, owner writes). An editor or viewer grantee, and
a caller whose ownership is not yet known, SHALL see a non-interactive read-only schedule chip when the pipeline has a
schedule, carrying the same expression, next-run and "Paused" state as the owner's chip, and no schedule chip or
schedule entry at all when it has none. The owner's controls are unchanged.

#### Scenario: Editor sees a read-only chip
- **WHEN** an editor grantee opens a shared pipeline that has an enabled schedule
- **THEN** the header shows the schedule's expression and next run in a chip that is not a button, and the actions
  menu offers no schedule item

#### Scenario: Viewer sees a paused schedule read-only
- **WHEN** a viewer grantee opens a shared pipeline whose schedule is disabled
- **THEN** the header shows the read-only chip with the "Paused" marker and no schedule write control

#### Scenario: Grantee with no schedule
- **WHEN** an editor or viewer grantee opens a shared pipeline that has no schedule
- **THEN** no "Add schedule" control and no schedule menu item is shown

#### Scenario: Owner unchanged
- **WHEN** the owner opens their pipeline
- **THEN** the chip opens the schedule dialog and the menu offers the schedule items exactly as before
