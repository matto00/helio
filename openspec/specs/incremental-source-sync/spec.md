# incremental-source-sync Specification

## Purpose
A source can add the rows of each delivery to the ones it holds instead of replacing them, up to a cap that keeps the newest rows, and the
app says when older rows were dropped. It is off by default for every source.

## Requirements

### Requirement: Incremental mode adds rows
A delivery accepted by a webhook source in `incremental` mode SHALL add its rows after the stored ones, in one transaction with the source's
columns. The mode in force SHALL be the one stored when the delivery is written, not when it was admitted. Of two deliveries at once, both SHALL
be stored. A refused or failed delivery SHALL change nothing. A delivery of no rows SHALL answer `200`, change neither rows nor columns, and start no
pipeline. Rows SHALL survive a restart. A row key and a setting that skips repeated deliveries, both off by default, can keep rows from being added
(see `incremental-append-dedupe`); without them every row is added. A source in `replace` mode SHALL behave exactly as before this capability existed.

#### Scenario: Adding
- **WHEN** a source in `incremental` mode receives three rows and then one row
- **THEN** a pipeline run reads four rows, the three first

#### Scenario: Two deliveries at once
- **WHEN** two deliveries are sent together to a source in `incremental` mode
- **THEN** both answer `200` and a run reads the rows of both, each delivery's rows together

#### Scenario: A failed write
- **WHEN** the write of a delivery fails after its rows were inserted and before it commits
- **THEN** the answer is `503` and the rows, columns and dropped counts are as before

#### Scenario: The same delivery twice
- **WHEN** a sender repeats a delivery that was already stored by a source with no row key that does not skip repeats
- **THEN** its rows are stored twice

### Requirement: Stored rows are capped and the newest are kept
A source in `incremental` mode SHALL hold at most a fixed number of rows, a fixed number of bytes of stored text, and only as much as one read may hold in
memory; the newest delivery SHALL always be kept whole. A delivery that passes a limit SHALL be accepted and the oldest rows SHALL be dropped in the same
transaction. When only the row limit is passed, exactly the newest rows up to that limit SHALL remain. A run that reads while rows are dropped SHALL see the state
before or after, never between. The row limit SHALL NOT be above the number of rows up to which a pipeline updates by itself.

#### Scenario: Past the row limit
- **WHEN** a source that holds its row limit receives one more row
- **THEN** a run reads exactly the limit, without the oldest row and with the new one

#### Scenario: Past the size limits
- **WHEN** deliveries together pass the byte or the memory limit before the row limit
- **THEN** whole oldest deliveries are dropped until the rest fits, and the source still previews and runs

#### Scenario: Reading during a drop
- **WHEN** a run reads a source while a delivery drops rows from it
- **THEN** the run's rows are one whole state, with columns and dropped count that belong to it

### Requirement: Dropped rows are reported
The source page SHALL show how many rows are stored, and, once any were dropped, how many older rows have been dropped and when the last were. Every run and server-run
pipeline preview that reads such a source SHALL carry the partial-data notice, naming the source, the rows read and the number dropped; a stored run SHALL show the same
notice later. An editor draft preview is computed from source samples, which hold no dropped count, and does not carry the notice. The count SHALL start again when a
delivery replaces the rows.

#### Scenario: A run after a drop
- **WHEN** a source has dropped 5 older rows and a pipeline reads it
- **THEN** the run succeeds, its notice says that only the newest rows were read and that 5 older rows have been dropped, and its run record shows the same

#### Scenario: Nothing dropped
- **WHEN** a source in `incremental` mode has never passed a limit
- **THEN** neither the page nor a run says that rows were dropped

### Requirement: Columns of different deliveries merge
The source's columns SHALL cover every column a run makes from its stored rows. A column missing from some rows SHALL be nullable. A column whose values have been only
null SHALL take the type of the first other value. Two different types SHALL join as they do within one delivery. Whether a nested object is read as separate columns or as one
column SHALL be decided when it is first received and SHALL NOT change after that, so no later delivery empties a column that earlier ones filled. Columns SHALL
NOT be removed when rows are dropped. A delivery that would take the source over 1,000 columns, 640,000 characters of column names or 8 names
sharing a hash code SHALL be refused with a fixed `422`, storing nothing. Whatever sequence of deliveries and switches is accepted, the source SHALL stay readable by preview
and by a run with no steps.

