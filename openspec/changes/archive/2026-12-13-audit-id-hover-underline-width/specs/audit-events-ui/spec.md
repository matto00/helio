## MODIFIED Requirements

### Requirement: Audit table layout does not depend on page contents
The audit history table's column widths SHALL be fixed by the view, not derived from the text of the rows shown, so
that re-sorting, toggling a sort direction or changing page never moves a column edge at a given viewport width.
When the viewport is narrower than the table's minimum width, the table SHALL scroll horizontally inside its own
scroll area rather than narrowing its columns. A resource id and an API token id SHALL each render on a single line
that never wraps, except while the id itself has focus, when it SHALL be shown in full within its own cell; an id
wider than its column SHALL be truncated with an ellipsis, and its full value SHALL remain available to assistive
technology, to a pointer user, and to a keyboard user. The id's hover underline SHALL be only as wide as the id's
visible text: it SHALL end where a short id's text ends and SHALL NOT extend past the cell for a truncated id.

#### Scenario: Sorting keeps column widths
- **WHEN** a user with a full page of audit events sorts by each column in each direction at a fixed viewport width
- **THEN** every column of the table has the same rendered width after each sort as on the default sort

#### Scenario: Long resource id at 390 px
- **WHEN** a user whose events include a resource id longer than its column views the audit history at 390 px wide
- **THEN** the id occupies one line, ends in an ellipsis inside its cell, and the table scrolls horizontally within
  its scroll area instead of wrapping the id

#### Scenario: Truncated id is reachable without a pointer
- **WHEN** a keyboard user moves focus to a truncated resource id
- **THEN** the full id is shown, and a screen reader announces the full id rather than the truncated text

#### Scenario: Hover underline spans only the visible text
- **WHEN** a pointer user hovers a resource id that fits its column
- **THEN** the id's underline is no wider than the id's text, and does not run on to the end of the column
