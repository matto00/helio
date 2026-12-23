# HEL-2227 task 1.1: every Sheets derivation and REST config write / client-config read

Re-derived at HEAD 8969f98fe with
`git grep -n -E "normalize|validateRestCreate|RestApiConfigPayload.toDomain\(|SourceConfigValidation.rest\(|testRest|inferRest|dataSourceRepo\.(insert|update)|updateConfigInternal" -- backend/src/main/scala`
(plus `resolveRestSource`, `.configEdit`). Paths under `backend/src/main/scala/com/helio/`.

| Path | Site (file:line) | Derives today? |
| --- | --- | --- |
| The one derivation (`normalizeForConnector`: owner-scoped lookup, googleSheets flag, `GoogleSheetsSourceConfig.normalize`) | `services/sources/SourceService.scala:273-282` (sole caller of `normalize`) | n/a |
| `POST /api/sources`, helio-mcp create tools, inline-root create, proposal apply | `SourceService.validateRestCreate` :130 -> :150; `createRest` :194, `createRestWithConfig` :331 | yes |
| Inline root dry run (patch-set preview) | `SourceService.dryRunRestSchema` :230 -> `validateRestCreate` | yes |
| Proposal apply (`resolveRestSource`) | `services/pipelines/ProposalResolveOps.scala:55,80` -> `createRest` | yes |
| `PATCH /api/data-sources/:id` config edit | `ApiRoutesTree.scala:259` -> `SourceConfigEditService.plan` :52-62, `apply` :93 (`dataSourceRepo.update`) | NO (and no flag check) |
| `POST /api/sources/infer` (connectorId) | `SourcePreviewRoutes.scala:78` -> `SourceInferTestOps.inferRest` :29, `toDomain` :36 | NO |
| `POST /api/sources/test` (connectorId) and the assistant's `test_connection` | `SourcePreviewRoutes.scala:109`, `AssistantToolExecutor.scala:211` -> `SourceInferTestOps.testRest` :64, `toDomain` :71 | NO |
| `POST /api/pipelines/analyze-proposal`, inline connectorId root | `services/pipelines/PipelineProposalAnalyze.scala:321` (`toDomain`) -> `c.inferSchema` | NO. Error channel: the existing whole-response `Left(ServiceError)` that `resolveAllProposalRootSchemas` returns (D4), the same one `toDomain`'s own `BadRequest` uses |
| Connector converted to a Sheets connector | `ConnectorEntityService.update` (:131-132) | its sources keep their stored request (D5, accepted) |
| `RestSourceConnectorMigration` | `services/sources/RestSourceConnectorMigration.scala:143` `updateConfigInternal` | n/a: legacy url -> implicit no-auth connector, never Sheets |
| Rename | `DataSourceService.scala:220` `dataSourceRepo.update` | name only, no config |
| Other `dataSourceRepo.insert` hits | `DataSourceBinaryCreateOps`, `DataSourceCsvTextCreateOps` | CSV/static, not REST |

No path beyond design.md's table was found.

## Test wirings that relied on a null `connectorRepo` (D1 fallout; wiring-only fixes, no assertion change)

Found by `git grep -n -E "new SourceService\(|new SourceConfigEditService\(" -- backend/src/test` and read for `connectorRepo = null`
or no repo, then checked against whether they edit / infer / test / analyze a `connectorId` REST config:

- `services/sources/SourceConfigEditReinferSpec.scala:59` (edit with `connectorRepo = null`, connectorId REST source)
- `services/pipelines/ProposalReadLimitStatusSpec.scala:47` (`sqlSourceService`, analyzes a connectorId root at :81-83)
- `services/sources/SourceConfigEditSpec.scala:32` (SQL only today; wiring given a repo anyway)

FINAL list (the full backend suite was run and read; no other spec needed a repository): exactly the three above, each now passes the
harness's stub connector repository (`PagingRunHarness.stubConnectorRepo`, a new protected field exposing the repo `sourceService` already
used). Wiring only; no assertion changed. The frontend equivalent: `EditSourceSettings.test.tsx` renders with the connector list loaded
(its two connector-label tests start `idle`), and its two mocked connectors gained a `config`; `renderWithStore` learned a `connectors`
preload. Production behaviour note found while doing this: `ConnectorRepository.findByIdOwned` throws on a non-UUID id, so
`SheetsRequestDerivation.lookup` treats a non-UUID `connectorId` as "no connector" (nothing derived) instead of throwing; the read that
follows reports the missing connector as it always did.
