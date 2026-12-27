# Stores and read paths

Observed with `stores-probe.scala.txt` (run in the tree before the fix, `red-run/stores-probe-before.txt`, and after it,
`red-run/stores-probe-after.txt`; `testOnly com.helio.domain.connectors.StoreProbeSpec`), with the specs named below, and
on the lane's servers for the last two sections. `1e500` is 501 characters once `jsonb` writes it.

## Writers of `dataset_rows` and `dataset_schema`

| Writer | Reached by | Check that covers it |
|---|---|---|
| `insertDatasetSourceAction` | dataset create (route, patch set, proposal and pipeline inline roots, assistant, MCP: all `createStatic`) | `createStatic`: names, then `validate` |
| | first run of a new-source `upsertsource` target | `newDatasetSourceAction`: names, then `unstorableCells` |
| `insertAppendedRowsAction` | rows append, `upsertsource` append | `validate` |
| | form submit (plain, counter, file) | `FormSubmission.buildRow` -> `validateRowStructured` (a file's name is inside the cell) |
| `replaceRowsAction` | rows replace, dataset refresh, `upsertsource` replace | `validate` (refresh also checks names) |
| `patchRow` | row edit | `validate` |
| `persistMigrationAction` | schema change | names and defaults in `resolveEditSpecs`; kept cells in `DatasetSchemaMigration.plan` |
| `appendBuiltRowAction` submit-key update | form submit | writes no value |
| migration V106 | historic backfill | none (stored data) |

CSV import does not write a dataset: the multipart upload creates a `csv` source over a file (so do the persona
templates). A webhook delivery writes `webhook_payloads`, checked by the same `StorableJson` rule.

A request holding `1e99999999999` (an exponent the parser cannot hold) answers `400 The request body does not match the
expected shape.`, before this change and after it (`DatasetStorableValueRoutesSpec`; the parse of such a body is
unchanged).

## Row stores and read paths

"Stored" is what reaches Helio's database. "Before" and "after" are the observed results.

| Store or path | Input | Stored | Before | After | Observed by |
|---|---|---|---|---|---|
| Dataset cell | U+FFFF, raw or escaped | before: yes | raw in a request: `400 not valid JSON`; escaped: stored, every read `500` | refused, row and field named | `DatasetStorableValueRoutesSpec` |
| Dataset cell | `1e500` | before: yes | stored, rows and preview `500` | refused | same |
| Dataset cell | U+0000 | no | not observed on this column; `jsonb` refuses it (probe, other columns) | refused | after: `DatasetStorableValueRoutesSpec` |
| REST fetch | raw U+FFFF | no | fetch fails (`Failed to parse JSON response`) | unchanged | probe |
| REST fetch | escaped U+FFFF | run rows | parsed; saved rows then unreadable | parsed and readable | probe |
| REST fetch | `1e500` | run rows get `null` | a run turns it into `null` (read as a double) | unchanged | probe (`run row conversion`) |
| REST fetch | escaped U+0000 | no | parsed; a run that saves it fails in Postgres | unchanged | probe |
| SQL read | U+FFFF | run rows | read succeeds; saved rows then unreadable | readable | probe |
| SQL read | numeric `1e500` | no | read fails (`SQL execution failed`) | unchanged | probe |
| SQL read | U+0000 (`chr(0)`) | no | Postgres refuses the query | unchanged | probe |
| CSV source (also GCS/S3 CSV objects) | raw U+FFFF | run rows | run succeeds; saved rows unreadable | readable | probe (`run over CSV`), `RunStoredCharacterSpec` |
| CSV | `1e500` | run rows, as text | a string; reads back | unchanged | probe |
| CSV | U+0000 | no | the run fails with a `PSQLException` | unchanged | probe |
| GCS / S3 JSON and NDJSON objects | raw U+FFFF | no | read fails (`not valid JSON`) | unchanged | probe, on `ObjectFormatParser` (the code below the fetch; no cloud store locally) |
| GCS / S3 JSON and NDJSON | escaped U+FFFF | run rows | parsed; saved rows unreadable | readable | same |
| GCS / S3 JSON and NDJSON | `1e500` | `null` in run rows | parsed, then as REST | unchanged | same |
| GCS / S3 JSON and NDJSON | escaped U+0000 | no | parsed; a run that saves it fails in Postgres | unchanged | same |
| Parquet | raw U+FFFF | no | not probed with a file: `ParquetRows` parses the child's lines with the same `parseJson` as NDJSON | unchanged | code |
| `node_snapshots` | U+FFFF | yes, raw | read fails | reads back | probe, `RunStoredCharacterSpec` |
| `node_snapshots` | `1e500` (only by SQL) | yes | read fails (501 characters) | unchanged | probe |
| `node_snapshots` | U+0000 | no | Postgres refuses it | unchanged | probe |
| `node_payload_history` | U+FFFF / `1e500` / U+0000 | as `node_snapshots` | read fails / read fails / refused | reads back / unchanged / refused | probe, `RunStoredCharacterSpec` |
| `inferred_schema`, a column name (`outputs.schema` has the same mapper, not probed) | U+FFFF | yes | read fails | reads back | probe |
| `inferred_schema`, a column name | U+0000 | no | Postgres refuses it | unchanged | probe |
| Output history summaries, alert values and conditions | U+FFFF | possible | read with spray's parser, so failing | read through `StoredJson` | code (`OutputRepository.jsObjectColumnType`, `AlertEventRepository`); not probed |
| `pipelines.last_source_schema` (a run's source schema) | U+FFFF | yes | compared inside Postgres, never parsed by the app | unchanged | code (`PipelineDriftOps`) |
| `connectors.config` (the owner's own API call) | U+FFFF, or a number over 100 characters written out (`1e150`) | yes | saved, then PATCH, read and list `500`; the oauth2 and Sheets flag checks on it were skipped | answered and checked. `ConnectorAuthShape.parse` (fetch and edit) still reads such a config as `none` (code, not probed) | `ConnectorStoredConfigRoutesSpec` |

The run rows cannot receive an extreme number from any probed source: parsed numbers become doubles in a run, CSV cells
are text and a SQL numeric that large fails the read.

## Copies of stored values, and their readers

Every parse under `infrastructure/persistence` goes through `StoredJson.parse` (`StoredJsonParseGuardSpec`, 113 files).
Outside it:

| Written from stored values | Read by | Now |
|---|---|---|
| Assistant transcript blob (tool results quote rows) | `AssistantConversationService.deserialize` | `StoredJson` |
| Tool result text inside a transcript | `AssistantService.isEmptyJsonArray`, `AssistantStopMessages`, `AssistantProposalOutcomeService` (`proposalId`) | `StoredJson` |
| Proposal outcome `links`, `notes` | `AssistantProposalOutcomeService.view` | `StoredJson` |
| Patch-set journal's `createdDataset.schema` | `PatchSetApplyService`, `PatchSetUndoDatasetLaterWork` (live side) | `StoredJson` |
| Alert condition in a pipeline definition | `PatchSetPipelineDefinition` | `StoredJson` |
| Row responses | `DataSourceRequestModels`, `DataSourceRowResults` | `StoredJson` |
| Cross-instance run event (error text can name a column) | `PipelineRunNotifyBus.decodePayload` | `StoredJson` |
| Truncation record (source names) | `PipelineRunQueries.parseTruncationRecord` | `StoredJson` |
| Stored webhook rows | `EnginePreReadOps`, webhook settings | unchanged: the character is refused at delivery |
| Step configs, source configs, Output configs naming a column | their codecs | unchanged (non-goal) |

## D7: a dataset that already holds `1e500`

Inserted by SQL into the lane database `helio_hel2270` and driven through the running app.

| Action | Result |
|---|---|
| Row list, preview, append, schema change, editing another row | `500` |
| Source page in the app | loads; the row grid says "Failed to load this dataset's rows." with Retry, lists no rows and disables "Add row" (since HEL-2286; checked after merging main) |
| Schema read, source list | work |
| `PATCH .../rows/:rowId` on the bad row, `DELETE` of it | work (`200`, `204`), but need the row id and `updatedAt`, which the app cannot list |
| `PUT .../rows` (replace all; MCP `replace_dataset_rows`) | works; the app has no control for it |
| Delete the source in the app | works |

The grid shows the failure, but Retry fails again and the bad row is never listed, so in the app a user can only delete
the source (refused while a panel or pipeline uses it). By API or MCP, replacing all rows keeps the source and
everything bound to it. With the bad row on a later page (row 121 of 121), the earlier pages still show their rows and
"Next" onto the bad page says "Failed to load the next page."

Smallest way out (proposal, not built): the row list returns a row it cannot parse as its `id`, `seq` and `updatedAt`
with an `unreadable` mark, so the grid can show it and the existing delete and edit, which already work, can repair it.

A row stored with U+FFFF needs no repair path: the grid opens it, the cell can be edited or the row deleted (checked in
the app).

## Live check (task 3.6)

On ports 7702/10609, database `helio_hel2270`:

- Row grid, adding a row with a typed U+FFFF: `row 0: field 'note' — contains a character that cannot be stored (U+0000,
  U+FFFF or an unpaired surrogate)`.
- Form panel, submitting the same: `note: contains a character that cannot be stored (...)` under the field.
- Schema editor, saving over a stored U+FFFF row: `note: 1 existing row(s) hold a value that cannot be stored; edit or
  delete them first`.
- A stored U+FFFF row opened in the grid and was fixed by editing the cell.
