## Context

See proposal.md (Why). Premise validation: `.concertino/runs/HEL-518/evidence/premise-validation.md`.

- `GoogleSheetsSourceConfig.normalize` derives a Sheets source's request with `rowShape = header_row` and
  `valueRenderOption=UNFORMATTED_VALUE`. With that option Google sends a blank cell inside a row as `""` and omits
  trailing blank cells.
- `RestRowShape.shaped` builds each row as a `VectorMap` from the header names: `cells.lift(i).getOrElse(JsNull)`.
  A trailing blank becomes `null`; an interior `""` stays `JsString("")`.
- `SchemaInferenceEngine.inferJsonType` types `JsString("")` as a non-null `StringType`, so `[1, "", 3]` promotes to a
  non-nullable string. The same shaped rows feed inference, preview and run reads (`RestRootSelector.bounded`), so the
  fix in one place reaches all three.
- Refresh: `SourceRefreshPreviewOps.refreshRest` calls `connector.inferSchema`; on `Left` it returns
  `SourceReadRefusal.connectorFailure` before any write; on `Right` it calls `dataSourceRepo.upsertInferredSchema`
  (an UPDATE of the source row's `inferred_schema`). No companion DataType exists (HEL-904).

## Goals / Non-Goals

Goals: blank interior cells read as `null` for `header_row` rows; pin the already-correct behaviours with tests.
Non-goals: see proposal.md. Standing constraint C1: read side only, no change to `GoogleSheetsSourceConfig`, the
request builder, or any write path (HEL-2227); the tab stays required.

## Decisions

**D1. Map `""` to `null` inside `RestRowShape.shaped`, per cell, at build time.**
In the existing `VectorMap.from(...)` map, a cell equal to `JsString("")` yields `JsNull`. Alternatives rejected:
(a) changing `SchemaInferenceEngine` to treat `""` as null: it is the shared facade (HEL-473) and would change REST,
JSON and every other path, including REST sources whose `""` is a real value; (b) a Sheets-only post-pass over the
rows: a second traversal and allocation of every row, and it would not reach run reads that call the same seam;
(c) bespoke coercion in the connector, which the ticket forbids.

**D2. Only the exact empty string.** Whitespace-only text is a value a user typed; Google does not send it for a blank
cell. A formula that returns `""` also reads as `null`; in a spreadsheet it is indistinguishable from blank, which is
the intended meaning.

**D3. Scope is the `header_row` shape, not "Sheets connectors".** Only `GoogleSheetsSourceConfig` sets `header_row`
today, but a REST source may set it too (spec: Header-row row shape). The rule is a property of the tabular shape
(a table cell with nothing in it), so it is stated on the shape. A source without `rowShape` is untouched, `""` kept.

**D3a. Stored schema records no nullability for REST/Sheets, unchanged.** `SchemaInferenceFacade.toSchemaFields`
stores `nullable = None` and `DataSourceResponses` renders a REST source's schema with `legacyNullable = false`; only
CSV records nullability (HEL-1424). So a refreshed or stored Sheets field never shows `nullable: true`, before or after
this change. Changing that is the shared persistence/write path, outside C1; it is not done here (candidate follow-up,
raised through triage). This change's visible effect on a stored/refreshed schema is the field TYPE.

**D4. Header cells unchanged.** A blank header cell is still refused ("The header cell N is empty").

**D5. No new allocation and no bound bypass.** The mapping is a constant-time check inside the existing per-cell map;
it builds nothing new (it replaces one value with the shared `JsNull`). Every header-row bound in `RestRowShape.bounded`
(column count, name length, duplicates, same-hash names (HEL-2212), columns x rows-to-build cells, name text) still
runs before any row is built, and padding already counts in the cells product. HEL-2215's column-list memory budget
is upstream of shaping and unchanged.

**D6. Tests, split by layer, each new file well under 400 lines.**
- Unit: a new `RestRowShapeBlankCellsSpec` (domain/connectors) over `RestRootSelector.bounded`/`RestRowShape.rows`:
  interior `""`, whitespace kept, ragged and trailing, an all-blank row, header `""` still refused, a source without
  `rowShape` keeps `""`; and inference parity through `RestRootSelector.read` + `SchemaInferenceEngine.inferSchemaFromRows`
  (exactly what `RestSchemaInference.fromPage` runs for every REST source):
  blank-interior numeric column is nullable integer; mixed `1,"two",3` header-row column equals the REST-objects
  inference of the same values.
- Service: a new `GoogleSheetsRefreshSpec` (services/sources) with the Sheets stub server and feature flag on
  (`FeatureFlagTestSupport.sheetsOnGate`, as `GoogleSheetsSourceFlowSpec` does): refresh replaces the schema in place
  with one source row, failed read keeps the prior schema, emptied range stores an empty schema, omitted/blank tab is a
  `400` naming `tab` (short; a service-level "no source saved" guard), and a blank interior cell gives an `integer`
  field (today `string`) end to end on create and refresh, with the row value `null` on preview. Nullability is
  asserted only where it is reported: the inference result (`RestRowShapeBlankCellsSpec`) and the create response's
  `inferredSchema` (`CreateSourceEnvelope`). Shared stub setup is
  extracted only if needed to keep both files under 400 lines; `GoogleSheetsSourceFlowSpec` (323 lines) is not grown.
- Red first: the blank-cell unit and service tests are committed failing (raw runner output as `.txt`) before D1.

## Risks / Trade-offs

- [A stored schema typed `string` for a column with blanks changes to its real type on next refresh] → this is the fix;
  pipelines reading that column see numbers instead of `""`. Sheets is flag-off for every tier (HEL-2216), so no
  production source exists yet.
- [A REST `header_row` source that relied on `""`] → no known source sets `header_row` outside Sheets (only
  `GoogleSheetsSourceConfig` sets it in code); the rule is stated on the shape in the spec either way.

## Migration Plan

None. No schema, no data migration; rollback is a revert.

## Planner Notes

- Self-approved: D1 location (RestRowShape) and D3 (rule on the shape), within the owner's restated scope.
- Owner rulings 2026-12-23: proceed-with-restated-scope; empty-range refresh replaces with empty.
- README worked example line 5 gets one clause for the blank-cell rule.
