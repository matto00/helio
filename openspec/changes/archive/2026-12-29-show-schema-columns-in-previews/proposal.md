## Why

The preview of a REST or webhook source shows only the columns its 10 shown rows hold. A column that starts in a later row is
in the schema and in a run, but missing from the preview, so the user thinks the source does not have it.

## What Changes

- The REST preview has every column schema detection finds in the same response. A column none of the shown rows holds is
  empty (null in the first row). It reuses the code the GCS and S3 previews use; no request is added.
- The webhook preview has every column the source's stored schema has, in both sync modes.
- The preview's columns are in the schema's order, in the reply and on the source page.
- A nested object that the schema keeps as one column is JSON text in a REST preview, as in a run and in a GCS or S3 preview.
- One test per kind compares preview, schema and run columns for a nested example.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `nested-json-flattening`: REST and webhook previews show the schema's columns, in its order.

## Impact

Backend: `ObjectPreviewRows`, `SourceRefreshPreviewOps`, `SourceWebhookOps`, specs, README and API-contract notes. Frontend:
`useSourcePreview` orders the preview's columns. No migration, flag, setting, schema file or new text.

## Non-goals

- Which rows schema detection or a run reads. A paged REST source is still previewed and inferred from page one, and a run still
  reads up to the row cap, so a run can differ from both, as today.
- Source kinds that do not flatten (SQL, BigQuery, Snowflake, Twitch) on the backend.
