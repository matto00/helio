# HEL-2285: REST and webhook previews leave out a column that first appears after row 10

## Description

The preview of a REST or webhook source shows only the columns found in the 10 rows it displays. A column that first appears in a later row is missing, although the schema and a run have it. The HEL-2268 lane confirmed this with a temporary probe.

HEL-2268 fixed the same thing for GCS and S3 files: the preview reads the same rows as the schema and shows such a column as empty.

## Done when

* The preview has the same columns as the schema, with an empty cell where the shown rows have no value.
* A test compares preview, schema and run columns for one nested example of each kind.

origin_kind: followup
origin_ticket: HEL-2268

## Driver scope (2026-12-29)

The preview has the same columns, in the same order, as the schema and a run. No extra request to the user's API, no migration, no
new text, setting, feature flag or production setting.
