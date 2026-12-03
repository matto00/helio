## Context

See proposal.md (Why). Ground truth on main a6aaa3a54 (B = `backend/src/main/scala/com/helio`):

- `PATCH /api/data-sources/:id` (B/api/routes/sources/DataSourceRoutes.scala:151) -> `DataSourceService.update` (:599):
  `validateUpdate`, `findByIdOwned` (owner-only; stranger, grantee, unknown id all `NotFound`), copy `name`,
  `dataSourceRepo.update` (re-encodes and writes `config`), audit `data_source.update`.
- `RestApiConfig` (B/domain/model/SourceConfigs.scala:34) has no URL; host and auth live on the Connector.
  `SqlSourceConfig` = `dialect, host, port, database, user, password, query, rowCap`; password stored plaintext in
  config, masked `***` on read. `fromDomain` of both payloads maps every field.
- Create validation: `RestApiConfigPayload.toDomain` (SourceConfigPayloads.scala:162), `rejectBodyOnSafeMethod`,
  `checkConnectorKind/Pending` (via `SourceService.validateRestCreate` :118); `toDomainChecked`, `ReadOnlySqlGuard`,
  `validateConfigShape`, `checkConfigEgress` (via `validateSqlCreate` :83). Both validators take request types.
- `CreateSourceEnvelope.build(..., overrides)` infers live; `Left` -> `fetchError`, no schema write.
- Refinements decode a dataSource patch with `convertTo[UpdateDataSourceRequest]` (PatchSetProtocol.scala:199,
  `jsonFormat1`), which silently ignores unknown keys today.
- HEL-1901 `paging_warning`/`paging_observed_at` per REST source (DataSourceRepository.scala:108-125), shown in
  SourceDetailPanel.tsx:236; its advice is "set pageSize" / "check the next-page path".
- Frontend: `useRestSourceForm.buildRestSourceConfig` (:161-186) is lossy (trims, keeps only detected `parameters`,
  collapses duplicate headers) and has no `rowCap`, `maxResponseBytes`, `rateLimit`; `SqlTab` has no rowCap.
- No `CreateSourceResponse` schema exists in `schemas/`.

## Decisions

**D1. Route-only request type; refinements refuse config.** New `B/api/protocols/sources/SourceConfigEditProtocol.scala`:
`PatchDataSourceRequest(name: Option[String], config: Option[JsObject])`. `UpdateDataSourceRequest` is unchanged.
PatchSetProtocol's dataSource-update decode refuses any patch key other than `name` with its existing
`curatedDecodeError` (red first: today the key is silently dropped). Consequence: an assistant/model patch-set that
adds any extra dataSource key is now refused as a whole instead of silently trimmed; stored patch-sets were written
name-only, and undo/rollback build name-only requests, so none stops decoding. The wording at
`schemas/patch-sets/patch-set.schema.json:29` ("the same type the matching PATCH endpoint already decodes") is updated.

