## MODIFIED Requirements

### Requirement: Timeline renders bound rows as a vertical chronological event list

An `output` panel bound to a timeline-kind Output SHALL render the Output's loaded rows as a vertical, ordered list of
events. Each entry SHALL show a time/order value (from the `time`-mapped column) and a description (from the
`event`-mapped column), accompanied by a marker and a connector line joining consecutive entries so the result reads
as a timeline — visually distinct from a line/bar chart. Entries SHALL be ordered by comparing the `time` values
(numerically when both parse as finite numbers, otherwise as plain strings) according to the Output's `config.sort`
(`"asc"` chronological by default; `"desc"` reverse-chronological; any other stored value is read as `"asc"`).

#### Scenario: Bound rows render as ordered entries

- **WHEN** a timeline Output has a `time` column and an `event` column mapped
- **THEN** the panel renders one entry per loaded row, each showing the time value and the event text
- **AND** entries appear in ascending time order by default, with a marker and connector per entry

#### Scenario: ISO dates read as human dates
- **WHEN** a `time` value is an ISO date or timestamp
- **THEN** it is shown as a human-readable date (a midnight-UTC stamp as that UTC calendar day in every timezone, a stamp with a time of day in the viewer's timezone with the time), inside a `<time>` element carrying the raw value
- **AND** a value that is not an ISO date is shown unchanged

#### Scenario: Reverse-chronological sort

- **WHEN** the timeline Output's `config.sort` is `"desc"`
- **THEN** the rendered entries appear in descending time order
