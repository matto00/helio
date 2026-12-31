# joint-run-reads Specification

## Purpose
One request that carries many of the reads a dashboard makes after a finished run, so refreshing many panels does not cost many requests,
without widening access or letting one account cause unlimited work.

## Requirements

### Requirement: One request answers many reads
`POST /api/run-reads` SHALL take 1 to 100 reads, each one of: rows of an Output (offset, limit up to 200, sort, filter), an Output's metadata,
its history, its insight, or a pipeline's summary. It SHALL answer one NDJSON line per read with its index, status and body, as each completes.

#### Scenario: Three panels in one request
- **WHEN** a page asks for the rows of three Outputs, each with its own filter, sort and offset
- **THEN** one request returns three lines, each with the rows of its own query

### Requirement: Each read answers as its single request does
The status and body of a read SHALL equal those of the matching single `GET` for the same caller at that moment, including access checks and
errors. One failing read SHALL NOT affect the others.

#### Scenario: Mixed access
- **WHEN** a request holds a read the caller may see, one they may not, and one for an unknown id
- **THEN** the first is answered `200`, and the other two get the same `404` body as their single requests

#### Scenario: An invalid filter
- **WHEN** one read names a filter column that is not eligible
- **THEN** that line is `400` with the single route's message and the other lines are answered

### Requirement: Joint reads have limits of their own
A joint request SHALL count as one request against the general limit, which SHALL NOT change. In addition one account (a user, with
any session or access token) SHALL be limited, per backend instance, to 1,200 joint reads a minute with a burst of 200, 2 joint requests at a
time, and 3 reads at a time. A refused request SHALL be `429` with `Retry-After`, run no read, and use none of the
read budget. A read that timed out SHALL keep its place among the 3 until its work has ended.

A rows read with a sort or a filter SHALL count as one more read for each full 10,000 rows saved for its Output; every other read SHALL count as one. An Output
the caller can't access SHALL count as one, whatever its size. A request that costs more than the budget can ever hold SHALL be let through when the budget
is full and SHALL be paid back in full before the next one.

#### Scenario: A filtered read of a large Output
- **WHEN** a request holds one filtered read of an Output with 50,000 saved rows and one plain read of it
- **THEN** 7 reads are taken from the budget

#### Scenario: Many large reads in one request
- **WHEN** an account with a full budget asks for 100 filtered reads of Outputs with 50,000 rows
- **THEN** the request is answered, and the next request is refused until the whole price is earned back

#### Scenario: The price reveals nothing
- **WHEN** a request names a large Output of someone else, with a filter
- **THEN** it counts as one read and is answered as not found

#### Scenario: A refused request is cheap
- **WHEN** a request with filtered reads of large Outputs is refused for lack of budget
- **THEN** none of their rows was gone through to price it

#### Scenario: The budget is used up
- **WHEN** an account asks for more reads than its budget holds
- **THEN** the answer is `429` with `Retry-After`, no read runs, and the same request succeeds after that time

#### Scenario: A session and an access token of one user
- **WHEN** a user reads through a session and through an access token
- **THEN** both draw on one budget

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
