## Why

A `gcs` or `s3` source that reads one file infers its schema, and previews its columns, from the first 100 rows, while a run
reads up to the source's row cap (default 1,000). A column that starts after row 100 is missing from the schema and the
preview, and a nested object or a column's type can be judged differently. The prefix, pattern and newest modes already read
the run's rows. This must be right before the two flags are turned on.

## What Changes

- Schema inference (create, infer, refresh) and the preview of a one-file source use the rows a run reads: the source's row cap.
  The file is already downloaded and parsed whole, so no request and no byte is added.
- A one-file source whose file holds more rows than the row cap gets an advisory on create and infer that says rows, and so
  columns, past the cap are not looked at. It uses the existing `rowCapNotice` / `readNotice` fields, which the app shows.
- Inference stops testing a column's values against date formats once the column is text (all JSON-valued sources; same results, less time).
- Refusals of a `gcs` or `s3` read (every mode) no longer advise "the root selector"; they say what a file's owner can do.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `schema-inference`: a stale statement is corrected (CSV upload inference reads every row, not 100, since HEL-1424).
- `nested-json-flattening`: the one-file preview requirement states the row window; the object-storage refusals get their own texts.
- `pipeline-run-truncation-reporting`: the create advisory's exception covers every `gcs` and `s3` source, not only those with `objectMatch`.
- `multi-object-storage-read`: `readNotice` on infer is no longer limited to prefix and pattern configs.

## Impact

Backend only: `ObjectStorageDriverCore`, one fold of `SchemaInferenceEngine`, `ObjectRowUnion`, the run's flattening of `gcs` and `s3` rows, a patch-set edit's refusal for
those sources, message texts, docs and tests. No request, response field, flag, limit or migration changes.
