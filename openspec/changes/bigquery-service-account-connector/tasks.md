## Standing Constraints

- [C101] Billing cap is a fixed 1 GiB: dry-run first, refuse above it, maximumBytesBilled=1073741824, no per-source override.
- [C102] google-auth-library-oauth2-http is a direct build.sbt dependency pinned to the already-resolved version; no new artifact enters the tree (classpath diff is evidence).
- [C103] The service-account key never appears in a response, MCP output, error or log; tests assert on PRIVATE KEY absence.
- [C104] No null-defaulted credential-repository constructor parameter on DataSourceRepository: pass the credential repository into insertWithCredential and build the delete from the public ConnectorCredentialTable, so no construction site can silently skip the key delete.
- [C105] Blocking google-auth calls run inside scala.concurrent.blocking (as SqlConnectorDriver does); there is no named blocking dispatcher.
- [C106] Test RSA keys are generated at runtime; no private-key fixture is committed. Error mapping is tested through setHttpTransportFactory with a stubbed 400 invalid_grant, not only via the accessToken override.

### Backend

## 1. Dependency, migration, model, persistence

- [x] 1.1 Record Compile/dependencyClasspath before, add the pinned direct dependency (1.27.0 unless the diff shows otherwise), record after; commit both lists and the empty-diff proof under the change dir's evidence/
- [x] 1.2 Add V167__add_bigquery_source_type.sql with V106's seven kinds plus bigquery; verify Flyway migrates the lane DB and a dataset row still satisfies it
- [x] 1.3 Add BigQuerySourceConfig, BigQuerySource, ConnectorAuthType.ServiceAccount; verify compile
- [x] 1.4 Payloads (create with write-only serviceAccountKey + HasSecrets; response with clientEmail/hasServiceAccountKey), codec, response, protocol formats; verify the round-trip spec
- [x] 1.5 DataSourceRepository row/domain cases + insertWithCredential (one transaction); verify read-back and that a failed source insert leaves no credential row

## 2. Driver

- [x] 2.1 ServiceAccountKey parse/validate (PKCS#8, token_uri, universe_domain) with input-free errors; verify the key-validation spec
- [x] 2.2 scopedCredentials (builder, pinned token URI, cloud-platform.read-only) + accessToken hook on the blocking dispatcher with curated errors; verify the scope/URI spec
- [x] 2.3 ReadOnlySqlGuard "bigquery" dialect (mysql scanners) + EXPORT; verify the guard spec incl. backtick identifiers
- [x] 2.4 Query mode: dry run (statementType, 1 GiB), real query with maximumBytesBilled, getQueryResults paging with location, 30 s deadline incl. token; verify against the stub built from the discovery excerpt
- [x] 2.5 Table mode: tables.get schema + tabledata.list paging; verify against the stub
- [x] 2.6 Type mapping and InferredSchema from the BigQuery schema; verify the per-type spec
- [x] 2.7 BigQueryConnectorDriver metadata + SPI testConnection/inferSchema/fetch; register in ConnectorRegistry and brand; verify registry specs

## 3. Services, routes, engine, contracts

- [x] 3.1 SourceService.createBigQuery via insertWithCredential + CreateSourceEnvelope; verify create specs
- [x] 3.2 SourceRoutes create + SourcePreviewRoutes /infer and /test dispatch on "bigquery"; verify no fall-through to REST decode
- [x] 3.3 DataSourceWriteOps.delete deletes the credential in its transaction; git grep every other data_sources delete path and cover or justify it; verify the no-orphan spec
- [x] 3.4 Refresh/preview support; explicit config-edit refusal; isLive, rowCap, rootClaim, RemoteKinds cases; verify each
- [x] 3.5 Main construction + engine bigQuery param + threading into PipelineRunService, SourceSampleService, SourceService/SourceRefreshPreviewOps/CreateSourceEnvelope, SourcePreviewRoutes; verify the run and sample specs
- [x] 3.6 data-source.schema.json BigQuerySourceResponse, connector-brand-response.schema.json service_account, brands.json; verify the seam specs that validate against them

### Frontend

## 4. Form and picker

- [x] 4.1 Kind unions, labelForKind, SourceDetailPanel, SourceListTable, service base path, TestConnectionAffordance; verify typecheck
- [x] 4.2 createBigQuerySource service + thunk (split files that would pass 400 lines); verify unit tests
- [x] 4.3 BigQueryForm (project, mode, fields, location, key file/paste) + AddSourceModal mapping; verify component tests
- [x] 4.4 FALLBACK_CONNECTOR_BRANDS + "warehouse" icon; verify connectorBrands and brands tests

### MCP

## 5. helio-mcp

- [x] 5.1 create_bigquery_data_source tool in its own file + API client + EXPECTED_TOOL_NAMES; verify helio-mcp tests

### Docs

## 6. Contracts and docs

- [x] 6.1 helio-api-contract skill bullet, connectors README (kind, auth type, run path, credential prefix, "eight", guard limitation); merge rules from design.md for HEL-504 overlaps; verify against the code

### Tests

## 7. Tests (red first, committed before implementation)

- [x] 7.1 Backend specs: create/validation/redaction, foreign token_uri (no outbound request), guard, layer-2 refusal of a guard-passing divergent query, billing cap, paging/truncation, timeout, types, auth-failure envelope, delete/no-orphan, pipeline run, /sample; red run committed as .txt, then green
- [x] 7.2 Update kind/brand enumeration tests (ConnectorRegistrySpec, ConnectorBrandRegistrySpec, ConnectorRoutesSpec, AddSourceModal.brands.test, connectorBrands.test, server.test.ts)
- [x] 7.3 Frontend jest for BigQueryForm + thunk; helio-mcp tests for the tool
- [x] 7.4 e2e: tile shows the BigQuery form, a malformed key gets the 400 without echo; extend hel2034 TYPES; note HEL-2200 limit in the PR
- [x] 7.5 Mutation checks: remove the statementType check, maximumBytesBilled, the token_uri check, the credential delete; each named spec goes red
