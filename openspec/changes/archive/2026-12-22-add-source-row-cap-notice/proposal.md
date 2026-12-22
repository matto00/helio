## Why

The backend tells a creator when a new source holds more rows than a run will read (`rowCapNotice`, HEL-861). The MCP
create tools show it, but the web Add source forms for Google Sheets, REST and BigQuery drop it. A source cut at the
1,000-row cap therefore looks complete in the web UI, and the user first learns about it when their numbers come out wrong.

## What Changes

- The REST and BigQuery create-response types in the frontend declare `rowCapNotice?: string`, matching
  `schemas/sources/create-source-response.schema.json`.
- After a successful create from the Google Sheets, REST or BigQuery Add source form, a response that carries
  `rowCapNotice` also shows that text verbatim in a warning Toast that stays until the user dismisses it. The ordinary
  "created" success toast still appears. The Toast is DESIGN.md's existing primitive, with its `warning` intent.
- The BigQuery create thunk passes the notice to its caller without putting it into the stored `DataSource`.
- No change when the response carries no notice. No backend or schema change.

## Capabilities

### New Capabilities

### Modified Capabilities
- `pipeline-run-truncation-reporting`: adds a requirement that the web Add source forms show the creation advisory.

## Non-goals

- `EditSourceSettings` (a config re-read), which goes to follow-up triage.
- CSV, SQL, static, text, PDF and image create paths: the server sends them no advisory.
- The shared connector picker (`ConnectorSelectField`), which HEL-2213 changes next.
- Changing the notice's wording, which the server composes.

## Impact

- `frontend/src/features/sources/services/dataSourceServiceCreate.ts`, `dataSourceServiceBigQuery.ts`
- `frontend/src/features/sources/state/sourcesSlice.ts` (BigQuery thunk)
- `frontend/src/features/sources/ui/useAddSourceModalHandlers.ts` (REST and BigQuery create)
- `frontend/src/features/sources/googleSheets/GoogleSheetsSourceForm.tsx` (overlaps open PR #1554)
- Jest and e2e tests for the three forms
