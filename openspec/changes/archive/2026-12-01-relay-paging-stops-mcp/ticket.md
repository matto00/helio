# HEL-1932: Relay paged-source early stops through helio-mcp

## Description

origin_kind: followup
origin_ticket: HEL-1901

HEL-1901 added two signals for a paged REST source that stops after page one without an error:

* `truncation.pagingStops` in run history;
* `pagingWarning` on a REST source.

helio-mcp does not pass either signal to the agent yet. An agent that runs a pipeline or lists sources cannot tell
that the source returned fewer rows than it has.

## Acceptance criteria

* helio-mcp's run-history and source types carry `pagingStops` and `pagingWarning`, matching
  `schemas/pipelines/pipeline-run-record.schema.json` and `schemas/sources/data-source.schema.json`.
* Tool output and descriptions tell the agent when a source stopped early, alongside the existing `pagesFetched` and
  `pagingNotice` relays.
* Tests cover both shapes, read from the shared fixtures in `shared-test-fixtures/paging/`.

## Agent notes

* Deferred from HEL-1901 because HEL-1911 was in flight in helio-mcp at the time.
* Existing relays: `helio-mcp/src/helioApi.ts:143` (`pagesFetched`), `helio-mcp/src/types.ts:806`,
  `helio-mcp/src/tools/write.ts:321` (verified still accurate at 64d6a74ef).
* `pagingStops` is absent on run records written before HEL-1901, and `[]` on blocked or failed runs. `message` is
  composed server-side.
* Triage: `.concertino/runs/HEL-1901/evidence/triage-mcp.txt`.

## Driver notes (binding for this run)

* Verify field names, nesting, optionality and absent-vs-`[]` against the schemas and the backend, not the ticket.
* Tests read the shared fixtures in `shared-test-fixtures/paging/`; a missing fixture is generated from the
  backend's real writer as HEL-1901's `PagingSeamSpec` does, never hand-written.
* Red first (committed as .txt, or kept as evidence if the hook refuses, said so in the PR), with mutations removing
  each relay.
* No backend change, no migration. If the backend does not expose a field the ticket assumes, escalate.
* `CredentialSurfaceEnumerationSpec` greps helio-mcp/src for "credential": add no new occurrence.
* Do not touch HEL-1925's completion-link code; keep any `helioApi.ts` edit minimal and away from HEL-547's region
  (createRestDataSource/createSqlDataSource, ~line 700-800). Say in the PR if `helioApi.ts` is touched.
* Never run deploy-mcp.sh.
