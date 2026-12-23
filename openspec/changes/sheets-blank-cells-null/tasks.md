## Standing Constraints

- [C1] Read side only: no change to GoogleSheetsSourceConfig, the Sheets request builder or any write path (HEL-2227 owns them); tab stays required

### Tests (red first)

- [x] 1.1 Write `RestRowShapeBlankCellsSpec` (blank interior `""` -> null, nullable integer inference) and run it red; verify the failing run is saved verbatim as `.txt` and committed before any main-code change
- [x] 1.2 Write `GoogleSheetsRefreshSpec` with the end-to-end blank-cell case (create response `inferredSchema` field `integer` + nullable; refreshed/stored field type `integer`, not nullability; preview row value `null`) and run it red with the same evidence rule; verify the red run shows `string` / `""`

### Backend

- [x] 2.1 In `RestRowShape.shaped`, map a row cell equal to `JsString("")` to `JsNull`, and state the rule in the class comment (lines 12-15); verify 1.1 and 1.2 blank-cell tests turn green
- [x] 2.2 Update `domain/connectors/README.md` Sheets worked example step 5: state plainly that a `""` row cell reads as `null` in inference, preview AND run reads; verify by reading the diff
- [x] 2.3 Do NOT change `SchemaInferenceFacade.toSchemaFields`, `DataSourceResponses` or any persistence path (design D3a); verify `git diff --stat` touches only RestRowShape.scala and README.md under src/main

### Tests (guards for already-met criteria)

- [x] 3.1 In `RestRowShapeBlankCellsSpec`: whitespace kept, ragged + trailing padding, all-blank row, header `""` still refused, no-`rowShape` source keeps `""`; verify green and mutation-checked (revert 2.1 -> blank tests fail)
- [x] 3.2 In `RestRowShapeBlankCellsSpec`: mixed `1,"two",3` header-row column infers equal to REST-objects inference of the same values; verify green
- [x] 3.3 In `GoogleSheetsRefreshSpec`: refresh replaces `inferred_schema` in place with one source row; verify green
- [x] 3.4 In `GoogleSheetsRefreshSpec`: a failed refresh read leaves the stored schema unchanged and answers a curated error; verify green and mutation-checked (write before the read check -> test fails)
- [x] 3.5 In `GoogleSheetsRefreshSpec`: refresh of a range with no `values` stores an empty schema with no error; verify green
- [x] 3.6 In `GoogleSheetsRefreshSpec`: omitted and blank `tab` on create are `400` naming `tab`, no source saved; verify green
- [x] 3.7 Run the full existing Sheets/header-row specs (GoogleSheets*, RestRowShape*, HeaderRowLimitRoutesSpec, FeatureFlagSheets*) green; verify every new/changed file is under 400 lines
