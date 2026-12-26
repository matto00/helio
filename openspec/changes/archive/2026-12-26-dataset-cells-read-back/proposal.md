## Why

A `dataset` source stores any JSON string or number. Two kinds of value cannot be parsed again from the stored text:
a string holding U+FFFF (spray reads it as end of input) and a number whose written-out form is longer than the reader
accepts (`1e500`). One such cell makes every read of the source fail. HEL-604 fixed this for webhook deliveries only.

## What Changes

- HEL-604's character rule moves to one shared place. Webhook deliveries and dataset writes both use it.
- Every dataset write is refused with `400` when a cell, a field default or a field name could not be read back. The
  message names the row and the column and never quotes the value. Nothing of that write is stored.
- A pipeline write into a dataset fails the run with the same message, for an existing and for a new target.
- Stored rows and stored schemas that already hold U+FFFF become readable: one shared parse step reads it. This also
  repairs saved pipeline rows, where the character comes from a REST, SQL or file source and refusing it helps nobody.
- The character is also understood when it arrives raw, as browsers send it, in the bodies of dataset and form-submit
  requests. Today the parser gives up on the whole body and the answer names no row or column.
- The other row stores are probed and the result is recorded in `stores.md`.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `dataset-schema-validation`: a value, default or field name that cannot be read back is refused.
- `dataset-schema-api`: a schema change that would keep an unreadable cell is refused with `409`.
- `pipeline-upsertsource-execution`: a write-back into a new dataset is checked like one into an existing dataset.
- `node-snapshot-persistence`: a saved row holding U+FFFF is readable.

## Impact

Backend only: `domain/model`, `DatasetRowValidator`, `DatasetSchemaMigration`, the dataset persistence traits, the
readers that already use `StoredJson`. No migration, no wire shape change, no frontend change expected.

## Non-goals

- Clean-up of stored data, and reading a stored number longer than the reader's limit.
- Fetched JSON that holds the character raw: the fetch fails as today and stores nothing. Reported.
- Text outside row stores (step configs, panel configs, source names). Findings there are reported.
