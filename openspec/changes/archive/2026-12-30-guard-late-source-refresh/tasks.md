## 1. Backend

- [x] 1.1 Add `ColumnSettings` (D2) in `infrastructure/persistence/sources`: the per-kind settings that do not shape columns, and the comparison
- [x] 1.2 Add sealed `ColumnsWrite` (`Stored`, `SettingsChanged(current)`, `NotFound`); make `upsertInferredSchema` take `readWith: DataSource`, lock, compare, then write (D1)
- [x] 1.3 Add `ColumnReadAnswer` (text and mapping, D4); use it in the REST, SQL, BigQuery, Snowflake, GCS, S3, Twitch refreshes; file refreshes keep their answer (D5)
- [x] 1.4 `CreateSourceEnvelope`: a refused save answers `fetchError` with the current source; `previous` takes the source to answer with (D4)
- [x] 1.5 `SourceConfigEditService`: take "reads again" for REST and SQL from `ColumnSettings` (D2); pass the new `previous`
- [x] 1.6 File creates pass the inserted source (D5)
- [x] 1.7 `helio-api-contract/SKILL.md`: the refresh `409` and the edit's `fetchError`, one line

## 2. Tests

- [x] 2.1 `LateSourceRefreshSpec` (exists, red): extend with the exact text and status, the answer's settings and columns, the rename and row-cap cases, the edit back, and no audit event for a refused refresh
- [x] 2.2 Repository spec: an uncommitted edit on another connection makes the write wait, then refuse (proved waiting through `pg_blocking_pids`, not a sleep)
- [x] 2.3 A late refresh through the service for `sql`, `gcs`, `s3`, `bigquery` and `snowflake`, each over its existing fixture, the edit written while the read is being answered
- [x] 2.4 `ColumnSettings` unit spec: every editable key of every kind, against the edit service's key lists
- [x] 2.5 A create whose source is edited during its first read
- [x] 2.6 Update the specs that call or override `upsertInferredSchema`
- [x] 2.7 Mutations, each red: no lock (`forUpdate` removed), no comparison, whole-config comparison, `current` replaced by the edit's own source
