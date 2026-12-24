## ADDED Requirements

### Requirement: The bigquerySource flag gates every entry point
A `bigquerySource` feature flag SHALL exist, off for every tier by default. While it is off for a caller: the `bigquery`
brand SHALL be absent from that caller's brand list and from the tile picker, including before the brand list loads;
create, infer and test SHALL answer `403` with code `FEATURE_OFF` before any key is parsed or stored; config edit SHALL
answer `403 FEATURE_OFF`. While it is off for a source's owner, every read of that source (preview, refresh, sample, and
manual, scheduled and automatic runs, in query and table mode) SHALL be refused with a curated message before the key is
decrypted and before any token or BigQuery request. The source, its stored rows and the Outputs built on it SHALL be kept.
Rename and delete SHALL stay allowed. A read whose owner's tier cannot be determined SHALL be refused. Because the key
cannot be stored without connector-secret encryption, the flag SHALL resolve off for every tier, with one warning naming
the missing setting names (never values), while `CONNECTOR_MASTER_KEY` or `CONNECTOR_MASTER_KEY_ID` is unset, even if
configured or overridden on.

#### Scenario: Default
- **WHEN** the backend starts with no `HELIO_FEATURE_FLAGS`
- **THEN** `bigquerySource` resolves off for free, beta and owner

#### Scenario: Flag on without secret storage is off
- **WHEN** `bigquerySource` is turned on for a tier but `CONNECTOR_MASTER_KEY` is unset
- **THEN** the flag resolves off for every tier and the startup log names the missing setting

#### Scenario: Flag off refuses create, infer and test
- **WHEN** a caller whose tier has `bigquerySource` off posts a `bigquery` source to create, infer or test, even with an
  unparseable key
- **THEN** the response is `403 FEATURE_OFF`, nothing is stored and no request leaves the server

#### Scenario: Flag off refuses a config edit
- **WHEN** a caller with `bigquerySource` off patches the config of their BigQuery source
- **THEN** the response is `403 FEATURE_OFF`

#### Scenario: Flag off refuses the reads of an existing source
- **WHEN** a stored `bigquery` source whose owner has `bigquerySource` off is previewed, refreshed or sampled
- **THEN** the response is `422` and its message contains "Google BigQuery is turned off for this account. The source and its data are kept.",
  the key is not decrypted and no request leaves the server

#### Scenario: A scheduled run while off keeps the stored result
- **WHEN** a scheduled run reads a `bigquery` source whose owner has `bigquerySource` off
- **THEN** the run fails with the turned-off message and the rows stored by the last good run are unchanged

#### Scenario: Rename and delete while off
- **WHEN** the owner of a stored `bigquery` source renames it and then deletes it with `bigquerySource` off
- **THEN** both succeed, and the source's encrypted key is deleted with it

#### Scenario: An agent creates a BigQuery source while off
- **WHEN** an agent calls `create_bigquery_data_source` for a user with `bigquerySource` off
- **THEN** the tool result is an error carrying the backend's refusal message and no source is created
