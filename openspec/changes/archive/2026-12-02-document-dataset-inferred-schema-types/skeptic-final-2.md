## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `f8318183bbf7d64eafece5a39bcab04d58cc161b`. I resolved the base live: `resolve-review-base.sh` exited 0 and returned `7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3`. Docs-only scope (owner ruling) was taken as given.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=task/document-dataset-inferred-schema/HEL-1771`.

- **Changed files.** Outside the change dir, the diff touches only these files:
  - `helio-mcp/src/tools/{canonicalColumnTypes,read,write}.ts`
  - `helio-mcp/src/tools/inferredSchemaNote.test.ts` (new)
  - `schemas/sources/data-source.schema.json` (one `description` string)

- **No behaviour change; HEL-1940 seam untouched.** `git diff --stat <base>...HEAD -- backend frontend shared-test-fixtures helio-mcp/src/inferredSchemaSeam.test.ts` is empty.

- **Every statement checked against the code.** I traced each claim in the note to the backend:
  - **Dataset, declared `integer` with values lists as `float`.** `DatasetRowValidator.scala:69` only admits a `JsNumber` for `IntegerType`. `PipelineRowJson.staticColumnRuntimeType` (`PipelineRowJson.scala:120-134`) maps `JsNumber` to `float`.
  - **Dataset, declared `timestamp` with values lists as `string`.** The validator only admits a `JsString` for `TimestampType` (`:72`), and that maps to `string`.
  - **Dataset, empty column lists its declared type.** When there are no non-null cells, the declared type is used (canonicalized).
  - **Holds on every write path, not only at create.** `staticColumnRuntimeType` is called from:
    - `DataSourceService.validateStatic:1464` (create)
    - `DataSourceRepository` `newDatasetSourceAction:567`, `insertAppendedRowsAction:727`, `replaceRowsAction:891`, `recomputeAfterMutation:1016` and `persistMigrationAction:1231`
    - So the "once the column holds values" wording stays true after an append to a dataset created with `rows: []`.
  - **The spec agrees.** This matches `schema-inference/spec.md:295`.
  - **REST/SQL: inferred `integer` materializes as a Double, `timestamp` as a string.**
    - The SQL driver encodes integer JDBC types as `JsNumber` and other non-numeric, non-boolean types via `getString` as `JsString` (`SqlConnectorDriver.scala:197-209`).
    - Its schema comes from `SchemaInferenceEngine.inferSchemaFromRows` over those JSON rows (`:250`).
    - The engine materializes rows through `jsValueToAny`, which turns every `JsNumber` into a Double (`PipelineRowJson.scala:61`).
    - This matches `schema-inference/spec.md:337`.
  - **CSV, text, pdf and image** are left unclaimed, as the code comment says.
  - **The schema JSON description** now scopes the claim to `dataset` (`StaticSourceResponse`) and carries the JSON/REST/SQL caveat. This resolves round-1 CR1 and CR2.

- **Delta spec (round-1 CR3).** `specs/mcp-data-source-tools/spec.md` is now dataset-scoped, carries the JSON/REST/SQL caveat, and forbids `get_dataset_schema` from pointing at itself. It no longer contradicts `schema-inference/spec.md:337`.

- **Pinning test discriminates. I re-ran mutations myself.** The edits were transient and restored with `git checkout`; `git status` was clean afterwards. Output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1771/skeptic-final-2-*.txt`.
  - **Baseline:** `inferredSchemaNote.test.ts` + `inferredSchemaSeam.test.ts` gave 2 suites, 9/9 passed, exit 0.
  - **M1** (dropped `${INFERRED_SCHEMA_TYPES_NOTE}` from `create_data_source` in `write.ts`): exit 1. `create_data_source` failed; 1 failed, 4 passed.
  - **M2** (put back the round-1 universal lead, "a source's `inferredSchema` reports"): exit 1. `get_workspace_context`, `list_data_sources` and `create_data_source` failed; 3 failed, 2 passed. The test therefore also guards against a return of the round-1 defect.
  - The test reads the real `listTools()` output, not the constant. `mutations.txt` records 12 more mutations, all red.

- **Live repro evidence supports the table.** I parsed the files in `/home/matt/Development/helio/.concertino/runs/HEL-1771/evidence/.concertino/scratch/HEL-1771/`:
  - `body-rows.json` declares integer, timestamp, boolean, string and float, with 2 rows.
  - The `create-rows.json` inferredSchema and the `hel1771-rows` item in `list.json` both read float, string, boolean, string, float.
  - The `create-empty.json` inferredSchema and the `hel1771-empty` item both read integer, timestamp, boolean, string, float.
  - `schema-rows.json` and `schema-empty.json` both show the declared types.
  - This matches `repro-evidence.md` row for row. The evidence rests on content, not on mtimes.

- **File length (Fix-in-PR rule).** Line counts, base to head:

  | File | Base | Head |
  |---|---|---|
  | `write.ts` | 1189 | 1189 (did not grow) |
  | `read.ts` | 362 | 369 |
  | `canonicalColumnTypes.ts` | 23 | 46 |
  | test | new | 68 |
  | schema JSON | 347 | 347 |

  No file crosses ~400 lines for the first time.

- **UI.** There is no `frontend/**` change, and the schema edit is a description string that no view renders, so I started no servers.

### Verdict: CONFIRM

### Non-blocking notes

- The phrase "JSON, REST or SQL source" mirrors the spec heading at :337. No source kind is literally named "JSON" (the response subtypes are csv, rest, sql, static/dataset, text, pdf and image), so the "JSON" is mildly redundant. It is not false.
- For `get_dataset_schema`, the `"`dataset` source"` assertion is also satisfied by other text in that tool's own description, so M2 did not turn that case red. The other three tools catch a universalized lead, so this is not a gap that matters.
- No gate defect: no evidence I relied on depends on mtime ordering.
