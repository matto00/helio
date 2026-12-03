## Standing Constraints

- [C1] Editable: REST pagination, rateLimit, rowCap, maxResponseBytes, endpoint, method, queryParams, headers, body, bodyContentType, rootSelector, parameters; SQL rowCap, query. connectorId and SQL connection fields are create-only (400 naming the field).
- [C2] Re-infer only on a data-shaping change; on fetch failure save the edit, keep the old schema, return fetchError (as create). Tuning-only edits never fetch.
- [C3] Edits are allowed while pipelines read the source; next run uses the new config; UI confirms with the pipeline count before a shaping save; drift via analyze; nothing auto-runs.
- [C4] PATCH /api/data-sources/:id optional config merge-patch: absent key unchanged, null resets a tuning field; create validators reused (400 naming the field, never clamped); owner-only with one 404 for stranger, grantee and unknown id; refinement patch-sets stay name-only.
- [C5] helio-mcp update_data_source gains the same editable fields and bounds; no MCP deploy.
- [C6] No masked or redacted value read back from the API can overwrite a stored secret; no secret in a response or log beyond what create returns.

## 1. Tests: red first (C12; commit the red run as .txt in the change dir before any implementation)

- [x] 1.1 Backend specs for every source-config-edit scenario: merge keeps unnamed keys; no-pagination stays absent; null reset; `config: {}`; create-only and unknown keys; ranges/types incl. `headers: 5` -> 400; SQL write query; stored-over-ceiling vs rename; re-infer vs tuning-only (stub host counts requests); fetchError keeps schema; thrown inference -> fetchError; a create-time type override (numeric `amount` stored as string) is re-detected after a shaping edit; paging warning cleared and not restored by an observation whose read finished before the edit (written after it); a PATCH with `config` through the real ApiRoutes reaches the edit service (shadowing check); grantee/stranger/unknown identical 404 bodies; SQL password unchanged and masked; refinement config refused; endpoint `@evil.example/x` and `//evil.example/x` stay on the connector host; next run uses the new rowCap. Save `red-backend.txt`
- [x] 1.2 Frontend tests: edit form prefill (incl. rowCap, maxResponseBytes, rateLimit, SQL rowCap); dirty-only body; untouched save sends nothing; endpoint-only edit on a source with stored rowCap/rateLimit/unreferenced parameters sends only endpoint; cleared field sends null; confirm for every dirty shaping save (names N when N > 0, says types re-detected), none for tuning-only; `parseRestPagination` round trip for all five styles incl. maxRequests; fetchError and 400 shown. helio-mcp tests: body shape, bounds refused pre-request, name-or-config required, return types. Save `red-frontend.txt`, `red-mcp.txt`
- [x] 1.3 Seam: backend spec writes `shared-test-fixtures/source-config-edit/{request-*,response-*}.json`; frontend and MCP tests assert their PATCH body deep-equals the fixture request and their parser accepts the fixture response; red recorded; commit 1.1-1.3

### Backend

- [x] 2.1 `SourceConfigEditProtocol.scala` (`PatchDataSourceRequest`); verify `UpdateDataSourceRequest` unchanged
- [x] 2.2 `SourceConfigValidation.scala`: move create rule bodies out of SourceService (validateRestCreate/validateSqlCreate call it); SourceService net <= 0; existing source create specs green
- [x] 2.3 `SourceConfigEditService.scala`: D2 steps 1-7; verify 1.1 merge/validation/access/secret specs green
- [x] 2.4 Re-infer (D3, display-name overrides, exception -> fetchError) and the paging-warning clear via `applyPagingObservationsInternal` (D5); verify those specs green; DataSourceRepository.scala 0 net
- [x] 2.5 `SourceService.configEdit` lazy val; `SourceConfigEditRoutes.scala`; DataSourceRoutes gains the param and its PATCH delegates (<= 400); ApiRoutes :1055 edited in place (0 net); name-only response unchanged; verify all 1.1 specs green incl. the real-ApiRoutes shadowing test
- [x] 2.6 PatchSetProtocol: refuse non-`name` keys on a dataSource update with `curatedDecodeError`; update `schemas/patch-sets/patch-set.schema.json:29` wording; verify red test now green and existing patch-set specs green

### Frontend

- [x] 3.1 New client function and types in NEW files (dataSourceService.ts and types/dataSource.ts 0 net); verify seam test green
- [x] 3.2 `parseRestPagination` (inverse of `buildRestPagination`), `RestReadLimitsField` (rowCap, maxResponseBytes, rateLimit) and the `EditSourceSettings*` REST/SQL form with per-control dirty tracking; verify 1.2 green; DESIGN.md tokens/components
- [x] 3.3 Wire into SourceDetailPanel (<= 400 lines), confirm with references count, inline fetchError/400; verify tests green
- [x] 3.4 Visual check on the running app (lane ports, lane DB) in light and dark themes; screenshots in `.concertino/scratch/HEL-1907/`

### helio-mcp

- [x] 4.1 `update_data_source` optional `config` with the create tools' bounds, name optional, one required, typed returns; verify 1.2 MCP tests green; no deploy

### Contract and docs

- [x] 5.1 `schemas/sources/patch-data-source-request.schema.json` and `create-source-response.schema.json`; schema-drift check green
- [x] 5.2 CLAUDE.md Key endpoints: PATCH line and the HEL-1012 "no config update route" sentence; MCP tool description no longer says rename-only

### Tests

- [x] 6.1 Mutations: allowlist, merge-from-stored, create-validator reuse, decode->400, shaping-vs-tuning, no type overrides on re-infer (passing stored types must turn the re-detect test red), paging clear, route delegation (revert to name-only handler turns the shadowing test red), password untouched, owner-only, refinement refusal, dirty-only client body; each turns a named test red, then restore; record in `mutations.txt`
- [x] 6.2 Full gates: backend sbt testFull in shards, frontend jest + lint + typecheck, helio-mcp tests, relevant e2e; every created or grown file under ~400 lines and the file-length table in design.md holds
