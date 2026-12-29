# Texts that give advice, for `gcs`, `s3`, `bigquery`, `snowflake` and Google Sheets sources

"Editable" means through the config edit this change adds for `gcs`/`s3`, or the one a Sheets source already has
(`parameters`, `rowCap`, `maxResponseBytes`). A saved `bigquery` or `snowflake` source can't be edited (HEL-2321).

## Reworded (they advised something the user could not do)

| Text | What it advised | Now says |
| --- | --- | --- |
| `SourceReadLimits.BigQueryTotalMessage`, `BigQueryPageMessage` | a lower row cap, another query | a saved source can't be changed, create a new one |
| `SnowflakeMessages.TotalMessage`, `ReplyMessage` | a lower row cap, another query | the same |
| `SnowflakeMessages.ValueMessage` | select a shorter value | the same |
| `SnowflakeMessages.IncompleteMessage` | narrow the query | try again, or create a new source with a narrower query |
| `SnowflakeMessages.DuplicateColumnMessage` | rename with `AS` | the same advice, and that a saved source needs replacing |
| `BigQueryConnectorDriver.overCapMessage` ("over the 1 GiB limit") | narrow the query | the same advice, and that a saved source needs replacing |
| `BigQueryReader` "base tables only" (two) | use query mode | create a new source that uses query mode |
| `NestedNamesTooLongMessage` on a `bigquery`/`snowflake` run | set the root selector (they have none) | `FileSourceMessages.QueryNamesTooLongMessage` |
| `FlattenSameHashMessage` on a `bigquery`/`snowflake` run | set the root selector | `HeaderSameHashMessage` ("rename some columns") |

## Unchanged, because the user can act on them

| Text | Kinds | What the user can do |
| --- | --- | --- |
| `MultiObjectMessages.cells`, `newestCells`, the matched/newest rows budget ("lower the source's row cap", "match fewer objects") | gcs, s3 | edit the row cap, prefix or pattern (this change) |
| `NoMatchWithinList`, `NewestNotCertain`, `TimeoutAdvice`, `NewestTimeoutAdvice` ("narrow the prefix or pattern", "match fewer objects", "a smaller file") | gcs, s3 | edit the path |
| "set the format, or use a pattern that matches only data files"; `ObjectFormat` "set the format to one of" | gcs, s3 | edit the format or pattern |
| `UnreadableName` ("use a pattern that leaves it out") | s3 | edit the path or match |
| `ObjectRefreshMode.NeedsObjectMatchMessage` | gcs, s3 | edit which files to read |
| `TypeClashSuffix` ("make the objects agree or match fewer of them") | gcs, s3 | change the files, or the path |
| `FileSourceMessages` ("fewer fields", "lower the source's row cap", "edit fewer sources at once") | gcs, s3 | change the files or the row cap |
| object `NotFoundMessage` ("check the bucket name and the object path") | gcs, s3 | checkable; the path is editable, another bucket needs a new source (the form says so) |
| S3 `ForbiddenMessage`, `RedirectMessage`, `BadRequestMessage`, `S3ListRefused` ("check the secret, the region") | s3 | checkable; permissions are set at AWS; another region or key needs a new source (the form says so) |
| permission advice (`ForbiddenMessage` for GCS, `GcsListRefused`, `ReadRefused`) | gcs, s3 | grant the permission at the provider |
| "recreate the source" (stored key missing) | gcs, s3, bigquery, snowflake | create it again |
| "try again" (`ChangedMessage`, `Changed`, Parquet busy, server busy, timeouts, Sheets `Unavailable`) | all | try again |
| `HeaderSameHashMessage` ("rename some columns") | gcs, s3, bigquery, snowflake, Sheets | rename them in the files, tables or sheet |
| `HeaderColumnsMessage`, `headerNameMessage`, `HeaderCellsMessage`, header text limit ("narrow the range", "lower the row cap", "shorten the column name") | Sheets | edit the range or row cap, or the sheet |
| `bodyTooLargeMessage` ("raise maxResponseBytes or narrow the response") | Sheets | edit `maxResponseBytes` or the range |
| Sheets `Reconnect`, `NotConnected` | Sheets | reconnect in Add source |
| create-time checks (invalid bucket, project id, account identifier, private key form, SQL guard texts) | all | answered before anything is saved |
| row-cap notices ("will read only the first N rows") | all | information only; `gcs`, `s3` and Sheets can raise the cap |
