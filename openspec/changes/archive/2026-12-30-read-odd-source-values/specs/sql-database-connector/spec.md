## ADDED Requirements

### Requirement: A SQL number that is not finite is read as null
A value in a floating-point or numeric column that is NaN, positive or negative infinity, or too large for a double
SHALL be read as null, and SHALL NOT fail the read. Schema detection, the source preview, the refresh, the pipeline sample
and a run SHALL all read it so. Every other value of the row, and every other row, SHALL be read as without it.

#### Scenario: NaN and infinity from PostgreSQL
- **WHEN** a PostgreSQL source's query answers `NaN`, `Infinity` and `-Infinity` in `float4`, `float8` and `numeric` columns, beside rows of ordinary numbers
- **THEN** the preview and a run hold every row, null in the place of each of those values, and the ordinary numbers unchanged

#### Scenario: The column's type
- **WHEN** schema detection reads a column with ordinary decimals and a `NaN`
- **THEN** the column is a `float` that can be empty
