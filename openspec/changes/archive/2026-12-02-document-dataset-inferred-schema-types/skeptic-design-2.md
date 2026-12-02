## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3 (change dir untracked; planning artifacts only). I did not
re-argue the owner's docs-only ruling.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/document-dataset-inferred-schema/HEL-1771`.
- Spec citations are real and say what the plan claims. `openspec/specs/schema-inference/spec.md:295` ("Static
  source schema reflects materialized values": number -> `float`, string -> `string`, no cells -> canonicalized
  declared type). `:337` (the declared-vs-runtime divergence is retained on purpose).
- Doc surfaces exist where the plan says. `helio-mcp/src/tools/read.ts` has `list_data_sources` (~101),
  `get_dataset_schema` (~306) and `get_workspace_context` (~322). `helio-mcp/src/tools/write.ts:68` has
  `create_data_source`. `schemas/sources/data-source.schema.json:5` holds the top-level `description`.
- Round-1 change requests:
  - CR1 (vacuous `/schema` on the JSON schema): fixed. Decision 3 now asserts `materialized` and
    `GET /api/data-sources/:id/schema`. I grepped and found neither in `data-source.schema.json`. Mutation (c)
    removes only the pointer.
  - CR2 (phrases that cannot go red): fixed for every tool. My greps over `helio-mcp/src/tools/*.ts` (non-test):
    - `materialized`: 0 hits.
    - `` `integer` column lists as `float` ``: 0 hits.
    - `` `timestamp` column lists as `string` ``: 0 hits.
    - `` `inferredSchema` `` (backticked): appears only in `create_rest_data_source` (write.ts:307) and
      `create_sql_data_source` (write.ts:365). It is absent from all four target tools. `get_workspace_context`
      has only the bare, unbackticked `inferredSchema`.
    - Mutation (b) (constant gutted to `materialized`) and the per-tool removal mutations are planned.
  - CR3 (AC5 uncovered): fixed. Decision 6 and task 5.1 have the orchestrator close HEL-1942 at Delivery.
- Each red claim, checked one by one:
  - For each of the four tools, removing the note leaves at least three asserted phrases absent, so the test goes
    red.
  - Gutting the constant to `materialized` drops the integer, timestamp and pointer phrases from three tools, so
    the test goes red.
  - Removing the JSON-schema pointer goes red (see CR1 above).
  - The test is discriminating.
- Test patterns are real:
  - `datasetTools.test.ts:289-306` uses `createServer` + `InMemoryTransport` + `listTools()` + `find(name)`.
  - `inferredSchemaSeam.test.ts:18` sets `REPO_ROOT = path.resolve(__dirname, "../..")` + `readFileSync`.
- No pin on description size or snapshot. A grep for `description.length`, `toMatchSnapshot` and
  `description).toBe(` in `helio-mcp/src` finds 0 hits, so task 3.4 is a likely no-op.
- Two specs compile `sources/data-source.schema.json`: `InferredSchemaSeamSpec.scala:79` and `PagingSeamSpec.scala:64`.
  Task 4.2 re-runs both.
- The spec delta targets the existing capability `openspec/specs/mcp-data-source-tools/spec.md`. Its new requirement
  name does not collide with the 15 existing requirement names.
- AC coverage:
  - AC1 (no behaviour change, seam unchanged): C1, Non-goals and task 4.2.
  - AC2 (saved-body live repro, rows and `rows: []`, three readings per column): Decision 5 and tasks 1.1-1.2.
  - AC3 (five doc sites): tasks 3.1-3.3.
  - AC4 (pinning test, red first, mutations): tasks 2.x and 4.1.
  - AC5 (close HEL-1942): task 5.1.
- No placeholders, contradictions or scope drift found. The plan touches no backend code and changes no wire shape.

### Verdict: CONFIRM

### Non-blocking notes

- **Decision 2's "absent from every base description today" is not true for one pairing.** The pointer literal
  `GET /api/data-sources/:id/schema` already appears in `get_dataset_schema`'s own description (read.ts:310,
  "Get a `dataset` source's declared schema (GET /api/data-sources/:id/schema)"). Task 2.1's grep will report this
  hit.
  - Expected handling: record the hit, and do not stop or reword around it.
  - For `get_dataset_schema` the pointer assertion pins nothing. The tool is itself the pointer target, so the
    existing text already meets the spec delta's "get_dataset_schema holds the declared types".
  - That tool's red signal comes from `materialized` and the integer and timestamp phrases, which are all absent.
  - A pointer removed from the shared constant is still caught on the other three tools.
- The Decision 1 note now says "canonicalized declared type" for the empty-column case, which matches spec :295.
- Optional: also put a `description` on the `inferredSchema` property itself (data-source.schema.json, per subtype),
  where a field-level reader looks. The AC does not require it.
