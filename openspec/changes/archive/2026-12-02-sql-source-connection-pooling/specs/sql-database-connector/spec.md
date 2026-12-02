## MODIFIED Requirements

### Requirement: Preview a SQL data source
The backend SHALL expose `GET /api/sources/:id/preview` which looks up the `DataSource`, obtains a
JDBC connection as the `sql-connection-pooling` capability specifies (a pooled connection for a saved
`postgresql` source, otherwise one opened and closed for this read), executes the stored query, and
returns at most 10 rows as a JSON array under `{"rows": [...]}`. No records are created or modified.
The JDBC statement SHALL use `setMaxRows(10)`.

#### Scenario: Preview returns up to 10 rows
- **WHEN** `GET /api/sources/:id/preview` is called for a SQL source whose query returns more than 10 rows
- **THEN** the response is 200 with a `rows` array containing exactly 10 elements

#### Scenario: Preview on non-existent source returns 404
- **WHEN** `GET /api/sources/:id/preview` is called with an unknown id
- **THEN** the response is 404

#### Scenario: Connection failure on preview returns 502
- **WHEN** `GET /api/sources/:id/preview` is called but the database is unreachable
- **THEN** the response is 502 with a descriptive error

### Requirement: Refresh a SQL data source
The backend SHALL expose `POST /api/sources/:id/refresh` which obtains a JDBC connection as the
`sql-connection-pooling` capability specifies (a pooled connection for a saved `postgresql` source,
otherwise one opened and closed for this read), re-executes the query, re-infers schema, and updates
the source's inferred schema fields (incrementing version). If no inferred schema exists yet, a new
one SHALL be created.

#### Scenario: Successful refresh updates DataType
- **WHEN** `POST /api/sources/:id/refresh` is called for an existing SQL source
- **THEN** the response is 200 with the updated inferred schema; version is incremented by 1

#### Scenario: Refresh on non-existent source returns 404
- **WHEN** `POST /api/sources/:id/refresh` is called with an unknown id
- **THEN** the response is 404

#### Scenario: Connection failure on refresh returns 502
- **WHEN** `POST /api/sources/:id/refresh` is called but the database is unreachable
- **THEN** the response is 502; the existing inferred schema is unchanged

## ADDED Requirements

### Requirement: SQL Database tab shows least-privilege role guidance
The **SQL Database** tab of `AddSourceModal` SHALL show help text telling the user to connect with a dedicated read-only database role: SELECT-only grants, not a superuser, and without file-writing or server-program privileges. The help text SHALL name the repository role guide (`docs/sql-source-roles.md`) that lists the per-dialect privileges to withhold.

#### Scenario: Role guidance is visible on the SQL tab
- **WHEN** the SQL Database tab is displayed
- **THEN** help text recommending a dedicated read-only, SELECT-only role is visible near the user and password fields