#### Scenario: A new column and a null first
- **WHEN** `{"a": 1, "d": null}` is followed by `{"a": 2.5, "d": 5, "b": "x"}`
- **THEN** the columns are `a` float, `b` nullable string and `d` nullable integer, and a run reads both rows

#### Scenario: A type that changes
- **WHEN** a column held numbers and a delivery holds text in it
- **THEN** the delivery is accepted, the column is a string column and the earlier rows still run

#### Scenario: A nested object keeps its shape
- **WHEN** single events fill `p.amount`, and then one delivery holds five rows whose `p` objects share no field
- **THEN** `p.amount` still reads every value it had, and the new fields are added as columns beside it

#### Scenario: Too many columns
- **WHEN** a delivery would take the merged list to 1,001 columns
- **THEN** it answers `422` with a fixed message that says what to change, and the source is unchanged

### Requirement: The mode can be switched without losing rows
The owner SHALL be able to switch a webhook source's mode while `webhookSource` is on for them (`403 FEATURE_OFF` otherwise). The switch itself SHALL change no rows,
columns or counts. After a switch to `incremental`, deliveries SHALL add to the rows already stored; after a switch to `replace`, the rows SHALL stay until the next
delivery, which replaces them all, and a row key and the setting that skips repeats are removed. When rows are stored, the page SHALL ask for confirmation first and say what the next delivery will do to them. Any config key other than
the mode, the row key and the skip setting SHALL be refused.

A switch to `incremental` SHALL be refused with `422`, changing nothing, when a column or nested object path it would write back holds U+0000, U+FFFF or an unpaired
surrogate, which could not be stored and read back. The message SHALL say that this is the reason. No accepted delivery stores such a name.

#### Scenario: A stored field name that cannot be stored
- **WHEN** a source in `replace` mode whose stored rows hold a nested object under a field name with U+0000 or an unpaired surrogate is switched to `incremental`
- **THEN** the switch answers `422` with a message saying the name cannot be stored and read back, and the source stays in `replace` mode with no row state written

#### Scenario: Replace to incremental
- **WHEN** a source holding 3 rows, stored before or after this capability existed, is switched to `incremental` and receives 2 rows
- **THEN** a run reads all 5

#### Scenario: Rows stored before the switch stay readable
- **WHEN** a source stores its widest accepted row in `replace` mode, is switched to `incremental` and receives rows that alone would be read as a map at the same path
- **THEN** preview and a run still read every row

#### Scenario: A rename during a switch
- **WHEN** a rename that started before a switch is written after it
- **THEN** the source has the new name and the new mode

#### Scenario: Names too long to add to
- **WHEN** a source whose stored column names are over 640,000 characters is switched to `incremental`
- **THEN** the switch answers `422` with a fixed message, and the source stays in `replace` mode

#### Scenario: Incremental to replace
- **WHEN** a source holding rows of several deliveries is switched to `replace`
- **THEN** the page warned that the next delivery removes them, they still preview and run as before, and the next delivery leaves only its own rows

### Requirement: The form and the page explain the mode
The webhook form SHALL offer both modes with `replace` chosen, and for `incremental` SHALL say the limits, that the oldest rows are dropped past them, and what a delivery
sent twice does (its rows are added twice, unless a row key or the skip setting is used). The source page SHALL show the mode. Preview of a source in `incremental` mode SHALL show its newest rows.

#### Scenario: Looking for a test event
- **WHEN** a source holding 50 rows in `incremental` mode receives one more and is previewed
- **THEN** the preview shows the 10 newest rows, that one last

### Requirement: Stored state belongs to the source
The accumulation state SHALL be readable and writable only by the source's owner under row-level security, and SHALL go with the source when the source or its owner is
deleted. A delivery in progress when the source is deleted SHALL NOT bring any of it back.

#### Scenario: Delete during a delivery
- **WHEN** a source is deleted while a delivery to it waits to be written
- **THEN** the delivery is refused and no row, payload or state of the source remains

### Requirement: Pulled rows use the same store
The rows a SQL source syncs SHALL be held in the store of accumulated rows, under the same limits on rows, bytes and memory, the same merge of columns and the same notice of dropped rows as a webhook source's. When a sync takes rows out and adds others, the source's
column types SHALL be those of the merge, also when no older row is left. A pulled row SHALL start no auto-run by itself.

#### Scenario: Past the row limit
- **WHEN** a sync takes a SQL source past the row limit
- **THEN** the oldest rows are dropped in the same transaction, and the next run says how many
