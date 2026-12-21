## Why

The GCS (HEL-564) and S3 (HEL-568) connectors will hand helio raw object bytes. Nothing turns bytes plus a format into
rows for CSV, JSON, NDJSON and Parquet, so each connector would grow its own parser. One shared layer, built first,
keeps them on one parse path and one set of limits.

## What Changes

- New backend parse layer `services/sources/formats/`: format detection (explicit `format` over the key's extension)
  and `parse(bytes, format): Either[String, Vector[JsValue]]`, one JSON object per row. `Left` is a curated message for
  the fetch-error envelope.
- It reuses the run-path CSV loader (moved, unchanged, to a shared `CsvRowParser`), `fromJson`'s row selection,
  `DataSourceCsvSupport`'s UTF-8 check and the REST path's JSON value count.
- Parquet uses `parquet-hadoop`, which Spark already brings: no new dependency. It is decoded in a short-lived child JVM
  with its own heap, stack, time and output limits and an empty environment (owner ruling), so a hostile file cannot
  harm the server.
- **Deploy change:** backend container memory rises from 2 GiB to 3 GiB to hold the child; the server's heap stays
  1,536 MB (`MaxRAMPercentage` 75 -> 50).
- The connectors README names the layer and its caller contract.

## Capabilities

### New Capabilities

- `object-storage-format-parse`: format detection and bounded bytes-to-rows parsing for CSV, JSON, NDJSON and Parquet.

### Modified Capabilities

- `container-jvm-memory`: heap percentages.
- `source-read-limits`: container memory value, and a check that memory and percentage stay in step.

## Impact

- Backend: the new package, `EngineFileParseOps`, `SchemaInferenceEngine`, `JsonValueScan` visibility, `build.sbt`.
- Deploy and CI: `Dockerfile`, `cd-backend.yml`, `infra/deploy-backend.sh`, `check-cloud-run-cpu.mjs`, `ci.yml`, docs.
- No API, schema, UI or migration change.

## Non-goals

- GCS/S3 read and auth, glob multi-file union, any UI, a registry kind or transport.
- Compressed objects (`.gz`), Avro, ORC, XLSX; streaming the run path (HEL-1257).
