## Why

Editing a REST or Google Sheets source's request makes the server read the source again. When that read finds more rows
than a run will use, the answer says so in `rowCapNotice`, but the Edit settings form drops it and closes. The source then
looks complete, and the user learns about the cut only when their numbers come out wrong. HEL-2225 fixed the same gap on
the Add source forms.

## What Changes

- After a saved edit whose answer carries `rowCapNotice`, the Edit settings form shows that text verbatim in the same
  warning toast the Add source forms use. It stays until the user dismisses it, so the form closing cannot hide it.
- An answer with `fetchError`, or with neither field, behaves exactly as today.
- No backend, schema or response-shape change.

## Capabilities

### New Capabilities

### Modified Capabilities
- `source-config-edit`: adds a requirement that the Edit settings form shows the row-cap advisory of a re-read.

## Non-goals

- SQL, BigQuery, Google Cloud Storage and Amazon S3: a SQL re-read measures no total, and the server refuses a config
  edit of the other three, so none of them can send the notice on an edit.
- A notice after a row-cap-only edit: that edit does not read the source, so the server has nothing to report.
- Changing the notice's wording, which the server composes.

## Impact

- `frontend/src/features/sources/ui/EditSourceSettings.tsx`
- `frontend/src/features/sources/utils/rowCapNoticeToast.ts` (doc comment only)
- Jest tests for the form, one e2e spec, and one backend guard test (`SourceConfigEditReinferSpec`)
