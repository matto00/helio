# sql-incremental-sync Specification

## Purpose
A SQL source can read only the rows its database has added since the last read and keep them in Helio, found by a column the user picks, without losing, doubling or skipping rows.

## Requirements

### Requirement: A SQL source can read only new rows
A SQL source SHALL have a sync mode, `replace` (the default, stored and answered as absent) or `incremental`. `incremental` SHALL need a cursor column. A source in `replace` mode, and every source stored before this
capability, SHALL behave exactly as before. In `incremental` mode a real run and a refresh SHALL first sync, and the run SHALL then read the stored rows. The user's query SHALL be wrapped and the last value SHALL be a
bound parameter. The read-only guard SHALL judge the query and every wrapped form of it, on PostgreSQL and MySQL.

#### Scenario: A second run
- **WHEN** a run stored the rows up to id 3, ids 4 and 5 are added to the table, and the pipeline runs again
- **THEN** the run reads ids 1 to 5, and the database was asked only for ids from 3 on

#### Scenario: The default
- **WHEN** a SQL source is created or read without a sync mode
- **THEN** each run reads the whole query, nothing is stored, and the answer holds no sync mode

### Requirement: Rows and cursor are saved together
A sync SHALL save its rows, the columns and the new last value in one transaction or not at all. A sync that fails, times out or is cut off SHALL change nothing. Syncs of one source at the same moment, on one or several
backends, SHALL neither store a row twice nor skip one, and none of them SHALL fail because of the others. A failure of the run after its sync SHALL leave the synced rows in place.

#### Scenario: A failed write
- **WHEN** the write of a sync fails after its rows were inserted
- **THEN** rows, columns, last value and counts are as before, and the next sync stores the same rows once

#### Scenario: Two backends
- **WHEN** two backends sync one source at the same moment while rows are being added
- **THEN** every row of the table up to the last value is stored exactly once

#### Scenario: Settings change during a sync
- **WHEN** the source's rows are cleared or its query is changed between a sync's read and its write
- **THEN** that read is not stored

#### Scenario: Start over and a new first sync during a slow one
- **WHEN** a sync has read, the owner starts over, another sync stores its rows, and the slow one then writes
- **THEN** the slow one stores nothing and no row is stored twice

### Requirement: The rows at the last value are read again
Each later sync SHALL read the rows at the last value again, and they SHALL replace the stored rows with that value. When the database holds no row at that value any more, the stored ones SHALL stay. Rows that are
identical SHALL all be kept. A sync that finds nothing changed SHALL store no row and remove none.

#### Scenario: More rows with the same value
- **WHEN** two identical rows and one other are stored at 10:00, a fourth row at 10:00 is added, and the source syncs
- **THEN** four rows at 10:00 are stored

#### Scenario: Reading an overlapping window again
- **WHEN** a source syncs twice and the table has not changed
- **THEN** the stored rows and their number are the same

#### Scenario: The newest row changed
- **WHEN** the row with the highest id changes its status and the source syncs
- **THEN** it is stored once, with the new status

#### Scenario: Old rows were purged
- **WHEN** every row at the last value has been deleted from the table and newer ones added
- **THEN** the stored rows stay and the newer ones are added

### Requirement: A sync reads a bounded part, and nothing in between is skipped
A sync SHALL read at most the source's row cap, and never more than the store keeps. The first sync SHALL read the newest rows; when there were older ones the source page SHALL say that they were not read. Every later sync SHALL read upward from
the last value in cursor order. When more rows are left than one sync reads, the next SHALL go on where it stopped, and the page, and the run with its partial-data notice, SHALL say so. When more rows share one value than one sync reads, the sync
SHALL be refused with a text that says so, and nothing SHALL move. A sync SHALL count the memory of everything it keeps; one too large for it SHALL stop with the message about the row cap and SHALL change nothing.

#### Scenario: A sync too large
- **WHEN** the rows a sync would read are too large together
- **THEN** the run fails with the source's name and the message about the row cap, the stored rows, last value and columns stay, and with a lower row cap the next sync reads on

#### Scenario: Catching up
- **WHEN** a source with a row cap of 3 has synced and 7 rows are added, some sharing a value
- **THEN** after enough syncs all 7 are stored once each, every run before the last carries the notice, and the last does not

