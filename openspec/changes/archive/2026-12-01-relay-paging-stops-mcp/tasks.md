## Standing Constraints

## 1. Red run first (C12)

- [x] 1.1 Write the tests of group 4 before any implementation; run them; commit the red output as `.txt` under the change dir (or keep it as evidence if the hook refuses, and say so in the PR)

## 2. Backend

- [x] 2.1 None (no backend, schema or migration change)

## 3. helio-mcp implementation

- [x] 3.1 `types.ts`: add `PagingStopReason`, `PagingStop`, `RunTruncationRead`, `RunTruncationRecord`, `PagingWarning`; `PipelineRunRecordResponse.truncation?`; `DataSourceResponse.pagingWarning?` (no type moves between files)
- [x] 3.1a `helioApi.ts` ~line 146: `RunOutcome.pagingStops?: PagingStop[]` (import type from `types.ts`)
- [x] 3.2 `helioApi.ts` `runPipeline`: private helper (after `stepCountFields`) calls `getPipelineRunHistory`, finds `id === runId`, relays `truncation.pagingStops` verbatim when an array; omits on every other case; own try/catch
- [x] 3.3 `context.ts`: `WorkspaceContext.dataSources` type + mapping carry `pagingWarning` when present (full and concise); leave `inferredSchema` alone
- [x] 3.4 Descriptions: `run_pipeline`, `list_data_sources`, `get_workspace_context`, `create_rest_data_source` (write.ts:320-321); no "credential"
- [x] 3.5 `npm --prefix helio-mcp run typecheck` and lint clean

## 4. Tests

- [x] 4.1 run_pipeline relays `pagingStops` from `run-history-clamped.json` and `run-history-path-missing.json` verbatim
- [x] 4.2 run_pipeline relays `[]` from `run-history-clean.json`; omits the key when `pagingStops` deleted in-memory, when no runId, no matching record (and finds by id when another run is first), non-array body, or a rejected history read (rest of outcome unchanged)
- [x] 4.3 get_workspace_context carries `pagingWarning` from `source-list-warning.json`; none from `source-list-clean.json`
- [x] 4.4 list_data_sources tool output carries `pagingWarning` from `source-list-warning.json` (tool level, through the real handler)
- [x] 4.5 Runtime conformance (design D1): fixture `truncation`/`pagingStops[]`/`pagingWarning` keys within schema `$defs` properties + all required; `satisfies Record<keyof T, true>` key lists equal schema properties (sub-objects only)
- [x] 4.6 Descriptions name `pagingStops` / `pagingWarning` and the absent-vs-`[]` rule
- [x] 4.7 Mutations: remove each relay (runPipeline, context, description) in turn and record the red; save transcripts as evidence
- [x] 4.8 Full helio-mcp jest suite from the repo root (3 workers) green; existing goldens unchanged
