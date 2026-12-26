## Context

`ObjectStorageDriverCore` is shared by the Cloud Storage and S3 drivers. Its paths over one nested JSON file, on main 92dcc42bf:

| Path | Rows read | Flattened by |
| --- | --- | --- |
| schema (create, infer, refresh), one file | first 100 | `SchemaInferenceEngine` through `JsonFlattener` |
| run, one file | up to the row cap | `EngineSourceLoadOps.flattenedRows` through `JsonFlattener` |
| preview, one file | first 10 (11 read) | nothing (the defect) |
| schema, run and preview, prefix / glob / newest | up to the row cap | `ObjectRowUnion.union` through `JsonFlattener` |

REST previews flatten in `SourceRefreshPreviewOps.previewHead`; webhook previews go through the pipeline engine. SQL and
BigQuery rows hold no nested objects (a BigQuery record is JSON text on every path).

## Decisions

### D1: The single-file preview reads the schema's window

Whether a nested object is a struct (dotted columns) or a map (one column) is decided over all rows of a batch
(`JsonFlattener.detectColumns`). Classifying only the 10 shown rows can give another answer than the schema's 100. So the
preview reads the same `InferRows` rows as `inferSchema`, with the same claim, and classifies over them. This adds no request
and no larger parse: the parse layer already parses the whole file and `readRows` cuts the result.

A run reads up to the row cap (default 1,000), so for a file of more than 100 rows the stored schema and a run can already
differ (a column first seen in row 101). That gap is between the schema and the run and exists today; the preview follows the
schema. Reported to the driver, not changed here.

### D2: Flatten with what the multi-file preview uses

A new object `ObjectPreviewRows` in `domain/connectors` has one function: window rows and the number to show in, shown rows or
the refusal out. It calls `JsonFlattener.detectColumns` over the window, then `ObjectRowUnion.flatten` (made
`private[connectors]`; it is `JsonFlattener.flattenJsObject` plus "an object leaf becomes its JSON text", which is also what a
run stores). No second traversal is written.

It is not done in `readRows` or `fetchInUnit`: a run flattens its own rows in the engine, and doing it twice would turn a map
into text before the engine classifies it.

Alternative rejected: treat the file as a union of one (`ObjectRowUnion.union` over the window). It null-fills all 100 rows and
refuses over 300,000 cells, so a sparse file the schema accepts would lose its preview.

### D3: Columns no shown row holds

A column that first appears in rows 11 to 100 is in the schema but in none of the shown rows. The prefix modes show it, because
their rows are null-filled. For one file, the first shown row gets a null for each window column that no shown row holds, so
the union of the shown rows' keys is exactly the schema's column set. Only the first row gets them: the reader takes the union
of keys, a missing key and a null read the same ("—" in the app), and filling every row would multiply a very wide sparse
file by ten. The names come from `JsonFlattener.leaves` of the window's remaining rows. The result: a preview succeeds exactly
when the schema inference of the same file does, apart from a busy rows pool.

### D4: Limits

Unchanged: the read, parse and permit bounds (64 MiB, 50,000 rows, 300,000 cells, 750,000 JSON values by default) run before
the flattening. `detectColumns` runs before any row is built and refuses over 750,000 columns (a file cannot reach it: its
values are capped at 750,000 first), too much nested-name text, and more than 8 names with one hash code. The preview passes its text on;
`previewGcs`/`previewS3` already answer it as `422` naming the source. So the user sees the text the schema refusal
shows. There is no 1,000-column limit on this path (that one belongs to webhook deliveries and header rows). The rows account
is charged for the raw window, as for inference.

### D5: No frontend change

The app takes the union of the rows' keys and sorts it (`deriveColumns`), so it shows dotted columns as soon as the rows
have them. The wire shape is unchanged.

## Risks

- The preview claims and charges 100 rows instead of 11. Schema inference does the same for the same file.
- HEL-606 changes `JsonFlattener.detectColumns` by adding an optional parameter; the call here compiles with both.