#### Scenario: One value fills a whole read
- **WHEN** a source with a row cap of 3 and the last value 2 finds three rows with 2 and then one with 3
- **THEN** the row with 3 is stored by that sync, and with a row cap of 1 every row of a growing id is stored in turn, and once nothing is left neither page nor run says that rows are waiting

#### Scenario: An empty table
- **WHEN** the first sync finds no rows, and rows arrive later
- **THEN** the first run reads no rows without an error, and the next run stores and reads the new ones

#### Scenario: A first sync of a large table
- **WHEN** a table of 10 rows is synced for the first time with a row cap of 4
- **THEN** the 4 newest rows are stored, the page says that older rows were not read, and neither page nor run says that rows are waiting

### Requirement: Only a column with a dependable order is a cursor
Integer, decimal, date and time stamp columns, with or without time zone, SHALL be accepted; text, uuid, floating point, boolean, time and every other type SHALL be refused with a text that names what to choose. The last value SHALL keep its full
precision, microseconds and long numbers included. A cursor column that is missing, holds a null, `NaN` or infinity, or has another type than before SHALL be refused with a text of its own, in a run and in a refresh
too, and nothing SHALL move.

#### Scenario: Microseconds
- **WHEN** rows are at 10:00:00.123456 and 10:00:00.123457 and the last value is the first of them
- **THEN** the next sync reads from exactly 10:00:00.123456, on PostgreSQL and on MySQL

#### Scenario: A column holds a null
- **WHEN** a row with a null cursor value is added and a pipeline runs
- **THEN** the run fails naming the source and the column, and the stored rows and the last value are unchanged

#### Scenario: A clock change on MySQL
- **WHEN** a `TIMESTAMP` cursor passes the repeated hour of the server's time zone
- **THEN** no row of that hour is skipped or stored twice

### Requirement: A query that cannot be read in parts is refused
Saving an `incremental` source SHALL be refused with a fixed text when its query has a `LIMIT`, `OFFSET` or `FETCH` at its top level, does not start with `SELECT` or `WITH`, does not have balanced parentheses, or returns two columns of one name. A limit inside a subquery SHALL be allowed. An `ORDER BY`
SHALL be allowed and SHALL not change which rows are read. A trailing semicolon or comment SHALL be allowed. Saving SHALL also refuse what the database shows about the column; a query error or a database that does not answer SHALL be saved and reported as on a `replace` source.

#### Scenario: A limit
- **WHEN** a source is saved with `SELECT * FROM t ORDER BY id LIMIT 100` and `incremental`
- **THEN** it is refused with the text about `LIMIT`; the same query in `replace` mode is saved

#### Scenario: A trailing comment
- **WHEN** the query ends in `-- newest orders`
- **THEN** the sync reads its rows

### Requirement: Looking at a source never changes it
A step preview, draft preview, dry run, sample, source preview, Output backfill, schema detection and connection test SHALL never store a row or move the last value. They SHALL read the stored rows, or, before the first sync, the database.

#### Scenario: A preview
- **WHEN** rows were added to the table and a step preview, a dry run and a sample are made
- **THEN** stored rows, last value and time of the last sync are unchanged

### Requirement: The owner sees the state and can start over
The SQL form, the edit form and the source page SHALL show the mode and the column, and the texts SHALL say that late rows with an older value are not read and that changed rows are not updated. The page SHALL show stored rows, last value, last sync, dropped
rows, waiting rows and unread older rows. `GET /api/sources/:id/sync-state` SHALL answer them to the source's owner only, `404` to everyone else. "Start over" SHALL remove rows and last value after a confirmation that states the number of
rows, and only the owner SHALL be able to do it.

#### Scenario: Start over
- **WHEN** the owner confirms "Start over" on a source holding 40 rows
- **THEN** nothing is stored, and the next run reads the newest rows

#### Scenario: Another user
- **WHEN** a user who is not the owner asks for the state or for a start over, an editor of a pipeline that reads the source included
- **THEN** the answer is `404` and nothing changes

### Requirement: An editor's run may add rows to the owner's source
A run by the owner or an editor of a pipeline, a schedule, a webhook call or an auto-run SHALL sync the incremental sources it reads. The write SHALL be made in the context of the SOURCE's owner. Who may run a pipeline SHALL NOT change, and the run SHALL give the
editor no other way to change the source.

#### Scenario: An editor runs a shared pipeline
- **WHEN** an editor of a pipeline runs it and its incremental source has new rows
- **THEN** they are stored in the owner's source, and the editor's own requests for the source still answer `404`
