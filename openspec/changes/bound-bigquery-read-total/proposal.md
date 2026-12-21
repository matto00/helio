## Why

A BigQuery read keeps every page it fetches and counts nothing until the last one arrives. One source with large cells
can fill the backend's heap for every user. This must land before the first release with BigQuery.

## What Changes

- A BigQuery read (pipeline run, sample, preview, schema inference; query mode and table mode) stops with a clear
  read-limit message once the data it holds passes 192 MB, the limit a SQL read already has.
- Each row is counted against the read's limit and the shared source-rows pool before it is kept, so the pool sees the
  memory while pages arrive.
- Each reply (a page, the schema, a dry run) goes through the reservations REST reads already use: its body is reserved
  before the request, its density is checked before it is parsed, and the parsed page is reserved until its rows are
  counted.
- Schema inference takes a claim on the shared rows pool, as SQL inference does.
- A page over the 8 MiB page limit is reported as a read limit with advice that fits BigQuery.
- Everything counted is given back on success, error and deadline, and the held rows are dropped at the deadline.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `bigquery-connector`: adds a total size limit per read, shared-pool accounting while pages arrive, and page bounds.

## Impact

Backend only: `BigQueryConnectorDriver`, `BigQueryReader`, two small new files beside them, `SourceReadLimits`,
`SourceBigQueryOps` and the `/infer` and `/test` route lines, the connectors README and the API-contract skill. No API
shape, schema or migration change.

## Non-goals

- Column and row shaping limits (HEL-2203), colliding keys on plain REST (HEL-2212), editing BigQuery sources (HEL-2209).
- Asking BigQuery for smaller pages when a page is over the page limit.
- Changing any REST or SQL limit.
