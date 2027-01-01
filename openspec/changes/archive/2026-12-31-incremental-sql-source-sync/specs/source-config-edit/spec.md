## ADDED Requirements

### Requirement: A SQL source's sync settings are edited with an explicit choice about stored rows
For a `sql` source `syncMode` and `cursorColumn` SHALL also be editable, validated as on create. A PATCH SHALL take a top-level `clearStoredRows`, absent meaning false, only for a `sql` source. Without it no edit SHALL remove a stored row, except leftovers that a switch to `incremental` finds from an older version. With it but without a change of query, column or mode an edit SHALL be refused with `400`. An edit of the cursor
column, or back to `replace`, of a source that holds rows SHALL answer `409` with their number unless `clearStoredRows` is true. An edit of the query SHALL keep the rows and the last value unless it is true; keeping them SHALL be refused with `400` when the new query does not
have the cursor column with the same kind of type. Settings, clearing and a new name SHALL be written in one transaction. An edit that read the source earlier SHALL NOT put an old mode, column or query back. The rule that an access token cannot weaken TLS SHALL hold for these edits as for any other, judged on the source as read before any connection is made, and again on the stored one when writing. The edit form SHALL ask before rows are removed and show how many.

#### Scenario: A new query, rows kept
- **WHEN** the owner of an incremental source holding 5 rows adds a column to its query and keeps the rows
- **THEN** the 5 rows and the last value stay, the source lists its old columns and the new one, and the next run adds rows that have the new column

#### Scenario: Another column without confirmation
- **WHEN** a PATCH changes `cursorColumn` of a source holding 5 rows without `clearStoredRows`
- **THEN** it answers `409` naming 5 rows and changes nothing

#### Scenario: Back to all rows
- **WHEN** the owner confirms the switch back to `replace`
- **THEN** the stored rows and the last value are gone and each run reads the whole query

#### Scenario: A token and TLS
- **WHEN** an access token patches a `verify` source that keeps its password with `tlsMode: "insecure"` and a new `query`, `cursorColumn` or `syncMode`
- **THEN** it answers `403`, stores nothing and opens no connection to the database

#### Scenario: Two edits at once
- **WHEN** a row-cap edit that read the source before a switch to `incremental` is written after it
- **THEN** the source has the new row cap and stays `incremental`
