## Why

Messages for Google Cloud Storage (`gcs`) and Amazon S3 (`s3`) sources advise lowering the row cap, but a saved source of
either kind can't be edited: the API answers `400`, the app shows no form, and helio-mcp's edit is refused. The user has
to create a new source and rebuild every pipeline on it. This must be fixed before either flag is turned on.

## What Changes

- `PATCH /api/data-sources/:id` with `config` accepts `rowCap`, `objectKey`, `objectMatch`, `refreshMode` and `format` on a
  `gcs` or `s3` source, through the same merge-patch, validation, save and re-read as REST and SQL edits.
- Every one of these changes re-reads the source, because its columns come from the rows up to the row cap.
- `bucket`, S3 `region` and `endpoint`, and the key stay fixed: they decide where the stored key is used.
- The source page offers "Edit settings" for both kinds, shows the fixed settings and says why they are fixed.
- After a saved config edit the source page drops the old preview, and the pipeline editor's kept sample of that source.
- helio-mcp `update_data_source` accepts the new keys.
- BigQuery and Snowflake messages that advise a lower row cap say that a saved source needs a new one.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `source-config-edit`: `gcs` and `s3` sources become editable; stale previews go after an edit.
- `mcp-edit-in-place-tools`: the tool's accepted keys.
- `object-storage-refresh-mode`: the mode can be changed on a saved source.

## Impact

Backend `SourceConfigEditService` and its wiring, message texts; frontend sources feature; helio-mcp; the patch request
schema; the API contract skill and the connectors README. No migration and no new dependency.

## Non-goals

- Turning any flag on. Changing the bucket, region, endpoint or key of a saved source.
- Making BigQuery or Snowflake sources editable (HEL-2321). Testing against a live bucket.
