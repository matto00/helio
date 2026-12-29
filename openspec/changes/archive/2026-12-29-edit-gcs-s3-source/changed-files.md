# Changed files

## Backend
- `backend/src/main/scala/com/helio/services/sources/SourceConfigEditService.scala` — plans and re-reads `gcs`/`s3` edits; takes both drivers
- `backend/src/main/scala/com/helio/services/sources/ObjectSourceConfigEdit.scala` — new: editable and fixed keys, changed keys judged on the stored form
- `backend/src/main/scala/com/helio/services/sources/ConfigMergePatch.scala` — new: the key check and overlay, moved out of the service
- `backend/src/main/scala/com/helio/services/sources/SourceConfigValidation.scala` — keyless `gcs`/`s3` rules shared by create and edit
- `backend/src/main/scala/com/helio/services/sources/SourceGcsOps.scala`, `SourceS3Ops.scala` — call the shared rules
- `backend/src/main/scala/com/helio/services/sources/CreateSourceEnvelope.scala` — `build` takes an optional `previous`
- `backend/src/main/scala/com/helio/services/sources/SourceService.scala` — passes the drivers to the edit service
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala`, `domain/connectors/SnowflakeMessages.scala`, `BigQueryConnectorDriver.scala`, `BigQueryReader.scala` — texts that advised editing a saved source
- `backend/src/main/scala/com/helio/domain/engine/FileSourceMessages.scala`, `EngineSourceLoadOps.scala` — query-source wording for the two nested-name refusals
- `backend/src/main/scala/com/helio/domain/connectors/README.md` — the credential-destination rule for editable object sources

## Contracts and helio-mcp
- `schemas/sources/patch-data-source-request.schema.json` — the object-source keys
- `.claude/skills/helio-api-contract/SKILL.md` — the edit route for `gcs`/`s3`
- `helio-mcp/src/tools/updateDataSource.ts`, `helio-mcp/README.md` — new keys, refusal note, description

## Frontend (`frontend/src/features/sources`)
- `editSettings/editObjectSettings.ts` (new), `editSettings/editSourceSettings.ts`, `useEditSourceSettings.ts`, `useRestSourceKind.ts` — object-source state and patch
- `ui/EditSourceSettingsObject.tsx` (new), `ui/EditSourceSettings.tsx`, `ui/SourceDetailPanel.tsx`, `ui/forms/ObjectPathFields.tsx` — the form and its place on the page
- `hooks/useSourcePreview.ts`, `state/sourceSamplesSlice.ts` — drop rows read before a saved edit

## Tests
- `services/sources/ObjectSourceConfigEditSpec`, `ObjectSourceKeyBoundSpec`, `ObjectSourceEditPipelineSpec`, `api/routes/sources/ObjectSourceConfigEditRoutesSpec` (new)
- `GcsSourceServiceSpec`, `S3SourceServiceSpec` (fixed-field refusal), `SourceReadLimitClassificationSpec`
- `ui/EditSourceSettingsObject.test.tsx` (new), `editSourceSettings.test.ts`, `sourceSamplesSlice.test.ts`, `updateDataSource.test.ts`

## Other write paths cannot carry a bucket (task 5.2)
- Refinement patch set: `PatchSetDataSourceNameOnlySpec` (a `config` or any key beside `name` is refused)
- helio-mcp: `updateDataSource.test.ts`, "refuses out-of-bounds and create-only config before any request"
- Rename: `UpdateDataSourceRequest` carries `name` only. Proposals create sources and never update one.

## Root cause
No defect fix: the edit was refused on purpose (`SourceConfigEditService`, "create a new source").

Evidence of the guards shown red on planted faults: `evidence/mutations-backend.txt`, `evidence/mutation-gcs-encode.txt`,
`evidence/mutations-frontend.txt`, `evidence/mutation-mcp.txt`.

## Run 2 (after merging main)
- `ObjectSourceKeyBoundSpec`: a one-file `objectKey` of `..` with `format: "csv"`. S3 refuses it before any request. GCS accepts it, the request
  collapses to the stored bucket itself (`/storage/v1/b/my-bucket/`) and the answer carries `fetchError`. Red on planted faults:
  `evidence/mutation-dotdot-format.txt`.

Full backend suites run for this change: 2.
1. The final code of run 1, in 10 shards: 16803 passed, 0 failed, 27 canceled.
2. `676a08afa`, because main was merged (HEL-2275, V177) and a test was added: 16886 passed, 1 failed, 27 canceled. Not rerun.

The failure is `SqlTlsPostgresSpec` "(host mismatch)", a file this change does not touch. The test reads `tlsCompleted` while the fake server's
thread may not have set it yet. A 500 ms delay planted before the set gives the same failure at the same line
(`evidence/probe-tls-race.txt`); the file was then restored. The test is not changed here.

## Every changed path

- `.claude/skills/helio-api-contract/SKILL.md`: described above
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryConnectorDriver.scala`: described above
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryReader.scala`: described above
- `backend/src/main/scala/com/helio/domain/connectors/README.md`: described above
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeMessages.scala`: described above
- `backend/src/main/scala/com/helio/domain/engine/EngineSourceLoadOps.scala`: described above
- `backend/src/main/scala/com/helio/domain/engine/FileSourceMessages.scala`: described above
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala`: described above
- `backend/src/main/scala/com/helio/services/sources/ConfigMergePatch.scala`: described above
- `backend/src/main/scala/com/helio/services/sources/CreateSourceEnvelope.scala`: described above
- `backend/src/main/scala/com/helio/services/sources/ObjectSourceConfigEdit.scala`: described above
- `backend/src/main/scala/com/helio/services/sources/SourceConfigEditService.scala`: described above
- `backend/src/main/scala/com/helio/services/sources/SourceConfigValidation.scala`: described above
- `backend/src/main/scala/com/helio/services/sources/SourceGcsOps.scala`: described above
- `backend/src/main/scala/com/helio/services/sources/SourceS3Ops.scala`: described above
- `backend/src/main/scala/com/helio/services/sources/SourceService.scala`: described above
- `backend/src/test/scala/com/helio/api/routes/sources/ObjectSourceConfigEditRoutesSpec.scala`: described above
- `backend/src/test/scala/com/helio/domain/engine/SourceReadLimitClassificationSpec.scala`: described above
- `backend/src/test/scala/com/helio/services/sources/GcsSourceServiceSpec.scala`: described above
- `backend/src/test/scala/com/helio/services/sources/ObjectSourceConfigEditSpec.scala`: described above
- `backend/src/test/scala/com/helio/services/sources/ObjectSourceEditPipelineSpec.scala`: described above
- `backend/src/test/scala/com/helio/services/sources/ObjectSourceKeyBoundSpec.scala`: described above
- `frontend/src/features/sources/editSettings/editObjectSettings.ts`: described above
- `frontend/src/features/sources/editSettings/editSourceSettings.test.ts`: described above
- `frontend/src/features/sources/editSettings/editSourceSettings.ts`: described above
- `frontend/src/features/sources/editSettings/useEditSourceSettings.ts`: described above
- `frontend/src/features/sources/editSettings/useRestSourceKind.ts`: described above
- `frontend/src/features/sources/hooks/useSourcePreview.ts`: described above
- `frontend/src/features/sources/state/sourceSamplesSlice.test.ts`: described above
- `frontend/src/features/sources/state/sourceSamplesSlice.ts`: described above
- `frontend/src/features/sources/ui/EditSourceSettings.tsx`: described above
- `frontend/src/features/sources/ui/EditSourceSettingsObject.test.tsx`: described above
- `frontend/src/features/sources/ui/EditSourceSettingsObject.tsx`: described above
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx`: described above
- `frontend/src/features/sources/ui/forms/ObjectPathFields.tsx`: described above
- `helio-mcp/README.md`: described above
- `helio-mcp/src/tools/updateDataSource.test.ts`: described above
- `helio-mcp/src/tools/updateDataSource.ts`: described above
- `schemas/sources/patch-data-source-request.schema.json`: described above
