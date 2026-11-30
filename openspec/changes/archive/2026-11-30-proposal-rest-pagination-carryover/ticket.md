# HEL-1900: Proposal- and assistant-authored REST sources drop pagination config

## Description

origin_kind: followup
origin_ticket: HEL-1013

HEL-1013 added REST source pagination, but `ProposalRestApiConfig` and `toRestApiConfigPayload` do not carry the `pagination` field. A REST source created from a proposal or by the assistant therefore cannot page.

## Acceptance criteria

* A proposal-authored or assistant-authored REST source keeps its `pagination` config end to end.
* Tests go red on main and green after the fix.

## Agent notes

* The contract is in `openspec/specs/rest-source-pagination/spec.md` on main (since ac03389b5).

## Driver context (binding for this run)

* Owner rulings from HEL-1013 stand: no pagination config means unchanged behaviour; `maxRequests` default 20, per-source 1..100; a loud `fetchError`. Keep the schema and every authoring path in step (schema-drift check).
* Red-first, mutation-proven tests showing a proposal- and an assistant-authored REST source keeps its pagination end to end (stored config, then a paged run against a stub); full spec files run.
* A seam test is required if the client and server shapes both change.
* No migration expected (latest is V149). Avoid files of in-flight HEL-1163 (helio-mcp/src/httpClient.ts) and HEL-1898 (DashboardFieldWriteOps, DataSourceService.appendFormRow, DashboardWriteAccess).
