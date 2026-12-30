# New and changed texts (HEL-2321)

## Backend: changed

| Text | Now reads |
| --- | --- |
| `BigQueryConnectorDriver.overCapMessage` | BigQuery estimates this query would process N GiB, over the 1 GiB limit; narrow the query |
| `BigQueryReader.UseQueryMode` (ends the view / not-a-base-table refusal) | create a new source that uses query mode (a saved source can't switch from a table to a query) |
| `SourceReadLimits.BigQueryTotalMessage` | The BigQuery result is larger than the 192 MB one BigQuery read may hold; lower the source's row cap, or read a query or table with fewer or narrower columns |
| `SourceReadLimits.BigQueryPageMessage` | The response body is larger than the 8 MiB limit on one BigQuery page; lower the source's row cap, or read a query or table with fewer or narrower columns |
| `SnowflakeMessages.TotalMessage` | The Snowflake result is larger than the 192 MB one Snowflake read may hold; lower the source's row cap, or change the query to select fewer or narrower columns |
| `SnowflakeMessages.ValueMessage` | The Snowflake result holds a value of more than 4,000,000 characters, which a Snowflake read does not accept; change the query to select a shorter value (for example with LEFT()) |
| `SnowflakeMessages.ReplyMessage` | Snowflake's replies passed the 256 MiB one read may receive; lower the source's row cap, or change the query to select fewer or narrower columns |
| `SnowflakeMessages.IncompleteMessage` | Snowflake returned an incomplete result; try again, or narrow the query |
| `SnowflakeMessages.DuplicateColumnMessage` | The query returns two columns with the same name; give one of them another name with AS |
| `FileSourceMessages.QueryNamesTooLongMessage` | The nested field names in the source's data are too long to flatten (a parent's name is repeated for every field under it); use shorter names or less nesting in the data, lower the source's row cap, or read a query or table with fewer of them |
| `SourceConfigEditService`, config on another kind | config can only be edited on rest_api, sql, gcs, s3, bigquery, snowflake and webhook sources |

## Backend: new

| Text | Reads |
| --- | --- |
| `BigQueryConnectorDriver.NoQueryColumnsMessage` | BigQuery did not return the columns. The edit is saved and the old columns stay; saving again does not help. "Re-read columns" in the source's settings, or a refresh over the API, runs the query, which is billed |
| `BigQueryConnectorDriver.NoTableColumnsMessage` | BigQuery did not return the columns. The edit is saved and the old columns stay; the table has none to give, so choose another table |
| `FileSourceMessages.QueryTooManyColumnsMessage` (a BigQuery or Snowflake run, instead of the root-selector text) | The source's data has more than 750000 different fields to make columns from; read a query or table with fewer fields, or lower the source's row cap |
| Fixed setting of a `bigquery` or `snowflake` source | `<field>` cannot be changed after the source is created; create a new source |
| Blank value | query is required / table is required |

Removed: "A BigQuery source's config cannot be edited; create a new source" and the Snowflake one.

## App (all new, on the source page)

- Block label: "Project and key" (BigQuery), "Connection and key" (Snowflake); rows Project ID, Dataset, Location,
  Service account, or Account, User, Warehouse, Role, Key fingerprint
- "Fixed when the source is created, because they decide where the stored key is used and who pays. To change one, create a new source."
- "Another query reads whatever the stored key can read."
- "Another table is read from the same dataset with the stored key."
- Field labels: "Database", "Schema" (both marked optional), "Query", "Table", "Row cap" (hint as for files)
- "Query is required." / "Table is required."
- Confirmation, BigQuery: "Changing this finds the source's columns again. BigQuery does not charge for that."
- Confirmation, Snowflake: "Changing this re-reads the source and re-detects its column types. This can start your Snowflake
  warehouse, which uses your credits, at least one minute each time it starts."
- Both end with HEL-2316's "N pipelines read this source and will use the new settings on the next run." The buttons and
  "Saved, but the source could not be read: ..." are HEL-2316's.

### "Re-read columns" (new)

- Button in the edit form of a BigQuery or Snowflake source: "Re-read columns"; while it reads: "Re-reading…".
- Confirmation buttons: "Re-read columns" and "Back to editing".
- Cost, Snowflake: "This reads the source again. It can start your Snowflake warehouse, which uses your credits, at least one
  minute each time it starts."
- Cost, BigQuery query: "This runs the source's query, and Google bills you for it, at most 1 GiB."
- Cost, BigQuery table: "This reads the table's description and first rows. It runs no query."
- Added to the cost with unsaved changes: "It uses the saved settings, not your unsaved changes."
- Outcomes: "The columns were read." / "No columns were found." / "The old columns stay. The source could not be read: <reason>"
  (without a reason from the server: "The old columns stay. The source could not be read.")
- The same failure on a source without columns: "The source could not be read: <reason>" (without a reason: "The source could not
  be read.")
- In a form opened again after a confirmed save: "The settings were not saved: <reason>" (a refused save, 4xx); after a 5xx, the
  server's text as it is; without any answer (or a 5xx with no text), "It is not known whether the settings were saved."; otherwise
  the outcomes above and "Saved, but the source could not be read: <reason>".
- While a read runs, "Save settings" reads "Saving…" for a running save, and "Refresh source" (a source without columns) reads
  "Refreshing…" for its own read, also after the page was left and opened again.

## helio-mcp

- `update_data_source` description, first sentence: names BigQuery and Snowflake.
- Added: "BigQuery keys: `rowCap`, and `query` or `table` (whichever the source reads). Snowflake keys: `rowCap`, `query`,
  `database`, `schema`. Their project, location, dataset, account, user, role, warehouse and key are fixed. An edit of a
  BigQuery source runs no billed query: its columns come from a free dry run or the table's description. A Snowflake source
  keeps its old columns after an edit until it is refreshed, which can start the warehouse and which this server has no tool
  for: the user can do it in the app, with "Re-read columns" in the source's settings."
- "A data-shaping change of a REST, SQL, Cloud Storage or S3 source re-reads it and RE-DETECTS every column type ..."
- The not-editable note also names a BigQuery source's project, location, dataset and key and a Snowflake source's account,
  user, role, warehouse and key.
