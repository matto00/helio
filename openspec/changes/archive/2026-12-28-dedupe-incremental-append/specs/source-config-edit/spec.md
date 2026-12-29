## MODIFIED Requirements

### Requirement: A config edit is validated exactly like create

The merged config (stored values overlaid with the patch) SHALL be validated by the same rules source create applies,
including pagination, rate-limit, row-cap and body-limit ranges, the body-on-GET rule and, for SQL, the read-only query
guard. A failure SHALL be a `400` whose message names the field, SHALL write nothing, and SHALL NOT clamp any value.
A key that exists but is fixed after create (`connectorId`, `url`, `auth`, `dialect`, `host`, `port`, `database`, `user`,
`password`) SHALL be a `400` naming it; any other unknown key SHALL be a `400` naming it. `config` on a source type other
than `rest_api`, `sql` or `webhook` SHALL be a `400`. On a `webhook` source the accepted `config` keys are
`syncMode`, `rowKey` (`null` removes it) and `skipRepeatedDeliveries` (see `incremental-source-sync` and `incremental-append-dedupe`): a `config` with none of them is a `400`; one with any is a
`403 FEATURE_OFF` while `webhookSource` is off for the caller; otherwise any other key beside them, or an invalid value, is a `400`. `null` on `endpoint`, `method` or `query` SHALL be a `400` naming the field.
For a source on a Google Sheets connector the merged `parameters` SHALL also be validated as create validates them
(only when the patch names `parameters` or a derived field), and the googleSheets flag SHALL be checked after the rules above and before that parameter validation: while it
is off for the caller every config edit of such a source that passes the rules above is a `403 FEATURE_OFF` that writes
nothing and derives nothing.

#### Scenario: Out-of-range row cap is refused

- **WHEN** the owner patches a REST source with `config: {rowCap: 25001}`
- **THEN** the response is `400` naming `rowCap` and its range, and the stored config is unchanged

#### Scenario: Wrong type is refused

- **WHEN** the owner patches a REST source with `config: {maxResponseBytes: "big"}`
- **THEN** the response is `400` naming `maxResponseBytes`

#### Scenario: A create-only field is refused

- **WHEN** the owner patches a REST source with `config: {connectorId: "other"}`, or a SQL source with
  `config: {host: "db.example"}`
- **THEN** the response is `400` naming that field as not changeable after create, and nothing is written

#### Scenario: A write query is refused

- **WHEN** the owner patches a SQL source with `config: {query: "DELETE FROM t"}`
- **THEN** the response is `400` with the same message create gives, and the stored query is unchanged

#### Scenario: A wrongly typed structured field is a 400, not a 500

- **WHEN** the owner patches a REST source with `config: {headers: 5}`
- **THEN** the response is `400` naming `headers`, and nothing is written

#### Scenario: An empty config is refused

- **WHEN** the owner patches a REST source with `config: {}`
- **THEN** the response is `400`, and nothing is written

#### Scenario: A webhook source's sync mode is editable and nothing else is


- **WHEN** the owner, with `webhookSource` on, patches a webhook source with `config: {syncMode: "incremental"}`, then with
  `config: {rowKey: {columns: ["id"], keep: "last"}}`, then with `config: {rootSelector: "a"}`
- **THEN** the first two are `200` and stored, the mode kept by the second, and the third is `400` and writes nothing

#### Scenario: A stored limit over a lowered ceiling blocks a config edit but not a rename

- **WHEN** a source's stored `rowCap` is above the current ceiling and the owner patches `config: {endpoint: "/v2"}`
- **THEN** the response is `400` naming `rowCap`; a PATCH with only `name` on the same source still succeeds
