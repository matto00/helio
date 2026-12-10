# audit-events-ui Specification

## Purpose
Provides a minimal, read-only frontend surface, reachable from the settings/account area, that lets a user review their own audit history in human-readable form.

## Requirements

### Requirement: Read-only audit event list
The system SHALL render the authenticated user's own audit events as a table, showing a human-readable action, resource, actor, source, and timestamp for each row. Since every row is by construction the caller's own, the "actor" column SHALL be derived from the event's `source` (e.g. "You (browser)" for a UI-sourced event, "You (API token)" for a PAT-sourced event, "System" for a system-sourced event) rather than displaying the caller's own raw user id. The view SHALL offer no controls that mutate, delete, or export audit data.

#### Scenario: Viewing audit history
- **WHEN** an authenticated user with audit events navigates to the audit history view
- **THEN** the view displays their events with readable action, resource, actor, source, and timestamp values, most recent first

#### Scenario: No mutation affordance
- **WHEN** the audit history view is rendered
- **THEN** no button, link, or control on the view can modify or remove an audit event

### Requirement: Source is represented honestly
The system SHALL NOT present `source=pat` events attributable to MCP calls as a distinguishable "MCP" source, since the backend does not currently record MCP calls with a distinguishing value; the UI SHALL label such events consistently with how the API represents them (e.g. as PAT-sourced) rather than inventing a distinction the data cannot support.

#### Scenario: PAT-sourced event is labeled as PAT
- **WHEN** an event with `source=pat` is displayed
- **THEN** the UI labels it using only the source value returned by the API, without inferring or labeling it as "MCP"

### Requirement: Empty and error states
The view SHALL render a distinct empty state when the user has no audit events, and a distinct error state when the request fails, without breaking the surrounding page.

#### Scenario: No audit events yet
- **WHEN** an authenticated user with zero audit events opens the view
- **THEN** the view shows an empty-state message instead of an empty table with no explanation

#### Scenario: Request failure
- **WHEN** the audit events request fails
- **THEN** the view shows an error state and does not crash the page

### Requirement: Audit history is paged and says what a sort covers
The view SHALL show one server page of events at a time (50, newest first) with a range caption ("1-50 of 120 events") and, when more than one page exists, Previous and Next controls and "Page N of M". A page change SHALL keep the current rows on screen, marked busy, until the next page arrives. A column sort SHALL order only the page shown, because the server pages by time; while a sort other than the default (newest first) is active and more than one page exists, the view SHALL state "Sorted within this page".

#### Scenario: More events than one page holds
- **WHEN** a user has 120 audit events
- **THEN** the view shows the first 50 with the caption "1-50 of 120 events", "Page 1 of 3" and a Next control

#### Scenario: A sort covers the page shown
- **WHEN** the user sorts by the Action column while the history has more than one page
- **THEN** the rows of the current page are ordered by action and the view states "Sorted within this page"

#### Scenario: No note without a second page or a changed sort
- **WHEN** the whole history fits on one page, or no sort other than the default is active
- **THEN** no "Sorted within this page" note is shown
