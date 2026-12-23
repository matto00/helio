## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 2b4ea63ee07ee109874fe93cad52d00b0d5b25a7 (the change dir is untracked; the artifacts were read from disk).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/sheets-blank-cells-null/HEL-518`.
Read before judging: lane-brief.md (C1 to C13), premise-validation.md, and skeptic-design-1.md (round 1 REFUTE, CR1).

### Round 1 CR1: resolved, not just reworded

CR1 said refresh cannot show nullability for a REST or Sheets source. I re-checked that against the live tree, then
checked each revised artifact against it.

- `SchemaInferenceFacade.toSchemaFields` (`services/sources/SchemaInferenceFacade.scala:22-37`) builds
  `SchemaField(name, type)` with no nullability. Refresh (`SourceRefreshPreviewOps.refreshRest`) writes those fields
  through `upsertInferredSchema`. Confirmed.
- The create response reports nullability: `CreateSourceEnvelope.buildRest` builds
  `InferredFieldResponse(..., f.nullable)` from the inference result, at `CreateSourceEnvelope.scala` around line 100.
  A Sheets create takes this path: `SourceService.scala:334` calls `CreateSourceEnvelope.buildRest`, and the existing
  `GoogleSheetsSourceFlowSpec:174` already reads `created.inferredSchema`. Confirmed.
- Changes in the revised artifacts:
  - design D3a now says the stored schema records no nullability for REST or Sheets, that this stays unchanged under C1,
    and that it is a follow-up candidate raised through triage.
  - D6 asserts nullability only at the inference layer and on the create `inferredSchema`. The refresh and stored
    fields are asserted by type (`integer`).
  - Task 1.2 now asks for: create `inferredSchema` `integer` and nullable, refreshed or stored type `integer`, and the
    preview value `null`.
  - Task 2.3 forbids changing `toSchemaFields`, `DataSourceResponses` or any persistence path, and checks it with
    `git diff --stat`.
  - Ticket AC1 now says where nullability is asserted.
- Can every assertion in 1.2 go red today and green after D1 alone?
  - **Create type and nullable.** Today `""` is a non-null `StringType` (`SchemaInferenceEngine.inferJsonType`), and
    `widenJson(Integer, String)` gives `StringType`. So the field is red today as `string`, non-nullable. After D1, a
    `JsNull` is skipped in the join, and `nullable = presentNonNullCount < objects.size` is true. So the field becomes
    `integer`, nullable (`SchemaInferenceEngine.scala` around lines 200-225).
  - **Refresh type.** The type is projected through `DataFieldType.asString` (`IntegerType => "integer"`,
    `model.scala:124`). It is red today as `string` and green after D1.
  - **Preview value.** `previewRest` reads through `rowsForConfig`, which uses the shaped rows, then
    `JsonFlattener.flattenJsObject`. That function keeps every leaf, so a `JsNull` survives as `null`
    (`JsonFlattener.scala:297-314`). It is red today as `""`.
  - Nothing in 1.2 needs a persistence change. CR1 is genuinely resolved.

### Other checks (with evidence)

- **The defect is real, and the fix is in the right place.** `RestRowShape.shaped` is
  `cells.lift(i).getOrElse(JsNull)`, with no `""` mapping (`RestRowShape.scala:77-80`). Every bound in `headerRow` and
  `bounded` runs in the `for` before `shaped` is mapped, so D5 holds: one value swap inside an existing per-cell map,
  with no new allocation.
- **One seam feeds all three reads.** `RestSchemaInference.fromPage` calls `RestRootSelector.read`, then
  `inferSchemaFromRows`, which reaches `fieldsOver`. Preview uses `rowsForConfig`. Round 1 already traced the run
  reads through `bounded`. So D1 reaches inference, preview and run, and the README step-5 statement (task 2.2) is
  accurate.
- **The mixed-type parity guard (3.2) is meaningful.** Header-row rows and REST row objects reach the same
  `fieldsOver`. Expected green, and labelled as a guard.
- **Empty-range refresh (3.5).** Create already returns an empty schema with no error when Google omits `values`
  (`GoogleSheetsSourceFlowSpec:189-192`). Refresh runs the same `inferSchema`, then `upsertInferredSchema`, so storing
  an empty schema follows. Matches the owner's ruling.
- **Feature flag.** `FeatureFlagTestSupport.sheetsOnGate` exists and is used by existing Sheets specs
  (`FeatureFlagSheetsRunSpec:87` and route specs). AC6 is satisfiable without a bypass.
- **Scope and C1.**
  - No task touches `GoogleSheetsSourceConfig`, the request builder, PATCH, inline roots, proposals or a migration.
  - The tab stays required.
  - `GoogleSheetsSourceFlowSpec` is 323 lines and is not grown.
  - Both new spec files are planned under 400 lines.
- **AC to task coverage.**

  | AC | Covered by |
  |----|------------|
  | AC1 | 1.1, 1.2, 2.1, 3.1 |
  | AC2 | 3.2 |
  | AC3 | 3.3, 3.4 (with a mutation) |
  | AC4 | 3.5, 3.6 |
  | AC5 | D3 / Risks, and the no-`rowShape` guard in 3.1 |
  | AC6 | `sheetsOnGate` |
  | AC7 | D5, 3.7 |

  No AC is left uncovered, and no task goes beyond the restated scope.
- **Spec delta.**
  - `npx --no-install openspec validate sheets-blank-cells-null --strict` gives `Change 'sheets-blank-cells-null' is
    valid`.
  - The MODIFIED "Header-row row shape" keeps the existing scenarios and adds "Blank cell inside a row" and
    "Mixed-type column".
  - Its "inferred ... nullable" wording applies to inference, which is consistent with D3a.
  - The ADDED "Sheets source refresh" promises nothing about stored nullability.
- **No placeholders.** There are no TODO or TBD markers, and every task has a verify clause.

### Verdict: CONFIRM

### Non-blocking notes

- `RestRowShape`'s class scaladoc (`RestRowShape.scala:12-15`) says "A missing trailing cell in a row is `null`" and
  "Cells keep their JSON type". After D1 it should also mention the `""` to `null` rule. Task 2.1 does not mention it,
  so the executor should update the scaladoc together with the README line (2.2).
- Task 1.2 asks for both service-level and unit-level red runs. Keep the two `.txt` red outputs separate, so each one
  shows its own `string` / `""` failure.
- D3a's follow-up candidate (REST and Sheets stored schemas record no nullability) should reach the orchestrator as
  triage, as the design says. It must not be filed by the executor.
