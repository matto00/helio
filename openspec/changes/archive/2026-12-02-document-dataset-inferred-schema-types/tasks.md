## Standing Constraints

- [C1] Docs-only: no backend behaviour change, no migration; inferredSchema stays the materialized type (schema-inference spec :295/:337).

## 1. Repro

- [x] 1.1 Start lane servers (lane DB helio_hel1771, ANTHROPIC_API_KEY empty) and save the exact create bodies (with rows, rows: [])
- [x] 1.2 Record create-response, listed and declared types per column; persist body + table as run evidence

### Tests

## 2. Red

- [x] 2.1 Grep that every asserted phrase is absent from the base descriptions/schema today; record the result
- [x] 2.2 Add helio-mcp test asserting the note's distinctive phrases in the four listed descriptions and the schema description
- [x] 2.3 Run it red; commit the test with its red output as .txt (or keep as evidence if the hook refuses)

## 3. Docs

- [x] 3.1 Add the shared note constant `INFERRED_SCHEMA_TYPES_NOTE` to helio-mcp/src/tools/canonicalColumnTypes.ts
- [x] 3.2 Append it to get_workspace_context, list_data_sources, get_dataset_schema (read.ts) and create_data_source (write.ts)
- [x] 3.3 Add the sentence to schemas/sources/data-source.schema.json's description
- [x] 3.4 Regenerate any description golden through its own test, if one exists

## 4. Verify

- [x] 4.1 Test green; mutations (each of 4 tools; constant gutted to `materialized`; schema pointer removed) turn it red; record
- [x] 4.2 helio-mcp typecheck + full test suite; InferredSchemaSeamSpec, PagingSeamSpec, inferredSchemaSeam.test.ts green

## 5. Delivery (orchestrator)

- [x] 5.1 Close HEL-1942 as a duplicate of HEL-1771 with a comment
