# Changed files

## Code

- `backend/src/main/scala/com/helio/domain/connectors/SqlRowReader.scala` - a float or numeric value that is not finite is read as null (HEL-2328)
- `backend/src/main/scala/com/helio/domain/connectors/README.md` - the two rules
- `frontend/src/features/sources/services/dataSourceService.ts` - `fetchRestPreview` turns a null row into an empty row (HEL-2329)

## Tests

- `backend/src/test/scala/com/helio/domain/connectors/SqlNonFiniteNumberSpec.scala` - new: the ten non-finite cases on a real PostgreSQL, preview, schema and run
- `backend/src/test/scala/com/helio/services/sources/RestPreviewColumnsSpec.scala` - three guards: a null item is a counted row
- `backend/src/test/scala/com/helio/testkit/EmptyClusterList.scala` - lists the new spec (it uses `startEmpty`)
- `frontend/src/features/sources/services/dataSourceService.test.ts` - the null-row normalisation
- `frontend/src/features/sources/ui/SourceDetailPanel.nullItem.test.tsx` - new: the source page with the real service and hook; a separate file because the existing panel tests mock the whole service

## Change folder

- `openspec/changes/read-odd-source-values/.openspec.yaml`
- `openspec/changes/read-odd-source-values/changed-files.md`
- `openspec/changes/read-odd-source-values/design.md`
- `openspec/changes/read-odd-source-values/mutations.md`
- `openspec/changes/read-odd-source-values/proposal.md`
- `openspec/changes/read-odd-source-values/skeptic-design-1.md`
- `openspec/changes/read-odd-source-values/skeptic-design-2.md`
- `openspec/changes/read-odd-source-values/tasks.md`
- `openspec/changes/read-odd-source-values/ticket.md`
- `openspec/changes/read-odd-source-values/workflow-state.md`
- `openspec/changes/read-odd-source-values/specs/rest-api-connector/spec.md`
- `openspec/changes/read-odd-source-values/specs/sql-database-connector/spec.md`
- `openspec/changes/read-odd-source-values/evidence/green-backend.txt`
- `openspec/changes/read-odd-source-values/evidence/green-frontend.txt`
- `openspec/changes/read-odd-source-values/evidence/mut-drop-null.txt`
- `openspec/changes/read-odd-source-values/evidence/mut-empty-row.txt`
- `openspec/changes/read-odd-source-values/evidence/planning-probe-page.txt`
- `openspec/changes/read-odd-source-values/evidence/planning-probe-postgres.txt`
- `openspec/changes/read-odd-source-values/evidence/red-backend.txt`
- `openspec/changes/read-odd-source-values/evidence/red-frontend.txt`

## Root causes (probe-confirmed)

- HEL-2328, SQL row loop: `JsNumber(BigDecimal(rs.getDouble(i)))` throws for a value that is not finite. Probe: `evidence/red-backend.txt` (10 cases, `Left("SQL execution failed")`).
- HEL-2329, source page: `fetchRestPreview` passed a `null` row to `useSourcePreview`, whose `Object.keys(row)` throws while rendering. Probe: `evidence/red-frontend.txt` (`TypeError ... useSourcePreview.ts:125`).
