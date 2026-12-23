## Why

A Google Sheets source keeps `spreadsheetId`, `tab` and `range` in `parameters`, and the server derives the request from them
(`GoogleSheetsSourceConfig.normalize`, HEL-504 D8). Only the create path runs that derivation. A config edit through
`PATCH /api/data-sources/:id` (the web Edit settings form, helio-mcp `updateDataSource`) stores whatever endpoint, query and
parameters the client sends, so the stored request and the parameters can disagree: a user who changes the range keeps
reading the old range, and a client can aim the source at another path on the Sheets API. The propose-time analysis of an
agent proposal and the `infer` / `test` routes read with a client-supplied Sheets config that is never derived either, so
a preview can read a different range than the source that the same proposal or form then creates.

## What Changes

- One function derives a Sheets source's request from its parameters, behind the googleSheets flag check. Every path that
  writes a Sheets source config or reads with a client-supplied one calls it: create, inline-root create and dry run,
  proposal apply (already, through create), and now the config edit, the proposal analysis, and `infer` / `test` (which
  the assistant's test tool also uses).
- A config edit of a Sheets source is refused with `403 FEATURE_OFF` while the flag is off for the caller, before anything
  is written; so are `infer`, `test` and `analyze-proposal` with a Sheets config. Rename and delete keep working.
- A config edit that names `parameters` or a derived field re-derives the request from the merged parameters. A derived
  field set to a value other than the derived one is a `400` naming it; a missing or invalid parameter is a `400` naming
  it; nothing is written. A tuning-only edit (`rowCap`, `maxResponseBytes`, `headers`) keeps the stored request.
- A stored row whose request disagrees with its parameters is repaired on its next edit that names `parameters`. Rows
  not edited that way are left alone. No migration.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `source-config-edit`: a Sheets source is the scoped exception to "absent key keeps its value", "validated exactly like
  create" and "re-infer by what the patch changes".

- `google-sheets-source`: "Sheets source creation from a range" covers every write and client-config read, including the
  config edit.
- `google-sheets-feature-flag`: "Sheets routes refused while off" adds the Sheets source config edit and the
  client-config reads.

## Impact

- Backend: new `SheetsRequestDerivation`; `SourceService`, `SourceConfigEditService`, `SourceInferTestOps`,
  `PipelineProposalAnalyze` (and its wiring). No route, schema, wire-shape or migration change; the `403 FEATURE_OFF` body
  is the existing one.
- Frontend: the Edit settings form (`SourceDetailPanel` -> `EditSourceSettings`) gets a Sheets branch (new
  `EditSourceSettingsSheets.tsx`): Spreadsheet, Tab and Range inputs plus the tuning controls, no derived request
  controls; the patch sends `parameters` as the whole map. Today the form can change a Sheets range only by editing the
  raw endpoint, which this change refuses. A 400/403 shows in the form's existing error slot.
- Spec: `source-config-edit` gets a delta scoping the Sheets exception (derived fields, parameter validation and the
  flag on edit, re-infer on a derived difference).
- helio-mcp: no change; `updateDataSource` inherits the 400/403 and the derivation.
