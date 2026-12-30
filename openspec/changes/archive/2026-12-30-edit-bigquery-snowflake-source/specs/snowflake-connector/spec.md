## MODIFIED Requirements

### Requirement: Create a Snowflake source
`POST /api/sources` with `type: "snowflake"` SHALL accept a config with `account`, `user`, `warehouse`, `role`, `query` and a
write-only `privateKey` (all required), and optional `database`, `schema` and `rowCap` (1..25000). Every field SHALL be checked
before anything is stored or sent. On success the source and its encrypted key SHALL be stored in one transaction and the
response SHALL be `201` with the source and the create fetch-error envelope. The column types SHALL come from the result
metadata Snowflake reports. Afterwards only `query`, `database`, `schema`
and `rowCap` SHALL be editable (see `source-config-edit`).

#### Scenario: A valid create infers a typed schema
- **WHEN** a user creates a `snowflake` source and Snowflake reports columns `ID fixed(38,0) not null` and `NAME text`
- **THEN** the response is `201` with no `fetchError`, the schema has `ID` as `integer` not nullable and `NAME` as `string`
  nullable, and a preview returns the rows

#### Scenario: A missing field is refused
- **WHEN** a create leaves out the warehouse, the role, the user, the query or the key
- **THEN** the response is `400` naming the field, and nothing is stored

#### Scenario: Another account needs a new source and its key
- **WHEN** a config edit of a `snowflake` source names the account, user, role, warehouse or key
- **THEN** the response is `400` telling the user to create a new source, and the stored config and key are unchanged
