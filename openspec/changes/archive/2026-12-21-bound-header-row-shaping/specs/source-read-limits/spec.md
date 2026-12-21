## ADDED Requirements

### Requirement: Header-row shaping is bounded before rows are built

A read with `rowShape` `header_row` SHALL check, before it builds any row, that the header has at most 1,000 columns, that every column name is at most 1,000 characters, that columns × rows to build is at most the JSON value budget (750,000), and that the names' total characters × rows to build is at most 16,777,216, and that at most 8 names share one hash code. Building, classifying and flattening the rows MUST NOT take time that grows with the square of the column count (cells holding scalars). The plain-text length of a numeric header cell MUST be computed without writing the number out. A read over a bound SHALL be a read-limit refusal: `422` with a curated message on the routes that fail on a read error, `fetchError` on create, and the curated message naming the source in a run's error log. "Rows to build" is the smaller of the row limit and the rows the reply has. The message MUST say what to do (lower the row cap, narrow the range, or shorten or rename columns) and MUST NOT hold a cell value or a column name.

A read SHALL build at most as many rows as the source's effective row cap (a run: the rows it was asked for), and SHALL still report the reply's true row count wherever a row count is reported.

#### Scenario: A header number with a huge exponent
- **WHEN** the values are `[[1E+1500000000],[1]]`
- **THEN** the read is refused naming the 1,000-character limit, without the number being written out

#### Scenario: A wide header over many empty rows
- **WHEN** a header of 1,000 columns is followed by 25,000 empty rows and the source's `rowCap` is 25,000
- **THEN** the read is refused naming the cell limit and no row is built

#### Scenario: Long column names repeated over many rows
- **WHEN** a header of 30 names of 1,000 characters is followed by 25,000 empty rows and the source's `rowCap` is 25,000
- **THEN** the read is refused naming the header text limit and no row is built

#### Scenario: Many names with one hash code
- **WHEN** a header holds nine different names that share one hash code
- **THEN** the read is refused as a read-limit refusal and no row is built

#### Scenario: A long sheet at the default row cap
- **WHEN** a sheet of 10 columns and 100,000 rows is run with no `rowCap`
- **THEN** 1,000 rows are read, the result is truncated, and the available row count is 100,000

#### Scenario: A short wide sheet at a high row cap
- **WHEN** a sheet of 900 columns and 500 rows is read with a `rowCap` of 25,000
- **THEN** all 500 rows are read

#### Scenario: Preview of a refused sheet
- **WHEN** a client previews a source whose header has 1,001 columns
- **THEN** the answer is `422` naming the column limit, not `500` or `502`

### Requirement: A BigQuery result schema is checked before its rows are built

A BigQuery read SHALL be refused as a read-limit refusal, before any row is built, when more than 8 column names of the result, or more than 8 sub-field names of one record at any depth, share one hash code. A result SHALL NOT be refused for its column count.

#### Scenario: Colliding column names
- **WHEN** a BigQuery result has nine different column names that share one hash code
- **THEN** the read is refused with the limit message and no row is built

#### Scenario: Colliding names inside a record
- **WHEN** a record nested in another record has nine different sub-field names that share one hash code
- **THEN** the read is refused with the limit message and no row is built

#### Scenario: A wide ordinary table
- **WHEN** a BigQuery result has 10,000 columns with ordinary names
- **THEN** its rows are read in the result's column order

### Requirement: Limit numbers are checked without being expanded

A `rowCap` or `maxResponseBytes` in a request SHALL be range-checked without converting the number to an arbitrary-size integer first, whatever its exponent.

#### Scenario: A row cap with a huge exponent
- **WHEN** a source is created with `rowCap` `1E+1500000000`
- **THEN** the answer is the same `400` as for any other out-of-range `rowCap`
