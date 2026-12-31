## ADDED Requirements

### Requirement: Found columns are stored only while the settings they were read with are in force

A read of a source's columns (a refresh, the read of a config edit, or a create's first read) SHALL be stored only if no setting that shapes the
columns has changed since the read began. The comparison SHALL be made in the database transaction that stores the columns, on the locked source
row, so it holds when the read and the edit run on different backend instances. When such a setting has changed, nothing SHALL be written and the
stored columns SHALL stay as they are.

Settings that do not shape the columns SHALL be: `pagination`, `rateLimit`, `rowCap` and `maxResponseBytes` of a `rest_api` source, `rowCap` and
`tlsMode` of a `sql` source, and `rowCap` of a `bigquery` or `snowflake` source. A change of only these, or of the name, SHALL NOT refuse a read.
For a `rest_api` or `sql` source, a config edit SHALL read again exactly when it changes a setting that shapes the columns.

A refused refresh SHALL answer `409` with "This source changed while it was being read; try again" and SHALL write no audit event. A refused read
of an edit or a create SHALL answer `200` with that text in `fetchError`, no `inferredSchema`, and the source's settings as they are now.

#### Scenario: A refresh ends after an edit made on another instance

- **WHEN** a refresh is reading a source, another backend instance saves an edit of its endpoint and stores the new columns, and the refresh then
  ends
- **THEN** the new columns stay, and the refresh answers `409` with "This source changed while it was being read; try again"

#### Scenario: A refresh ends while the edit is being saved

- **WHEN** a refresh stores its columns while an edit of the query is written but not yet committed
- **THEN** the refresh waits for the edit and then stores nothing

#### Scenario: Two edits overlap

- **WHEN** a first edit's read ends after a second edit has saved other settings and stored their columns
- **THEN** the second edit's columns stay, and the first edit answers `200` with the text in `fetchError` and the second edit's settings and columns

#### Scenario: A row-cap edit or a rename during a read

- **WHEN** a REST source's endpoint is edited, and its row cap or its name is changed while the edit's read still runs
- **THEN** the columns that read found are stored

#### Scenario: An edit and an edit back

- **WHEN** a source is edited and edited back to the settings a running refresh began with
- **THEN** the refresh's columns are stored
