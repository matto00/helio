## MODIFIED Requirements

### Requirement: Create a BigQuery source
`POST /api/sources` with `type: "bigquery"` SHALL accept a config with `projectId` (required), exactly one of
`query` (query mode) or `dataset` + `table` (table mode), optional `location`, optional `rowCap` (1..25000), and a
write-only `serviceAccountKey` (the service-account JSON key file content, required on create). The key SHALL be
validated before anything is stored: it SHALL parse as JSON with `type` equal to `service_account`, a non-empty
`client_email`, a `private_key` that parses as a PKCS#8 RSA key, a `token_uri` that is absent or exactly
`https://oauth2.googleapis.com/token`, and a `universe_domain` that is absent or `googleapis.com`. On success the source and its encrypted key SHALL be stored together,
and the response SHALL be `201` with the source and the create fetch-error envelope (`fetchError` set when the first
read failed, absent when it succeeded). `DataSourceKind.parseKind("bigquery")` SHALL round-trip.

#### Scenario: Valid query-mode create reads rows and a typed schema
- **WHEN** a user creates a `bigquery` source with a valid key and `query: "SELECT name, n FROM ds.t"`, and BigQuery
  answers with a schema `name STRING NULLABLE, n INT64 REQUIRED` and two rows
- **THEN** the response is `201` with no `fetchError`, the source's schema has `name` as `string` nullable and `n` as
  `integer` not nullable, and a preview returns the two rows

#### Scenario: Both or neither read modes are rejected
- **WHEN** a create sends both `query` and `table`, or neither
- **THEN** the response is `400` naming the rule, and nothing is stored

#### Scenario: A malformed key is rejected without echoing it
- **WHEN** a create sends a `serviceAccountKey` that is not a service-account JSON key
- **THEN** the response is `400` whose body does not contain any part of the submitted key, and nothing is stored

#### Scenario: A key naming a foreign token endpoint is rejected with no outbound request
- **WHEN** a create sends an otherwise valid key whose `token_uri` is `http://169.254.169.254/token`
- **THEN** the response is `400`, nothing is stored, and no request reaches that host or any token endpoint

#### Scenario: A sample over a BigQuery source returns its rows
- **WHEN** `GET /api/data-sources/:id/sample?load=true` is called for a `bigquery` source and BigQuery answers with rows
- **THEN** the sample returns those rows, not an "Unsupported source type" error
