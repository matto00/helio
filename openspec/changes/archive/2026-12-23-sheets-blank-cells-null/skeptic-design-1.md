## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 2b4ea63ee07ee109874fe93cad52d00b0d5b25a7 (artifacts uncommitted, change dir untracked).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/sheets-blank-cells-null/HEL-518`.

### What I verified (with evidence)

- **Sheets request uses UNFORMATTED_VALUE + header_row.** `GoogleSheetsSourceConfig.scala:34-37` sets
  `valueRenderOption=UNFORMATTED_VALUE`, `rootSelector=values`, `rowShape=HeaderRow`, `pagination=None`. Google's
  "blank interior cell is `""`, trailing blanks omitted" is external API behaviour; not verifiable offline, and it is
  consistent with the premise doc and the existing short-row tests. Accepted.
- **RestRowShape keeps `""`.** `RestRowShape.scala` `shaped`: `cells.lift(i).getOrElse(JsNull)`, no other mapping.
  Confirmed.
- **Inference types `""` as non-null string.** `SchemaInferenceEngine.scala:245-257` `inferJsonType(JsString(s))` ->
  `StringType` (not a timestamp); `fieldsOver` increments `presentNonNullCount` for any non-`JsNull`, and
  `widenJson(Integer, String)` -> `StringType`. So `[1,"",3]` -> non-nullable string. Confirmed.
- **Fix location reaches inference, preview and run.** `RestSchemaInference.fromPage` -> `RestRootSelector.read`;
  `RestApiConnectorDriver.scala:171` (`rowsForConfig`), `:275` (`bounded` with rowShape, run reads), `:318`
  (`toRowsEither` with rowShape). The only rowShape-less call (`:375`, paged) cannot be header_row (rowShape +
  pagination is a 400). All shaped paths go through `RestRowShape.shaped`. Confirmed.
- **refreshRest is the Sheets refresh path; no write on Left; in-place UPDATE.** `SourceRefreshPreviewOps.scala:21-70`:
  `RestSource` -> `refreshRest`; `Left` -> `SourceReadRefusal.connectorFailure` with no write; `Right` ->
  `dataSourceRepo.upsertInferredSchema` = `UPDATE ... SET inferred_schema, updated_at WHERE id` 
  (`DataSourceWriteOps.scala:147-157`). Confirmed.
- **Header-row bounds run before any row is built.** `headerRow` runs `bounded(headerCells, toBuild)` and `cellLists`
  in the `for` before `shaped` is mapped; D1 only swaps a value for the shared `JsNull` inside the existing per-cell
  map. D5 holds.
- **Spec delta.** MODIFIED "Header-row row shape" restates the live requirement (`openspec/specs/google-sheets-source/spec.md:88`)
  in full with all four existing scenarios kept. `openspec validate sheets-blank-cells-null --strict` -> `Change
  'sheets-blank-cells-null' is valid`.
- **No existing test pins a kept `""` cell** in RestRowShape*/GoogleSheets*/FeatureFlagSheets*/HeaderRowLimitRoutesSpec
  (`git grep -F '""'` hits are only config/id fixtures). Precedent supports the rule: CSV already reads a blank cell as
  null (HEL-1408, `SchemaInferenceEngine` CSV comments).
- **Scope / C1.** No task touches `GoogleSheetsSourceConfig`, the request builder, PATCH, inline roots or proposals; no
  migration; tab stays required. Every AC has a task (AC1 1.1/2.1/3.1, AC2 3.2, AC3 3.3/3.4, AC4 3.5/3.6, AC6 via
  `sheetsOnGate`, AC7 D5/3.7). `GoogleSheetsSourceFlowSpec` is 323 lines and not grown.

### Verdict: REFUTE

One internal contradiction that an implementer following the plan literally will hit as an un-greenable red test.

### Change Requests

1. **Say where "nullable" can be seen, and stop asking the refresh spec for it.**
   design.md D6 (Service bullet) asks `GoogleSheetsRefreshSpec` for "a blank interior cell gives a nullable integer
   field end to end", and tasks 1.2/2.1 expect that test to go red, then green after D1. A refresh can't show
   nullability for a REST/Sheets source:
   - `SchemaInferenceFacade.toSchemaFields` (`services/sources/SchemaInferenceFacade.scala:22-37`) builds
     `SchemaField(name, type)` with `nullable = None`. So `upsertInferredSchema` stores no nullability, and the
     `DataSource` that `refreshRest` returns carries none.
   - `DataSourceResponses.scala:204` renders a REST source's schema with `legacyNullable = false`. Every stored or
     refreshed Sheets field therefore reads `nullable: false` after the fix as well as before it.
   - Only the inference result (`InferredSchema`) and the create response's `inferredSchema`
     (`CreateSourceEnvelope.scala:100-109`, which uses `f.nullable`) report nullability.

   Revise design D6, tasks 1.2/2.1 and the AC mapping so that:
   - (a) The end-to-end refresh test asserts the stored and answered field **type** (`integer`, red today as `string`)
     and that the row value is `null`. Nullability is asserted at the inference layer (`RestRowShapeBlankCellsSpec`)
     and/or on the **create** response's `inferredSchema`.
   - (b) The design states that a REST/Sheets source's stored schema records no nullability. That is the existing
     HEL-1424 scoping (only CSV records it). Under C1 / read-side-only it stays unchanged here. Raise it to the
     orchestrator as follow-up triage if wanted; don't add it silently.

   As planned, a literal executor either ends up with a red test that D1 cannot turn green, or "fixes" it by changing
   the shared `toSchemaFields`/persistence write path, which is outside the restated scope.

### Non-blocking notes

- D3's "none exists outside Sheets" for REST `header_row` sources is an assertion about data that can't be checked
  here. The spec text states the rule on the shape, so the behaviour is documented either way. Consider wording it as
  "no known source".
- Task 3.6 partly duplicates the unit-level tab refusal (`GoogleSheetsShapeAndGuardSpec` "name the parameter in a
  refusal"). That's fine as a service-level "no source saved" guard, but keep it short.
- The Risks section notes that a pipeline reading such a column now sees `null`/numbers where it saw `""`. Make sure
  the README step-5 clause (task 2.2) states the `""` -> `null` rule plainly, since run reads change too.
