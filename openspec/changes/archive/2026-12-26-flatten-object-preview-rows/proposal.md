## Why

The preview of a `gcs` or `s3` source that reads one file returns the file's rows as they were parsed, so a nested object
shows as text in one column. Schema inference, a run and the prefix, pattern and newest-file previews all flatten the same
file to dotted columns. The preview must agree with them before either flag is turned on.

## What Changes

- The single-file preview reads the rows the schema is inferred from, flattens them with `JsonFlattener` and shows the first
  10. A file the schema refuses (too many alike or too long nested names) is refused by the preview too, with the same text.
- A column that the schema has but none of the 10 shown rows holds is still shown, with null.
- A test compares preview, schema and run columns for both vendors in every mode.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `nested-json-flattening`: the preview of a single-file object-storage source shows the schema's columns.

## Impact

Backend only: `ObjectStorageDriverCore.preview`, one small new object beside `ObjectRowUnion`, specs, and the connectors
README. No API shape, schema file, migration, flag or frontend change.

## Non-goals

- Changing which rows a single-file schema is inferred from (the first 100) or which rows a run reads (the row cap).
- The order of keys inside a preview row: the app sorts preview columns itself.
- The REST and webhook previews, which already flatten.
