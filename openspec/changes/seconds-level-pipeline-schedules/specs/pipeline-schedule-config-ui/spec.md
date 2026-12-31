## MODIFIED Requirements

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
