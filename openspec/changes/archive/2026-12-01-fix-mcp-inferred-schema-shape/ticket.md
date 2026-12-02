# HEL-1940: helio-mcp: fix the inferredSchema shape mismatch on data sources

## Description

origin_kind: followup
origin_ticket: HEL-1932

helio-mcp types a data source's `inferredSchema` as an object with a `fields` list. The schema contract types it as a plain array. `get_workspace_context` reads `inferredSchema.fields`, so if the server really sends an array, agents get an empty schema for every source. This is inferred from the code and has not been checked against a live server.

## Acceptance criteria

* First, probe what a real backend returns for `inferredSchema` on `GET /api/data-sources`, for each source type it can create (csv, rest_api, sql, static, text, pdf, image, dataset), and record the results. This decides which side is wrong.
* Fix the wrong side: helio-mcp's types and mapping, or the schema/backend. Keep `get_workspace_context` output and the `__golden__` files consistent with the fix.
* Add a seam test that reads a backend-generated fixture, never a hand-written one (see HEL-1901's `PagingSeamSpec` for the pattern). It must fail if helio-mcp's reading of `inferredSchema` drifts from the wire shape.
* Record what `get_workspace_context` shows agents today, before and after the fix, in both concise and full mode.

## Agent notes

* Origin: HEL-1932, PR matto00/helio#1332. The mismatch was noted as a known pre-existing defect in `openspec/changes/archive/2026-12-01-relay-paging-stops-mcp/design.md`.
* `schemas/sources/data-source.schema.json` types `inferredSchema` as an array of `InferredFieldResponse` in all seven `*SourceResponse` variants (Csv, Rest, Sql, Static, Text, Pdf, Image).
* helio-mcp: `helio-mcp/src/types.ts` (~line 121) declares `inferredSchema?: InferredSchemaResponse` (`{fields, pagingNotice?}`). Its doc comment cites `DataSourceProtocol.scala`'s `inferredSchema: Option[InferredSchemaResponse]`; check whether that still holds. `context.ts` (~line 758) reads `s.inferredSchema?.fields ?? []`.
* The shared fixtures `shared-test-fixtures/paging/source-list-*.json` carry `"inferredSchema": []`.
* Watch for: `InferredSchemaResponse {fields, pagingNotice}` is the real body of create/infer (`POST /api/data-sources`, `/infer`), which helio-mcp relays as `pagingNotice` at `helioApi.ts` ~line 751. Do not break that path; HEL-547 is also editing that region.
* Triage evidence: `.concertino/runs/HEL-1932/evidence/triage-inferred-schema.txt`. The owner ruled standalone on 2026-12-01.

## Driver constraints (binding for every role)

* If the fix belongs on the backend/schema side (a wire-shape change), that is a public API contract change: ESCALATE with options and a recommendation before implementing. A helio-mcp-only fix needs no escalation. No migration expected. Never run deploy-mcp.sh.
* Red first, with mutations; commit red output as .txt (or keep it as evidence and say so in the PR if the hook refuses).
* Record get_workspace_context before/after (concise + full).
* Any lane backend is started with ANTHROPIC_API_KEY exported empty (no live model call).
