# HEL-587: Object-storage refresh semantics (re-read on schedule; newest-object mode)

## Description

Object-storage sources need a refresh story beyond "re-read the exact key." Two common modes: re-read the same object(s) (data changed in place), and "newest object under prefix" (a new dated export lands and should become the current data). This ticket defines and implements refresh for the GCS/S3 connectors, mirroring the upsert-DataType refresh pattern in `SourceService.refreshRest`/`refreshSql`.

## Scope

* `refresh` for object-storage sources: re-read the configured object/prefix and upsert the companion DataType (bump-version, like `SourceService.refresh*`), surfacing failures as `ServiceError` (not partial writes).
* A `refreshMode` config option: `same` (re-read the exact key/prefix union) and `newest` (resolve the lexicographically/last-modified newest object under the prefix and read that one). Document precedence + how it interacts with the glob-union mode.
* Coordinate with HEL-428 incremental sync: refresh here is full re-read/replace, NOT incremental append; document the boundary so the two don't conflict on the same source.

## Acceptance criteria

* `same`-mode refresh re-reads and upserts without duplicating the DataType; failure leaves prior data intact.
* `newest`-mode refresh selects the newest object under the prefix by the documented rule and reads only that object.
* Behavior is consistent for GCS and S3 via the SPI.
* Unit tests for both modes incl. no-new-object and empty-prefix cases.
* Backward-compatible: default mode reproduces the base connector's single-object re-read.

## Out of scope

* Incremental/append sync + dedupe (HEL-428).
* The scheduling trigger itself (owned by scheduled-runs work; this ticket provides the refresh operation it will call).

## Dependencies

Blocked by HEL-449 (SPI). Related to HEL-428, HEL-564, HEL-568, HEL-583. Parent: HEL-426.

## Comment (from HEL-568, 2026-12-23)

* "Companion DataType" in this body is stale. HEL-904 removed DataType. Map it onto today's connector pattern: `ObjectStoreClient`, plus the `gcs` and `s3` source kinds.
* HEL-564 (GCS) and HEL-568 (S3) read a single object and need only object-read permission (S3: `s3:GetObject`). Newest-object and prefix modes need listing, and on S3 that is ListObjectsV2, which needs `s3:ListBucket`. Say so in the source setup form and docs, since users' existing keys may not have it. The same applies to HEL-583.

## Reading of the stale parts (premise validation, 2026-12-25)

* "Upsert the companion DataType" is now "write the source's own `inferred_schema`" (`refreshGcs`, `refreshS3`); "without duplicating the DataType" is "the same source row, no second one".
* `same` mode is what main does today for one object and for a union. This ticket proves it and names it.

## Driver's additions

* If the listing bound means a newer file might be missed, the read fails with a clear error; it never reads an older file.
* One rule on every path: connection test, infer, create, refresh, preview, sample and run.
* The user can see which file was read. Both source flags stay off. No migration.
