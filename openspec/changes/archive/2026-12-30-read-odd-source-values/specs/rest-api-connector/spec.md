## ADDED Requirements

### Requirement: A null item in a REST reply is a row with no values
A `null` among the items of a REST reply SHALL be one row that holds no value. The preview and a run SHALL both count it as
a row, and it SHALL count toward the row cap and the reported row count. The source page SHALL show the reply's other rows,
and the null item as a row of empty cells that adds no column.

#### Scenario: Preview on the source page
- **WHEN** a REST source answers `[{"id": 1}, null, {"id": 3}]` and the user presses Preview
- **THEN** the page shows three rows under the column `id`, the second one empty

#### Scenario: A run of the same reply
- **WHEN** a pipeline runs on that source
- **THEN** the run has three rows, and the second one holds no value

#### Scenario: Plain values with a null
- **WHEN** a pipeline runs on a source that answers `[1, null, 2]`
- **THEN** the run has three rows in the column `value`, the second one empty

#### Scenario: Nothing but nulls
- **WHEN** every item of the previewed reply is `null`
- **THEN** the source page stays usable
