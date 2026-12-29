## MODIFIED Requirements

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
