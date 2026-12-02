## Context

See proposal.md - Why. Current state, verified on main 42b7a143d:

- Backend list protocol: `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` declares
  `inferredSchema: Vector[InferredFieldResponse]` on the `DataSourceResponse` trait and every variant (Csv, Rest, Sql,
  Static (type `dataset`), Text, Pdf, Image). `Option[InferredSchemaResponse]` (line ~252) belongs to the CREATE
  envelope only (`CreateSourceEnvelope.scala`).
- Contract: `schemas/sources/data-source.schema.json` types `inferredSchema` as a required array of
  `InferredFieldResponse {name, displayName, dataType, nullable}` in all seven variants.
- helio-mcp: `types.ts:121` `DataSourceResponse.inferredSchema?: InferredSchemaResponse` (doc comment wrongly cites the
  create envelope's type); `context.ts:761` reads `s.inferredSchema?.fields ?? []`. On an array, `.fields` is
  `undefined`, so the read silently yields `[]` - no error, no log.
- helio-mcp create path: `helioApi.ts:110`, `:753-755`, `types.ts:985` correctly use the create envelope
  `InferredSchemaResponse` (`{fields, pagingNotice}`). HEL-547 (unmerged) edits that region.
- Tests: `context.test.ts` and `contextBudgetFixture.ts` hand-write `inferredSchema: {fields: [...]}`, which is why
  every gate stayed green. `shared-test-fixtures/paging/source-list-*.json` (backend-written) carry `[]`, which cannot
  tell the two readings apart.
- Seam pattern: `backend/src/test/scala/com/helio/api/protocols/PagingSeamSpec.scala` + `helio-mcp/src/pagingRelay.test.ts`.

## Goals / Non-Goals

**Goals:** probe-decided fix; seam test with a non-empty backend-generated fixture; before/after evidence.
**Non-Goals:** any change to the create/infer envelope or `helioApi.ts` create methods; MCP deploy; backend prod code.

## Decisions

1. **Probe first, and let it gate the approach.** Against the lane backend (lane DB `helio_hel1940`,
   `ANTHROPIC_API_KEY` empty), attempt to create one source of EACH of the ticket's 8 types through the real API, as
   8 separate create attempts: csv, rest_api, sql, static, text, pdf, image, dataset. `static` is attempted on its own
   (HEL-1073 renamed it to `dataset`; it may be an accepted alias or rejected), and its result or exact error is
   recorded separately from `dataset`. Then `GET /api/data-sources` and record each source's raw `inferredSchema` JSON
   plus its JSON kind: array / object / absent / other. A type that cannot be created locally (egress guard, no
   reachable warehouse, upload needs) is recorded as "not created: <exact error>" with the protocol variant that
   types it, never silently skipped. Gate (every branch defined):
   - every created type is `array` -> helio-mcp is wrong -> Decisions 2-5 (no escalation).
   - any created type is `object`, `absent`, or any other non-array value -> the backend disagrees with the contract,
     which marks the field required and an array -> executor raises ESCALATION with options and a recommendation;
     nothing is implemented until answered.
   - no type at all could be created -> ESCALATION (the probe cannot decide).
   Alternative rejected: trusting the protocol source. The ticket requires a live probe; source reading is how the
   bug was introduced (a doc comment citing the wrong type).
2. **helio-mcp fix: split the two types, do not merge them.** `DataSourceResponse.inferredSchema` becomes
   `InferredFieldResponse[]` (required, matching the contract; the reader keeps `?? []` only as a defensive default and
   says so). `InferredSchemaResponse` stays, documented as the create/infer envelope only. `context.ts` maps the array
   directly. Fix the stale doc comment. Alternative rejected: a union reader that accepts both shapes - it would hide
   the next drift instead of failing on it, which defeats the seam test.
3. **Audit every helio-mcp consumer** of a listed source's `inferredSchema` (grep `inferredSchema`, `.fields`,
   `DataSourceResponse` across `helio-mcp/src` and `helio-mcp/e2e`, tools, proposals, list output) and record the list in
   `files-modified.md` / evidence. Tools that pass the raw list through (`list_data_sources`) need no change but are
   recorded as checked. The type change makes any stray `.fields` read on a listed source a typecheck error.
4. **Seam test (standing constraint C1).** A new backend spec (e.g. `InferredSchemaSeamSpec`, same normalise/
   regenerate idea as `PagingSeamSpec`, own env var) produces the source-list body EXACTLY as the
   `GET /api/data-sources` route does: prefer a route-level request; otherwise
   `PagedResult(items.map(DataSourceResponse.fromDomain), total, offset, limit)` serialised through
   `PaginationProtocol`'s paged format (`DataSourceRoutes.scala:141`, `PaginationProtocol.scala:30-37`). It must NOT
   copy `PagingSeamSpec.scala:61`'s `DataSourcesResponse(...)` construction - no route emits that `{items}`-only body.
   Sources: a NON-EMPTY inferred schema (at least two fields of different `dataType`s, at least a csv and a dataset
   source) plus one with an empty schema. It writes/compares `shared-test-fixtures/data-sources/
   source-list-inferred-schema.json` byte for byte, asserts the body has `items`/`total`/`offset`/`limit` keys, and
   validates each item against `sources/data-source.schema.json`. A helio-mcp test reads that file with placeholder
   substitution ONLY (no added `total`/`offset`/`limit`, no reshaping), feeds it unmodified as the
   `listDataSources` response to `buildWorkspaceContext` in full and concise mode, and asserts the fields/count
   equal what the fixture carries (derived from the fixture, plus a non-empty assertion so it can never pass
   vacuously). Non-empty is the point: the existing `[]` fixtures cannot distinguish the readings.
5. **Goldens.** `contextBudgetFixture.ts`'s input changes to the array shape; `__golden__/workspaceContext.*.json`
   outputs must stay byte-identical (proof the fix changes reading, not output format). Any golden diff is a defect
   to explain, not to regenerate blindly.
6. **Before/after evidence.** Run real helio-mcp `buildWorkspaceContext` (concise and full) against the lane backend
   with the probe's sources, once on the unfixed code and once on the fixed code; store both in
   `.concertino/runs/HEL-1940/evidence/` (main checkout). The evidence must contain no PAT, cookie or env value; never print env/PATs.

## Risks / Trade-offs

- [Probe can't create every type locally] -> record each failure verbatim plus the protocol/variant citation; the
  seam fixture covers csv + dataset, and all variants share one field type in the protocol.
- [Red-first commit refused by pre-commit hook (typecheck/jest)] -> keep red output as .txt evidence, say so in PR.
- [HEL-547 conflict in `helioApi.ts`] -> this change does not edit `helioApi.ts`; if an import line must change,
  keep it to that line and state it in the PR.
- [Required vs optional field] -> making it required in the TS type matches the contract; runtime still defaults.

## Planner Notes

- Self-approved: helio-mcp-only fix path, conditional on the probe. Backend/schema path is NOT self-approved; it
  escalates (driver constraint, public contract).
- Self-approved: new fixture directory `shared-test-fixtures/data-sources/`.
