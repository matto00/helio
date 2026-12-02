## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 42b7a143d56f0028db888c067187bfab73022c78. The only change from main is the untracked change dir.

### What I verified (with evidence)

- **Round-1 CR 1 (seam envelope) is resolved.**
  - Design Decision 4 now requires the exact route body: a route-level request, or `PagedResult(items.map(DataSourceResponse.fromDomain), total, offset, limit)` serialised through `PaginationProtocol`.
  - It explicitly forbids copying `PagingSeamSpec.scala:61`'s `DataSourcesResponse(...)`.
  - It requires the `items`/`total`/`offset`/`limit` keys.
  - It limits the helio-mcp test to placeholder substitution only, with no added keys or reshaping.
  - Task 2.1 and standing constraint C1 repeat this.
  - I re-checked the ground truth:
    - `DataSourceRoutes.scala:141` completes exactly that `PagedResult`.
    - `PaginationProtocol` `pagedResultFormat` writes `{items,total,offset,limit}`.
    - `PagingSeamSpec.scala:61` is the `{items}`-only `DataSourcesResponse` construction.
    - `PagingSeamSpec`'s `errors()` validates any body that has `items` item by item, so schema validation still works on the paged body.
- **Round-1 CR 2 (probe types and gate branches) is resolved.**
  - Decision 1 now names 8 separate create attempts, with `static` probed and recorded separately from `dataset`. This matches the ticket AC and task 1.1.
  - The gate now defines every outcome:
    - all array: helio-mcp fix;
    - object, absent or other: ESCALATION;
    - nothing created: ESCALATION.
  - Task 1.2 covers both ESCALATION branches.
- **Defect premise still holds in source.**
  - `helio-mcp/src/types.ts:121` declares `inferredSchema?: InferredSchemaResponse`, and its doc comment at :118-120 cites the wrong type.
  - `context.ts:761` reads `s.inferredSchema?.fields ?? []`.
  - `context.ts:756` reads `sourcesPage.total`. This confirms the paged envelope matters to the consumer.
- **Consumer audit scope.**
  - The audit now covers `helio-mcp/e2e` as well as `helio-mcp/src`, so the round-1 non-blocking note is folded in.
  - I grepped both. The `src` hits are `context`, `context.test`, `types`, `server`, `helioApi`, `contextBudgetFixture`, `tools/read`, `tools/write`, `restPaginationSeam.test` and `queryParamsOrdering.test`.
  - The only `e2e` hit is `connector-authoring.ts:247-264`, which reads only the create envelope.
  - The only read of a listed source's `inferredSchema` is `context.ts:761`, as the design states.
- **ACs are covered.**
  - Probe of each type: tasks 1.1 and 1.2.
  - Fix the wrong side, with goldens consistent: tasks 4.2 and 4.3. The plan expects goldens to stay byte-identical.
  - Seam test over a backend-generated, non-empty fixture: tasks 2.1 and 4.1. Red-first and mutations: task 4.5.
  - Before/after evidence, concise and full: tasks 1.3 and 4.6.
- **Seam test is not vacuous.**
  - The new fixture holds non-empty schemas, at least two fields of different `dataType`s, and covers csv and dataset.
  - The assertions are derived from the fixture, plus an explicit non-empty assertion.
  - On unfixed code `.fields` of an array is `undefined`, so the read yields `[]` and the test goes red.
- **Public-contract escalation is preserved.** A backend or schema fix is gated behind ESCALATION, which matches the driver constraint.
- **Create/infer path is protected.** `InferredSchemaResponse` stays the envelope type, and task 4.4 asserts the `helioApi.ts` diff is empty.
- **The spec delta is consistent with `context.ts`.** Full mode outputs `{name, type: dataType}` and concise mode outputs `inferredSchemaFieldCount`.

### Verdict: CONFIRM

### Non-blocking notes

- Design Decision 6 has a garbled sentence: "Redact nothing sensitive is expected". The intent (no PATs or env in the evidence) is clear from lane constraint C1.
- Task 4.5's mutation "drop `.map` type mapping" is loosely worded. The executor should name the exact mutation applied in the transcript, for example mapping `type` from `name` instead of `dataType`.
- The rest_api, sql, pdf and image creates may fail locally (egress guard, no warehouse, upload). Decision 1 already requires recording these verbatim, and the evaluator should check that each one carries an exact error rather than a summary.
- Carried over from round 1, still out of scope: `PagingSeamSpec`'s `source-list-*.json` fixtures carry the non-wire `{items}` envelope. This is a follow-up candidate for the orchestrator to triage.
