## ADDED Requirements

### Requirement: Column names of SQL, CSV and dataset sources are checked before rows are built

A read of a SQL result (one without rows included), a CSV file or a dataset SHALL be refused as a read-limit refusal, before any row is built, when more than 8 different column names share one hash code. A CSV file SHALL be refused the same way when it is uploaded, fetched from a URL, inferred, refreshed or previewed, with the status those routes give the other CSV limits (`413`) and without storing a source or a schema; its header names SHALL be checked both as written and trimmed. The message SHALL be the one header rows use and SHALL NOT hold a name. A read SHALL NOT be refused by this check for its column count. The time of the check itself SHALL NOT grow with the square of the number of names, whichever names are given.

#### Scenario: A SQL result with clashing labels
- **WHEN** a query returns nine different column labels that share one hash code
- **THEN** inference and preview answer the limit message, a run fails naming the source, and no row is built

#### Scenario: A CSV file with clashing headers
- **WHEN** a pipeline runs over a CSV source whose header has nine different names that share one hash code
- **THEN** the run fails with the limit message naming the source

#### Scenario: Adding a CSV file with clashing headers
- **WHEN** such a file is uploaded, fetched from a URL, inferred, refreshed or previewed
- **THEN** the answer is `413` with that message, and nothing is stored or replaced

#### Scenario: Header names that clash only when trimmed
- **WHEN** nine header names share a hash code only after surrounding spaces are removed
- **THEN** the file is refused

#### Scenario: A dataset with clashing columns
- **WHEN** a pipeline runs over a dataset with nine different column names that share one hash code
- **THEN** the run fails with the limit message naming the source

#### Scenario: Eight clashing names
- **WHEN** a SQL result, CSV file or dataset has eight names that share one hash code
- **THEN** its rows are read as before

### Requirement: Collecting and ordering column names takes time in step with the rows

Ordering a page of stored rows by an Output's columns, deriving a draft preview's columns, naming the columns of a join, deriving the columns of a dataset created from a run's rows, summarising a run's rows for an Output's history, and ordering the rows of an insight pack SHALL take time that grows with the names once and each row's own fields once, whichever names are given. The names, their order and the order of keys SHALL be unchanged.

#### Scenario: Joining to, or saving, rows with chosen names
- **WHEN** a run joins to a source, or saves rows as a new dataset, and the rows hold tens of thousands of names whose different hash codes share a bucket
- **THEN** working out the column names takes time comparable to ordinary names, with the same names in the same order

#### Scenario: Summarising rows that each have their own names
- **WHEN** a run ends with thousands of rows that share no names
- **THEN** its history summary looks at each field of each row a fixed number of times, and is the same as before

#### Scenario: A narrow row under a wide schema
- **WHEN** a page of rows with a few fields each is ordered by a schema of tens of thousands of columns
- **THEN** each row costs its own few fields, and the result is byte for byte what it was
