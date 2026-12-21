# Log audit: log calls that pass a throwable (task 2.4)

Scope: `backend/src/main/scala/com/helio/domain/connectors` and `.../services/sources`. Found by searching for log calls ending in an exception
argument, then for calls that log `getMessage` (multi-line calls were checked: none). A verdict is about one question: can the logged exception
quote a parsed reply body or a stored credential?

| Call | What the exception is | Verdict |
| --- | --- | --- |
| `RestRequestIssuer.decode` (line ~169) | spray-json `ParsingException` over the 2xx reply; quotes it | CHANGED: category, exception class and body byte length, no throwable (shared by REST, Sheets, BigQuery reads) |
| `RestSourceConnectorMigration` `Failure(e)` of `JsonParser(...)/convertTo` | `DeserializationException`; quotes the value it choked on, which can be a stored credential | CHANGED: source id and exception class only |
| `RestSourceConnectorMigration` "failed to migrate" (`.recover`) | failure of `connectorRepo.create` / `updateConfigInternal`: encryption or database errors. The credential is encrypted before it reaches the database, so a database error holds ciphertext at most | KEEP |
| `RestSourceConnectorMigration` "skipping malformed rest_api source id={}: {}" | not an exception: the fixed codec text `malformed: ...` | KEEP |
| `RestRequestIssuer` "REST source request failed" (line ~149) | transport failure (connect, TLS, timeout, stream); nothing parsed from a body | KEEP |
| `RestRequestIssuer` "REST connection test failed ... exception=" (line ~248) | transport failure of the connection test, which never parses a body | KEEP |
| `ContentSourceSupport` "Content source URL fetch failed" | transport failure fetching a content URL | KEEP |
| `ContentSourceEgressOps` "Could not resolve host" | DNS failure; the message holds the host name | KEEP |
| `PdfTextSupport` "File is not a valid PDF" | PDFBox `IOException` for an uploaded or fetched file. Probed with three malformed files that hold a fake token (`PdfTextSupportLogSpec`): PDFBox answers `Page tree root must be a dictionary`, which quotes nothing | KEEP, with a guard test that fails if a PDFBox upgrade starts quoting file text for those shapes. PDFBox has other parser messages that name a few bytes of the file; they were not reproduced here |
| `BigQueryConnectorDriver` token exchange (line ~132) | logs the exception class and, for an HTTP error, its status | KEEP |
| `BigQueryConnectorDriver` "BigQuery read failed" (line ~160) | logs the exception class only; BigQuery replies go through the fixed `RestRequestIssuer` line | KEEP |
| `SqlFailureMessage` (2 calls), `SqlConnectionProbe`, `SqlReadOnlyTxn` | JDBC driver errors; SQL text and server messages, no parsed reply body | KEEP |
| `SqlPooledAccess` pool reset | logs the SQLSTATE only | KEEP |
| `DataSourceService` `triggerAutoRun failed` (2 calls) | service or database failure | KEEP |
| `DataSourceDeleteOps` race path | logs the SQLSTATE | KEEP |
| `SourceSampleService` encoding failure (`e.getMessage`) | `SampleRowJson.UnsupportedValue`, a type name | KEEP |
| `SourceService` cleanup, `SourceConfigEditService` warning clear (`e.getMessage`) | database failures | KEEP |
| `StoredObjectDeletionService`, `InlineSourceCleanup` (`describeFailure`) | cleanup failures, already summarised without a body | KEEP |

Not touched: a pekko-http exception can quote the request URI, and an `api_key` in a query string is part of it. No parsed reply is involved and
nothing here shows such a log line; it is a different class of leak, noted for triage and not fixed in this change.
