# Changed files

- `backend/src/main/scala/com/helio/domain/connectors/ObjectPreviewRows.scala` — new: the shown rows of a one-object preview, classified over the schema's window, with its columns
- `backend/src/main/scala/com/helio/domain/connectors/ObjectStorageDriverCore.scala` — the single-object preview reads the inference window and goes through `ObjectPreviewRows`
- `backend/src/main/scala/com/helio/domain/connectors/ObjectRowUnion.scala` — `flatten` made `private[connectors]`
- `backend/src/main/scala/com/helio/domain/connectors/README.md` — preview columns of object-storage sources
- `backend/src/test/scala/com/helio/services/sources/ObjectPreviewColumnsSpec.scala` — new: preview, schema and run columns for both vendors in every mode, and the limits
- `backend/src/test/scala/com/helio/services/sources/ObjectSourceServiceFixture.scala` — exposes a run engine over the fixture's driver

## Root cause

- **Root cause:** `ObjectStorageDriverCore.preview` (domain layer) returned a single object's parsed rows without the shared flattening.
- **Probe:** `testOnly com.helio.services.sources.S3ObjectPreviewColumnsSpec com.helio.services.sources.GcsObjectPreviewColumnsSpec` before the fix.
- **Probe output:** `preview: Set("address", "id") was not equal to Set("address.city", "address.geo.lat", "id")`; whole run in `red-run.txt` (12 passed, 16 failed). After the fix: 28 passed, 0 failed.
