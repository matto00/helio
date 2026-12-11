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

### Requirement: Audit history is paged and sorted by the server
The view SHALL show one server page of events at a time (50, newest first by default) with a range caption ("1-50 of 120 events") and, when more than one page exists, Previous and Next controls and "Page N of M". A page change SHALL keep the current rows on screen, marked busy, until the next page arrives. A column sort SHALL be applied by the server across all of the user's events: choosing a column (or toggling its direction) SHALL re-fetch the first page sorted by the server, Previous and Next SHALL keep the chosen sort, and the rows SHALL be shown in the order the server returned them. The view SHALL NOT show a "Sorted within this page" note. Only the response to the most recent request SHALL be shown.

#### Scenario: More events than one page holds
- **WHEN** a user has 120 audit events
- **THEN** the view shows the first 50 with the caption "1-50 of 120 events", "Page 1 of 3" and a Next control

#### Scenario: A sort covers every page
- **WHEN** the user, on page 2 of a multi-page history, sorts by the Action column
- **THEN** the view requests page 1 with `sort=action&direction=asc`, shows "Page 1 of N", lists the events whose action labels sort first across the whole history, and shows no "Sorted within this page" note

#### Scenario: Returning to Settings keeps the sort
- **WHEN** the user sorted by Action, left Settings and came back
- **THEN** the view requests page 1 with the same sort and the header shows that sort over rows in that order

#### Scenario: Retry re-sends the failed request
- **WHEN** the user on page 3 chooses a sort and that request fails, then presses Retry
- **THEN** page 1 under the chosen sort is requested again, not page 3

#### Scenario: Paging keeps the sort
- **WHEN** a sort other than the default is active and the user presses Next
- **THEN** the next page is requested with the same `sort` and `direction`
