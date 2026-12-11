## REMOVED Requirements

### Requirement: Audit history is paged and says what a sort covers
**Reason**: The page-local sort and its "Sorted within this page" note are replaced by a server-side sort across all
events (HEL-2047).
**Migration**: See "Audit history is paged and sorted by the server" below.

## ADDED Requirements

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