**D2. Merge on the stored domain config, validate with create's rules.** New `B/services/sources/
SourceConfigEditService.scala`:
1. `findByIdOwned`; `None` -> the rename path's `NotFound` (identical body).
2. `config` only on `rest_api`/`sql`, else `400`. `config: {}` -> `400` "config must name at least one field".
3. Allowlist per C1. Create-only keys (`connectorId`, `url`, `auth`, `dialect`, `host`, `port`, `database`, `user`,
   `password`) -> `400` "<key> cannot be changed after the source is created"; others -> `400` "unknown config field <key>".
4. Overlay the patch on `fromDomain(stored)` (never the redacted response form); `null` removes an optional key; `null`
   on `endpoint`, `method`, `query` -> `400` naming the field.
5. Decode the merged object to the payload type; a `DeserializationException` maps to `400` naming the offending key
   (e.g. `headers: 5` -> "headers must be an object of strings"), never a `500`.
6. Validate with the create rules via a NEW shared helper `B/services/sources/SourceConfigValidation.scala` that both
   `validateRestCreate`/`validateSqlCreate` and the edit call (the rule bodies move there; SourceService net <= 0).
7. `name`, when present, goes through `DataSourceService.validateUpdate`; name and config are written in ONE
   `dataSourceRepo.update`. Audit `data_source.update` with changed key names only.
Because the merge starts from the stored value, unnamed keys are kept, a source without `pagination` stays without it,
and the password never comes from the client. A stored limit over a lowered ceiling fails step 6 on any config edit
(`400` naming it); a patch that also sets a valid value passes; a rename never touches config.

**D3. Re-infer on a shaping change; types are re-detected.** Shaping keys: REST `endpoint, method, queryParams,
headers, body, bodyContentType, rootSelector, parameters`; SQL `query`. If any shaping value differs from stored, call
`CreateSourceEnvelope.build` with the new config and NO overrides: every column type is re-detected from the new data,
and a type the user picked at create is deliberately not carried forward. Reason: source display names are never
stored (`toSchemaFields` keeps name/type/nullable; reads set `displayName = name`), and a stored type cannot be told
apart from an inferred one, so carrying stored types forward would also freeze types the new endpoint genuinely
changed. The user learns it from the save confirm, which is shown for EVERY shaping save (N >= 0): "Changing this
re-reads the source and re-detects its column types" plus, when N > 0, the count of pipelines that read it. Drift is
reported by analyze. A `Left` or a thrown exception during inference becomes `fetchError` (the edit is already saved;
the previous schema is kept). Tuning-only edits never fetch.

**D4. Response.** No `config` -> `DataSourceResponse` as today. With `config` -> `CreateSourceResponse {source,
inferredSchema?, fetchError?, rowCapNotice?}`; both `inferredSchema` and `fetchError` absent when nothing re-inferred.

**D5. Paging warning.** A config edit that changes `pagination` or `rowCap` clears the source's `paging_warning` and
sets `paging_observed_at` to the edit instant, so an observation whose read FINISHED before the edit (its
`observedAt`, InProcessPipelineEngine.scala:824, is the read's completion time) cannot bring it back even if it is
written after the edit. Known limitation, stated in the PR: a read still in flight across the edit finishes after it
and may restore a stale warning until the next run; changing what `observedAt` measures is out of scope. Done by calling the EXISTING
`dataSourceRepo.applyPagingObservationsInternal(Seq(PagingObservation(id, name, stop = None, observedAt = editInstant)))`
(PagingSink.scala:9), which writes `paging_warning = NULL, paging_observed_at = editInstant` under the same newer-than
guard; no new persistence code, DataSourceRepository.scala (1418) does not grow. The config write and this clear are
two writes, not one transaction; a failure between them only leaves a stale warning until the next run (stated in the
PR with "last writer wins").

**D6. Secrets (C6).** SQL password not editable; REST config has no secret fields, so read-back equals stored. The
client sends only user-changed keys (D8). Logs and audit carry key names only. Tests: SQL edit response shows `***`,
stored password unchanged.

**D7. Access.** Owner-only via `findByIdOwned`; editor/viewer grantee, stranger, unknown id get the same `404` body.

**D8. UI with per-control dirty tracking.** A NEW edit form (`EditSourceSettings*`) opened from SourceDetailPanel for
owned REST/SQL sources. It does NOT use `buildRestSourceConfig`. Each control is initialised from the listed config and
marks itself dirty on user input; the patch contains exactly the dirty keys, each serialised by that control
(a cleared optional control sends `null`). Untouched save -> no request, no confirm. Before sending any dirty shaping key a
confirm is shown (D3 text; it names N when the existing references data shows N > 0 pipelines). `fetchError` and `400` messages are
shown inline. Pagination prefill needs the inverse of `buildRestPagination`: a NEW `parseRestPagination(body) ->
RestPaginationFormState` (round-trip tested for all five styles incl. `maxRequests`: untouched is not sent, touched
yields an equal body). Surface table:

| Field | API | UI (edit form) | helio-mcp |
| --- | --- | --- | --- |
| REST endpoint, method, queryParams, headers, body, bodyContentType, rootSelector, parameters | yes | yes (reused field components: KeyValueListField, TemplateParametersField, etc.) | yes |
| REST pagination | yes | yes (`RestPaginationField`) | yes |
| REST rowCap, maxResponseBytes, rateLimit (4 sub-fields) | yes | yes, NEW `RestReadLimitsField` | yes |
| SQL query, rowCap | yes | yes (query textarea + NEW row-cap input) | yes |
| connectorId, SQL connection fields | 400 | shown read-only | not accepted |

The create form is unchanged.

**D9. helio-mcp.** `update_data_source`: optional `name`, optional `config` (keys per the table, bounds from
`tools/restDataSourceSchema.ts`), one of them required. Returns the data source for a name-only call and the create
envelope with `config`; typed in `helioApi`.

**D10. Contract and seam.** New `schemas/sources/patch-data-source-request.schema.json` and
`schemas/sources/create-source-response.schema.json` (bound by `check-schema-drift`). The backend spec writes
`shared-test-fixtures/source-config-edit/{request-*,response-*}.json` from real accepted requests and real responses.
The frontend and MCP seam tests assert their built PATCH body deep-equals the fixture request and that their response
parser accepts the fixture response.

## File-length plan (net delta; over-limit files zero growth or split)

| File | Lines | Plan |
| --- | --- | --- |
| ApiRoutes.scala | 1198 | 0 net: the existing line `new DataSourceRoutes(dataSourceService, authenticatedUser, Some(csvUploadGate))` (:1055) is edited in place to pass `sourceService.configEdit` as a 4th argument; no other line changes |
| SourceService.scala | 511 | exposes `lazy val configEdit = new SourceConfigEditService(...)` from the deps it already holds (dataSourceRepo, connector, auditService, connectorRepo, sqlResolveHost, sqlIsBlocked); rule bodies move to `SourceConfigValidation.scala`; net <= 0 |
| DataSourceRoutes.scala | 394 | new constructor param; its own PATCH handler delegates to NEW `SourceConfigEditRoutes.patch(...)` (so the existing route cannot shadow config); stays <= 400 |
| DataSourceService.scala 1531, DataSourceProtocol.scala 653, DataSourceRepository.scala 1418 | | 0 net |
| PatchSetProtocol.scala | 245 | small growth, < 400 |
| frontend types/dataSource.ts | 377 | new types in a NEW file |
| SourceDetailPanel.tsx | 346 | button + mount only, <= 400 |
| dataSourceService.ts | 480 | 0 net; new client in a NEW file |
| useRestSourceForm.ts 220, SqlTab.tsx 244 | | edit form uses its own state; no change required |
| helio-mcp writeEdits.ts 266, helioApi/sources.ts 310 | | < 400 |

Every new file stays under ~400 lines.

## Risks / Trade-offs

- [Two edits at once] -> last writer wins; stated in the PR.
- [A shaping edit breaks a step] -> C3 confirm; analyze drift; nothing auto-runs.
- [Saving a config that cannot fetch] -> as create; `fetchError` visible; editable again.

## Migration Plan

None: `data_sources.config` already holds every editable key. Rollback is a revert.

## Planner Notes

- "URL" in the ticket is the connector's base URL. `RestRequestComposer.joinUrl` always places a `/` between base and
  endpoint and `RestRequestIssuer` guards every request, so `@evil.example/x` or `//evil.example/x` stays on the
  connector host; a test pins it.
- Self-approved: D1 refusal mechanism, D3 re-detect every type (create-time type picks not carried forward), D1/D8 wiring via `sourceService.configEdit`, D4 response, D5 clear on
  pagination/rowCap change, D8 rateLimit control in the edit form.
