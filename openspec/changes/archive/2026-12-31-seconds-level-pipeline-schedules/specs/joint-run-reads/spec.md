## MODIFIED Requirements

### Requirement: The filter check is remembered until the rows are written
For a filtered read, whether a column has few enough values for an exact filter SHALL not be worked out again by the same backend instance while its answer is
remembered and the Output's saved rows are not written or removed. Every write of saved rows, by a run or a backfill, SHALL give them a new version in the same transaction, also when only some rows changed; a write that changes no row MAY keep the version. The answer SHALL
always be the one the current rows give, on every backend instance, also when an earlier release wrote them or when they were removed.

#### Scenario: Repeated filtered reads
- **WHEN** the same filtered read is made twice with no write in between
- **THEN** the rows are gone through for the check once

#### Scenario: One saved row changes in place
- **WHEN** a write changes a single saved row, keeps all row ids, and gives the rows a new version, and a filtered read follows
- **THEN** the check is worked out again from the current rows

#### Scenario: Rows replaced by the previous release
- **WHEN** an answer is remembered and a backend of the previous release replaces all rows without giving them a new version
- **THEN** the check is worked out again at the next filtered read

#### Scenario: A write on another backend instance
- **WHEN** one instance holds an answer and another instance's run writes the rows
- **THEN** the first instance works the check out again at its next filtered read
