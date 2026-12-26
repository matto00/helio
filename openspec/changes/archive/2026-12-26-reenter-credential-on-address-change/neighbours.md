## Neighbours (design D7)

Other places where an address and a stored credential meet. Paths are under `backend/src/main/scala/com/helio/`; specs are
under `backend/src/test/scala/com/helio/`.

| Path | Result | Confirmed by |
| --- | --- | --- |
| SQL source: host, port, user, password | Not editable after create. No change | `services/sources/SourceConfigEditService.scala` `CreateOnly` |
| SQL source: `tlsMode` | Editable with the password kept. No change: host and port stay the ones the password was entered for, both modes still encrypt when the server offers it, and the setting is an explicit documented choice | `SourceConfigEditService.SqlEditable`; `domain/connectors/SqlTls.scala` `properties`; `SqlTlsSpec` |
| S3, GCS, BigQuery source config | Not editable: create a new source. No change | `SourceConfigEditService.patch` refuses each of the three |
| REST source pointing at another Connector or URL | `connectorId` and `url` are create-only. No change | `SourceConfigEditService.CreateOnly` |
| REST source endpoint that names another host | `joinUrl` keeps the Connector's authority. No change | `domain/connectors/RestRequestComposer.joinUrl`; `RestRequestComposerJoinUrlAuthoritySpec` |
| Redirects | Never followed; a 3xx is an error. No change | `RestRequestIssuer` (2xx range check), `GuardedObjectFetch`; `RestConnectorEgressGuardSpec` |
| Next-page links | A page on another origin is refused before the request. No change | `domain/connectors/RestPagedFetch.scala` `sameOrigin`; `RestApiConnectorDriverPaginationSpec` |
| Default headers | Declared not secret, shown in the form and returned by `GET`; credential header names are refused. They follow the Connector. No change | `domain/connectors/ConnectorHeaders.scala` `Reserved` |
| Pending Connector and its completion link | Origin fixed while pending, and the completion page names it (lookup `destination`) | `ConnectorOriginRoutesSpec`, `ConnectorAddressRealReadSpec`, `ConnectorCompletionLookupApiSpec`, `ConnectorCompletionPage.test.tsx` |
| Patch sets, proposals | They create sources and Connectors, they never edit a Connector | No call to a Connector update or rotation outside `ConnectorEntityRoutes` / `ConnectorEntityService` |
| Dashboard import, pipeline duplicate | They carry no Connector and no credential | No `baseUrl` or Connector write in `services/dashboards`, `services/pipelines` |
| Google Sheets sign-in | Base URL pinned to one address, on save and on each read | `GoogleSheetsConnectorRules.validate`; `domain/connectors/GoogleSheetsRequestGuard.scala` |
| Source migration to Connectors | Address and credential come from the same source | `services/sources/RestSourceConnectorMigration.scala` |
| helio-mcp | No tool edits a Connector (only `GET` and `POST`) | `helio-mcp/src/helioApi.ts` |

Writers of an existing Connector row after this change: `ConnectorAddressWrites.patch` and `.rotate` (both decide on the locked
row), and `ConnectorRepository.repointPendingCredential` (binds the first credential of a pending Connector, whose origin cannot
change). The unlocked `ConnectorRepository.update` is removed.
