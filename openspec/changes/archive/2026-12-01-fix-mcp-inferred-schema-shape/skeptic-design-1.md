## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 42b7a143d56f0028db888c067187bfab73022c78 (the change dir is untracked, so this is main plus the planning artifacts).

### What I verified (with evidence)

- **Backend list item shape is an array.** `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala:73`
  (trait `def inferredSchema: Vector[InferredFieldResponse]`), with variants at :83/:98/:112/:123/:135/:147/:159 and `fromDomain` at
  :455-515. `InferredSchemaResponse {fields, pagingNotice}` (:270) is used only by the create envelope (:252). The design's
  "Context" section is accurate on this point.
- **The helio-mcp defect is real in source.** `helio-mcp/src/types.ts:121` declares `inferredSchema?: InferredSchemaResponse`, and the
  doc comment at :118-120 cites the wrong Scala type. `helio-mcp/src/context.ts:761` reads `s.inferredSchema?.fields ?? []`.
- **Consumer audit (my own grep of `inferredSchema` across helio-mcp).** The only read of a LISTED source's `inferredSchema` is
  `context.ts:761`. The other hits are:
  - create-envelope reads: `helioApi.ts:110,753,755,788` and `types.ts:985`. These are correctly typed as the envelope and stay untouched.
  - `RawCreateSourceResponse.source` and `CreateSourceResult.source` are typed `DataSourceResponse`. The type change makes their
    `inferredSchema` an array, which is what the backend sends (the envelope's `source` is `fromDomain`). Nothing reads `.source.inferredSchema`.
  - Pass-through or description strings only: `tools/read.ts`, `tools/write.ts`, `server.ts`.
  - Tests: `context.test.ts:90,759` and `contextBudgetFixture.ts:361` hand-write `{fields}` (the design names both). `restPaginationSeam.test.ts` and
    `queryParamsOrdering.test.ts` mock the create envelope, which is correctly an object or null.
  - Outside `src`: `helio-mcp/e2e/connector-authoring.ts:247-264` reads the create envelope's top-level `inferredSchema` only, so it is unaffected.
  - I found no consumer the design misses.
- **Create/infer path is protected.** Decision 2 and task 4.4 keep `InferredSchemaResponse` as the envelope type and require
  `git diff --stat helio-mcp/src/helioApi.ts` to be empty. This is sound. The type change alone forces no `helioApi.ts` edit.
- **Probe gating.** All-array means a helio-mcp fix. Any object means ESCALATION before implementation, as the driver's public-contract
  constraint requires. Task 1.2 enforces "no implementation commit before an answer". Sound, apart from the gaps in CR 2.
- **Seam non-vacuity (helio-mcp half).** The test is derived from a non-empty backend fixture and carries an explicit non-empty assertion.
  Mutations (task 4.5) cover: revert to `.fields`, empty fixture, drop the map. On unfixed code, `.fields` of an array is `undefined`, so the
  read yields `[]` and the test is red. That is genuinely failable.
- **The seam fixture envelope is not the wire. This is the defect.** Decision 4 says to use "the exact `DataSourcesResponse` +
  `DataSourceResponse.fromDomain` path the route uses". The route does not use `DataSourcesResponse`:
  - `backend/src/main/scala/com/helio/api/routes/sources/DataSourceRoutes.scala:141` completes
    `PagedResult(result.items.map(DataSourceResponse.fromDomain), result.total, result.offset, result.limit)`.
  - That is serialised by `PaginationProtocol.scala:30-37` as `{items, total, offset, limit}`.
  - `DataSourcesResponse` (`DataSourceProtocol.scala:164`, `{items}` only) is used by no main-code route. The only reference in
    `backend/src/test` is `PagingSeamSpec.scala:61`, which is the pattern the design tells the implementer to copy.
  - helio-mcp's `buildWorkspaceContext` reads `sourcesPage.total` (`context.ts:756`, and `:398` for truncation) from a `Paged<T>`
    (`types.ts:16-21`). A `{items}`-only fixture is therefore not what `listDataSources` receives. The helio-mcp test would either feed
    `total: undefined` into `counts.dataSources` and the truncation check, or need an in-test synthesis of `total`. The second option is
    exactly the "hand-written" transform the ticket's seam AC forbids.
- **Spec delta.** It adds one requirement under `mcp-data-source-tools`. It does not collide with any existing requirement: I grepped
  `openspec/specs/*/spec.md` for `inferredSchema.fields`, `FieldCount` and `workspace`.

### Verdict: REFUTE

### Change Requests

1. **Fix the seam fixture's envelope (design.md Decision 4, tasks.md 2.1).** State that the backend seam spec produces the body
   exactly as the `GET /api/data-sources` route does: either
   - a route-level request, or
   - `PagedResult(items.map(DataSourceResponse.fromDomain), total, offset, limit)` serialised through `PaginationProtocol`'s paged format
     (`DataSourceRoutes.scala:141`).

   Explicitly do NOT copy `PagingSeamSpec`'s `DataSourcesResponse(...)` construction (`PagingSeamSpec.scala:61`), which no route emits.
   The helio-mcp seam test must then feed the fixture to `listDataSources` or `buildWorkspaceContext` unmodified, with placeholder
   substitution only and no added `total`, `offset` or `limit`. Add an acceptance check that the fixture has
   `total`/`offset`/`limit` keys. The existing schema validation (`errors()` iterates `items`) still works on a paged body.

2. **Reconcile the probe's type list and outcomes (design.md Decision 1 vs tasks.md 1.1).**
   - The ticket and task 1.1 say 8 types ("all 8 types"). Decision 1 lists 7, folding "static/dataset" together.
   - Specify that `static` is probed as its own create attempt, since HEL-1073 renamed it to `dataset` and it may be accepted as an alias
     or rejected. Its result, or its exact error, is recorded separately from `dataset`.
   - Decision 1's gate only names "all array" and "any object". Also state what an `absent` key or a non-array, non-object value does.
     Recommended: treat it as a contract disagreement and ESCALATE like "object", since the schema marks the field required.
   - Without this, the gate has an undefined branch.

### Non-blocking notes

- Extend Decision 3's audit scope from `helio-mcp/src` to include `helio-mcp/e2e`. I checked `connector-authoring.ts`: it is
  envelope-only and fine, but the recorded audit should say so.
- The new requirement describes `get_workspace_context` behaviour. A workspace-context capability (for example
  `mcp-concise-response-modes` or `workspace-context-agent-section`) arguably fits better than `mcp-data-source-tools`. Not blocking.
- `PagingSeamSpec`'s own `source-list-*.json` fixtures carry the same non-wire `{items}` envelope. That is pre-existing (HEL-1901) and out of
  scope here, but worth reporting to the orchestrator as a follow-up candidate.
