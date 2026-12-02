## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3 (change dir untracked; planning artifacts only).
The owner ruling (docs-only) is out of scope here and was not re-argued.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/document-dataset-inferred-schema/HEL-1771`.
- Backend premise: `PipelineRowJson.scala:111-134` `staticColumnRuntimeType` maps JsNumber->float, JsString->string,
  JsBoolean->boolean, mixed->string, no non-null cells->canonicalized declared type. Matches design Context and the
  Decision 5 expected repro table.
- Spec citations: `openspec/specs/schema-inference/spec.md:295` ("Static source schema reflects materialized values",
  including the "Column with no rows falls back to the declared type" scenario) and `:337` (declared-vs-runtime
  divergence kept). Both are real and say what the artifacts claim.
- Doc surfaces exist where claimed: `helio-mcp/src/tools/read.ts:101` (`list_data_sources`), `:305`
  (`get_dataset_schema`), `:322` (`get_workspace_context`); `helio-mcp/src/tools/write.ts:68` (`create_data_source`);
  top-level `description` of `schemas/sources/data-source.schema.json:5`. `grep materialized` over read.ts/write.ts
  finds nothing, so `materialized` is not yet present (it can go red).
- Test-pattern claims: `datasetTools.test.ts:289-306` does use `listTools()` + `find(name === "delete_data_source")`;
  `inferredSchemaSeam.test.ts:18,28` resolves `REPO_ROOT = path.resolve(__dirname, "../..")` and `readFileSync`s
  from it. Both patterns are real.
- `check-schema-drift.mjs:132` has a SKIP set, and the schema's own description says it is SKIP-listed.
- No exact-equality or snapshot pin on tool descriptions (`grep` for `description).toBe(`, `toEqual(`,
  `toMatchSnapshot` in helio-mcp/src: no hits). The `__golden__/workspaceContext.*.json` files only hold Output
  field descriptions (`"d"`, `"how many"`), not tool descriptions. Task 3.4 is a harmless no-op.
- The target spec `openspec/specs/mcp-data-source-tools/spec.md` exists, and the new requirement name does not
  collide with an existing one.
- The AC coverage map: AC1 (no behaviour change) -> C1 + task 4.2; AC2 (repro) -> tasks 1.1/1.2 + Decision 5;
  AC3 (five doc sites) -> tasks 3.1-3.3; AC4 (test, red first, mutations) -> tasks 2.x/4.1; **AC5 (close HEL-1942 at
  Delivery) -> no task and no mention in design/proposal.**

### Is the planned test discriminating? (the key question)

I checked whether each asserted phrase is absent from the current text. If a phrase is already present, it cannot go
red and so pins nothing:

| Surface | `materialized` | `get_dataset_schema` | `float` | `timestamp` | `/schema` |
|---|---|---|---|---|---|
| list_data_sources | absent | absent | absent | absent | n/a |
| get_workspace_context | absent | absent | absent | absent | n/a |
| create_data_source | absent | **already present** (write.ts "use `get_dataset_schema` afterward") | **already present** (`CANONICAL_COLUMN_TYPES_LIST` includes `float`, `timestamp`, canonicalColumnTypes.ts:11-23) | **already present** | n/a |
| get_dataset_schema | absent | n/a in practice | **already present** (same list) | **already present** | n/a |
| data-source.schema.json description | absent | n/a | n/a | n/a | **already present** ("`/preview`, `/rows`, `/schema`") |

So for `create_data_source`, `get_dataset_schema` and the JSON schema, the only phrase that can fail is
`materialized`. The designed mutation (delete the whole note) still goes red, but the test does not pin the part
the AC and the spec delta care about most: the pointer to where declared types live, and the integer->float /
timestamp->string statement. The JSON-schema sentence is written by hand, not taken from the shared constant. It
could say "materialized" and drop the `GET /api/data-sources/:id/schema` pointer, and the planned
`/schema` assertion would stay green. That is a vacuous assertion presented as a pin.

### Verdict: REFUTE

### Change Requests

1. **design.md Decision 3 / tasks.md 2.1: replace the vacuous `/schema` assertion.** The current
   `schemas/sources/data-source.schema.json` description already contains `/schema` (line 5, "`/preview`, `/rows`,
   `/schema`"). Assert a phrase that is absent today, for example the literal `GET /api/data-sources/:id/schema`
   (or `:id/schema`). Add a mutation that keeps the word `materialized` but removes only the declared-types
   pointer, and confirm it goes red.
2. **design.md Decision 2 / tasks.md 2.1, 4.1: choose tool-description phrases that are absent from every base
   description.** `float`, `timestamp` (from `CANONICAL_COLUMN_TYPES_LIST`) and `get_dataset_schema` are already in
   `create_data_source`, and `float`/`timestamp` are already in `get_dataset_schema`. For those tools they cannot
   fail. Assert distinctive substrings of the note instead, such as the integer->`float` / timestamp->`string`
   wording and `GET /api/data-sources/:id/schema` (or assert the listed description contains the exported constant
   AND separately assert the constant's key literals). Add to the recorded mutations: (a) gut the constant to just
   the word "materialized" (must go red), and (b) the existing remove-from-one-tool mutation for each of the four
   tools.
3. **tasks.md: cover AC5.** Add a task (or an explicit design/tasks line naming the owner, e.g. the orchestrator at
   Delivery) to close HEL-1942 as a duplicate of HEL-1771 with a comment. Today no artifact mentions it, so the AC
   is uncovered.

### Non-blocking notes

- `backend/src/test/scala/com/helio/api/protocols/PagingSeamSpec.scala:64` also compiles
  `sources/data-source.schema.json`, alongside `InferredSchemaSeamSpec.scala:79`. A description-only edit does not
  change validation, but task 4.2 should re-run both specs (not only InferredSchemaSeamSpec) because the file they
  compile changes.
- Consider also adding a `description` on the `inferredSchema` property (data-source.schema.json:165/200), where a
  reader of that field actually looks. The AC only requires the top-level description, so this is optional.
- Decision 1's note wording "an empty column lists its declared type" should say "canonicalized declared type" to
  match spec :295 exactly.
