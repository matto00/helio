## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `81957eab013f67e021a35503b094ce6a82eddfc2`. Base resolved live: `resolve-review-base.sh` exited 0 and returned `7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3`.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/document-dataset-inferred-schema/HEL-1771`.
- **No behaviour change:** `git diff <base>...HEAD --stat -- backend frontend shared-test-fixtures helio-mcp/src/inferredSchemaSeam.test.ts` is empty. The code diff only touches `helio-mcp/src/tools/{canonicalColumnTypes,read,write}.ts`, a new test, and one JSON-schema `description` string.
- **HEL-1940 seam untouched and green:** `npx jest helio-mcp/src/tools/inferredSchemaNote.test.ts helio-mcp/src/inferredSchemaSeam.test.ts helio-mcp/src/tools/datasetTools.test.ts` (root jest config, 3 workers) gave 3 suites / 21 tests passed. `npm --prefix helio-mcp run typecheck` exited 0.
- **File length (Fix-in-PR):** `write.ts` has 1189 lines at base and 1189 at HEAD, so it did not grow. `read.ts` went from 362 to 365 lines, `canonicalColumnTypes.ts` is 34 lines, and the new test is 62 lines. Nothing crossed ~400 lines.
- **Pinning test discriminates:** I grepped the base text. `materialized` / `column lists as` have 0 hits in base `read.ts`, `write.ts` and `canonicalColumnTypes.ts`. `materialized` / `GET /api/data-sources/:id/schema` have 0 hits in base `data-source.schema.json`. The test reads the real `listTools()` output. In `mutations.txt`, each of the 12 mutation runs turns red (lines 7–86 show 1 or 4 failing). I did not re-run the mutations myself, because I do not modify code. They are credible given the base-absence grep.
- **Live repro evidence supports the table:** I read the saved files in `/home/matt/Development/helio/.concertino/runs/HEL-1771/evidence/.concertino/scratch/HEL-1771/`.
  - `body-rows.json` / `body-empty.json` declare integer/timestamp/boolean/string/float columns.
  - `create-rows.json` and the matching `list.json` item show `n_int float, occurred_at string, flag boolean, label string, amount float`.
  - `create-empty.json` and its list item show the declared types.
  - `schema-*.json` show the declared types.
  - All of this matches `repro-evidence.md`.
- **Dataset half of the note matches the code:** `PipelineRowJson.staticColumnRuntimeType` (`PipelineRowJson.scala:120`) maps JsNumber to float and JsString to string. A column with no non-null cells gets its declared type. That matches spec `schema-inference/spec.md:295`.
- **Non-dataset half of the note does NOT match (see CR1):**
  - `SchemaInferenceEngine.scala:219-226` reports a whole JSON number as `IntegerType` and an ISO string as `TimestampType`. `model.scala:438` serializes `IntegerType` as `"integer"`.
  - `PipelineRowJson.scala:54-62` (`jsValueToAny`) materializes every JsNumber as a Double. The comment there cites the spec's "Declared-vs-runtime type divergence on the JSON, REST and SQL paths".
  - `schema-inference/spec.md:337` says the same thing outright: "a column inferred `integer` materializes as a `Double`, and a column inferred `timestamp` materializes as a `String`".
  - So for REST/SQL/JSON sources, `inferredSchema` is the **inferred** type and differs from the materialized runtime type. The HEL-1940 seam fixture itself lists a CSV source with `units: integer`.
- **UI:** no `frontend/**` change. The schema edit is a description string that no UI renders, so I started no servers.

### Verdict: REFUTE

### Change Requests

1. **The note makes a false universal claim for non-dataset sources. Scope it to dataset sources.**
   - `helio-mcp/src/tools/canonicalColumnTypes.ts:31` opens with "a source's `inferredSchema` reports each column's materialized (runtime) type, not the declared one". This sentence is appended to `list_data_sources` and `get_workspace_context`, which list **every** source kind.
   - For a REST/SQL/JSON source, `inferredSchema` lists `integer`/`timestamp`, but those columns materialize as Double/String (`schema-inference/spec.md:337`; `PipelineRowJson.scala:61`; `SchemaInferenceEngine.scala:221,225`).
   - An agent reading the new text would trust a REST source's `integer` as the runtime type, which is exactly the misreading spec :337 documents. This ticket exists to remove agent-facing type misinformation; this sentence adds a new one.
   - Fix: make the leading clause dataset-specific, e.g. "for a `dataset` source, `inferredSchema` reports each column's materialized (runtime) type, not its declared one — a declared `integer` column lists as `float` ...".
   - Optionally add the spec :337 caveat for REST/SQL/JSON sources: their `inferredSchema` is the inferred type, and an inferred `integer` materializes as a number (Double), `timestamp` as a string.
   - Keep the asserted phrases (`` `inferredSchema` ``, `materialized`, the two "column lists as" phrases, the pointer) so the pinning test still holds.
2. **Same defect in the contract description.** `schemas/sources/data-source.schema.json:5` says "every `inferredSchema` field type is the materialized (runtime) type, not the declared one". The schema is a union of all 7 source subtypes, so for REST/SQL this contradicts spec :337. Scope it to `dataset` (`StaticSourceResponse`) the same way as CR1.
3. **Bring the delta spec in line.** `openspec/changes/document-dataset-inferred-schema-types/specs/mcp-data-source-tools/spec.md` requires the descriptions to state that "a source's `inferredSchema` reports each column's materialized (runtime) type" without qualification. Reword it to the dataset-scoped statement so the archived spec does not contradict `schema-inference/spec.md:337`.

These fixes stay inside the owner's docs-only ruling: no behaviour change, and the AC wording ("`inferredSchema` = the materialized type; declared types are in `get_dataset_schema`") is still met. That AC describes dataset sources, since `get_dataset_schema` only serves datasets.

### Non-blocking notes

- `get_dataset_schema`'s own description now ends with "Declared types come from get_dataset_schema" (self-reference). That is harmless, but a tool-specific phrasing would read better.
- `evaluation-2.md` is untracked in the worktree (`git status`: `?? .../evaluation-2.md`).
- No gate defect: none of the evidence relies on mtime ordering.
