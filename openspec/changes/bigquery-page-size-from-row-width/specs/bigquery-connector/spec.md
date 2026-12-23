## ADDED Requirements

### Requirement: Pages are sized to stay under the page limit
A BigQuery read SHALL ask for pages small enough that an ordinary result stays under the 8 MiB page limit. Once a reply
with rows has arrived, the next page SHALL ask for at most the number of rows that fit half the page limit at the
largest bytes per row of any reply so far (the reply's size on the wire divided by its rows), and never more than the
rows still wanted or 10,000. Until then, every request SHALL ask for at most the default row cap plus one (1,001) rows,
and a table-mode read SHALL ask for fewer when its schema's top-level column count says that many rows would not fit
half the page limit. Every page SHALL ask for at least one row. A page that is still over the page limit SHALL be refused with the page-limit read-limit
message, as before, and SHALL NOT be retried with a smaller size.

#### Scenario: A wide ordinary query result reads
- **WHEN** a query-mode read with a row cap of 25,000 reads a 50-column result of 8-character Latin-1 strings with more than 25,000
  rows, whose 10,000-row page would be over 8 MiB
- **THEN** the read returns 25,000 rows and reports truncated, and no reply BigQuery was asked for is over 8 MiB

#### Scenario: A wide ordinary table reads
- **WHEN** a table-mode read with a row cap of 25,000 reads the same 50-column table through the table-data API
- **THEN** the read returns 25,000 rows and reports truncated, and no reply BigQuery was asked for is over 8 MiB

#### Scenario: Small pages still meet the total limit
- **WHEN** a read in either mode receives many pages that each fit the page limit because they were sized small, and
  their rows together pass 192 MB
- **THEN** the read fails with the total-size message and requests no further page

#### Scenario: A default read is still one request
- **WHEN** a read with the default row cap of 1,000 reads a result of more than 1,001 rows in query mode, or in table
  mode from a table of at most 65 top-level columns
- **THEN** it sends one data request, as today

#### Scenario: A row too wide for any page is still refused
- **WHEN** BigQuery answers a one-row page that is larger than 8 MiB
- **THEN** the read fails with the page-limit read-limit message and sends no further request for that page

### Requirement: The row estimate is measured, with a margin
The price a BigQuery read charges for each held row against its 192 MB total and the shared source-rows pool SHALL be
at least 1.10 times the heap that row's built form was measured to retain, for every measured shape (narrow, wide,
numbers, timestamps, nulls, long text, nested, and the 50-column shapes), and SHALL NOT be lower than that. The 192 MB
total limit and the 8 MiB page limit SHALL NOT change.

#### Scenario: A 50-column, 25,000-row read fits the total
- **WHEN** a read in either mode holds 25,001 rows of 50 STRING columns of 8-character values whose characters are all
  at most U+00FF
- **THEN** their estimate is under 192 MB and the read succeeds

#### Scenario: Eight characters beyond Latin-1 meet the total
- **WHEN** a read in either mode holds 25,001 rows of 50 STRING columns of 8-character values that include a character
  above U+00FF
- **THEN** their estimate passes 192 MB and the read fails with the total-size message

#### Scenario: Nine-character values at 25,000 rows meet the total
- **WHEN** a read in either mode holds 25,001 rows of 50 STRING columns of 9-character values
- **THEN** their estimate passes 192 MB and the read fails with the total-size message, not the page-limit message

#### Scenario: A read really over the total is still refused
- **WHEN** a read in either mode holds rows of 50 columns of 100 characters each, whose estimate passes 192 MB
- **THEN** the read fails with the total-size message and requests no further page

#### Scenario: Every measured shape keeps the margin
- **WHEN** the heap measurement runs over every shape
- **THEN** each shape's estimate is at least 1.10 times its retained heap
