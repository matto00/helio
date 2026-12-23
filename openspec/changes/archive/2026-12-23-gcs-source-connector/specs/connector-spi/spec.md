## MODIFIED Requirements

### Requirement: ConnectorDriver capability metadata
Every `ConnectorDriver[Config]` implementation SHALL expose a `metadata: ConnectorMetadata` value with
fields `kind: String`, `displayName: String`, `supportsIncremental: Boolean`, `authKind: String`,
`transport` (one of `http`, `sql`, `file`, `manual`, `object_storage`), and
`requiredFields: Vector[ConnectorFieldDescriptor]` (each descriptor carrying `name: String`,
`label: String`, `secret: Boolean`, describing a required config field with no value), describing
static capabilities of the connector (not a specific config instance).

#### Scenario: SqlConnector exposes metadata
- **WHEN** `SqlConnectorDriver.metadata` is read
- **THEN** it returns a `ConnectorMetadata` with `kind == "sql"`, `supportsIncremental == false`, transport `sql`, and
  `requiredFields` containing an entry named `password` with `secret == true`

#### Scenario: RestApiConnector exposes metadata
- **WHEN** `RestApiConnectorDriver.metadata` (the companion object's dependency-free `val`) or a
  `RestApiConnectorDriver` instance's `metadata` member (which delegates to it) is read
- **THEN** it returns a `ConnectorMetadata` with `kind == "rest_api"`, `supportsIncremental == false`, transport
  `http`, and `requiredFields` containing an entry named `url` with `secret == false`

#### Scenario: GcsConnector exposes metadata
- **WHEN** `GcsConnectorDriver.metadata` is read
- **THEN** it returns a `ConnectorMetadata` with `kind == "gcs"`, `supportsIncremental == false`, transport
  `object_storage`, `authKind == "service_account"`, and `requiredFields` containing `serviceAccountKey` with
  `secret == true`
