## ADDED Requirements

### Requirement: Conversion time is in step with the cell whatever its names are
Converting a cell between CSV and JSON SHALL NOT take time that grows with the square of the number of column names, including names chosen to share one hash code. Such a cell SHALL be converted, not refused, and every result and every named failure SHALL be the same as for any other names.

#### Scenario: Clashing names, both directions
- **WHEN** a CSV cell with thousands of header names sharing one hash code is converted to JSON and back
- **THEN** both conversions succeed, in time comparable to the same number of ordinary names

#### Scenario: A duplicate among clashing names
- **WHEN** one of those header names appears twice
- **THEN** the step fails with the existing `csv-malformed` duplicate-column reason
