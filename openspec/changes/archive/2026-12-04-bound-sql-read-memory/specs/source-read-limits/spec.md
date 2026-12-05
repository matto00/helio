## ADDED Requirements

### Requirement: A SQL read never buffers an unbounded row or result

A read of a SQL source (PostgreSQL or MySQL), on every path that reads one (a pipeline run or dry run, the source
sample, preview, refresh, schema inference and create), SHALL receive its result in bounded batches and SHALL refuse a
single row, or a single received batch, whose size is over the stated SQL fetch limit before the row or batch that
crosses the limit is allocated in
the server's memory. The refusal SHALL be a curated message that names the limit and states what to change, never a
driver message, a query fragment or a value from the row, and it SHALL be true for the case that triggered it (a
PostgreSQL refusal is per batch of rows, a MySQL refusal per row). A pipeline run, a dry run and the source sample
SHALL also name the source; refresh, preview, schema inference and create SHALL show the same curated message for the
source being edited. The connection the refusal happened on SHALL NOT be reused for a later read, and SHALL be
discarded without reading the rest of the result.

#### Scenario: One oversized value is refused before it is read into memory

- **WHEN** a SQL source's query returns a row holding one `text`, `bytea` or `json` value larger than the stated SQL
  fetch limit
- **THEN** the read fails with the curated fetch-limit message naming the limit
- **AND** the server's heap does not grow by the size of that value

#### Scenario: Many medium rows in one PostgreSQL batch

- **WHEN** a PostgreSQL source's rows are each well under the fetch limit but one fetch batch of them together is over it
- **THEN** the read fails with the curated batch message, which does not claim that a single row was too large

#### Scenario: A dropped connection is not reported as a limit

- **WHEN** a SQL read fails because the database connection was lost mid-read
- **THEN** the read fails with the generic SQL failure message, not a read-limit message

#### Scenario: The next read of the same source still works

- **WHEN** a read of a saved PostgreSQL source was refused by the fetch limit and a later read of the same source
  returns ordinary rows
- **THEN** the later read succeeds

### Requirement: A SQL read stays within a stated per-read heap budget

A SQL read SHALL keep a running estimate of the heap held by the rows it has kept, and SHALL fail with a curated message
naming the per-read budget as soon as that estimate would pass the budget, without reading further rows. The budget
SHALL cover the whole SQL source load as a pipeline run performs it: the largest batch the driver can hold at once,
the kept rows, and their conversion into the frame the run walks. The largest read the budget admits SHALL be measured
within it. Reads whose estimate stays within the budget SHALL return exactly the rows they return today. The refusal
SHALL reach a pipeline run, a dry run and the source sample as a source limit error naming the source, not as the
generic run failure.

#### Scenario: A wide read at the row ceiling is refused, not run out of memory

- **WHEN** a SQL source with `rowCap` 25000 selects rows whose values together would occupy more heap than the
  per-read budget
- **THEN** the read fails with the curated per-read budget message naming the budget
- **AND** the server does not run out of memory

#### Scenario: The largest admitted read stays within the budget

- **WHEN** a SQL source reads rows whose estimate is just under the per-read budget
- **THEN** the read succeeds and its measured peak heap, through the run's conversion into a frame, is at or below the
  budget

#### Scenario: Realistic tables keep working

- **WHEN** a SQL source reads one of the realistic shapes stated in the change's measurements (for example 25,000
  rows of ten short columns)
- **THEN** the read returns the same rows, values and types it returns today

#### Scenario: A pipeline run reports the source limit

- **WHEN** a pipeline run's SQL root is refused by the per-read budget or the fetch limit
- **THEN** the run fails with the curated message naming the source, not "Pipeline execution failed"

### Requirement: A SQL read keeps its whole-read time limit

Receiving a SQL result in batches SHALL NOT lift the existing 30 s time limit: the limit SHALL bound the whole read,
every batch included, on both dialects. A read past it SHALL fail as a timed-out read fails today, and its connection
SHALL be discarded.

#### Scenario: A slow read is stopped at the time limit

- **WHEN** a SQL source's query produces each batch quickly but takes longer than the time limit in total
- **THEN** the read fails at about the time limit with the SQL failure message and does not complete

### Requirement: SQL read limits are defined in one place

Every SQL read limit (fetch batch size, fetch limit, whole-read time limit, per-read budget and the estimate's coefficients) SHALL be defined
once, alongside the other source read limits, and read from there by every SQL read path; no call site holds its own
value.

#### Scenario: One definition

- **WHEN** the SQL fetch limit or per-read budget is changed in its one definition
- **THEN** every SQL read path (run, dry run, sample, preview, refresh, inference, create) applies the new value
