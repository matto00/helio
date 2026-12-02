## MODIFIED Requirements

### Requirement: Connection-test endpoint dispatches to the SPI's `testConnection`
`POST /api/sources/test` SHALL accept the same discriminated `type` + `config` JSON payload shape as
`POST /api/sources`/`POST /api/sources/infer`, dispatch to `SqlConnectorDriver.testConnection` for
`type = "sql"` and `RestApiConnectorDriver.testConnection` for `type = "rest_api"`, and respond
`200 OK` with `{ "ok": true }` when the connector reports success or `{ "ok": false, "error": "<message>"
}` when it reports failure. The endpoint SHALL NOT call `fetch`, `execute`, or otherwise run the
connector's query/request beyond what `ConnectorDriver.testConnection` itself performs. For `type = "sql"`,
`testConnection` SHALL run the shared read-only guard on the configured query and a `SELECT 1` probe, never the
configured query.

#### Scenario: SQL connection test succeeds
- **WHEN** a client posts `{ "type": "sql", "config": { ...valid connection details... } }` to
  `/api/sources/test`
- **THEN** the response is `200 OK` with body `{ "ok": true }`, a `SELECT 1` probe ran on the connection, and no
  query from `config.query` was executed against the database

#### Scenario: SQL connection test fails
- **WHEN** a client posts `{ "type": "sql", "config": { ...unreachable host or bad credentials... } }`
  to `/api/sources/test`
- **THEN** the response is `200 OK` with body `{ "ok": false, "error": "SQL connection failed" }` — the
  curated category message, not the raw JDBC/driver exception text

#### Scenario: REST connection test succeeds
- **WHEN** a client posts `{ "type": "rest_api", "config": { "url": "https://api.example.com/health",
  ... } }` to `/api/sources/test` and the target responds with any 2xx status
- **THEN** the response is `200 OK` with body `{ "ok": true }` regardless of whether the response body
  is valid JSON

#### Scenario: REST connection test fails on non-2xx status
- **WHEN** a client posts a REST config whose target responds with a non-2xx status
- **THEN** the response is `200 OK` with body `{ "ok": false, "error": "<curated message>" }`
