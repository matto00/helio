## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed on HEAD c150c80cd8b7e280230e60391283bfe1d7315e38 (planning artifacts untracked). Paper review: nothing was run.

### What I verified (with evidence)

- **"`SchemaShells.created` is the only writer of the envelope to the wire" is FALSE.** `backend/src/main/scala/com/helio/api/routes/sources/SourceRoutes.scala` has five create branches. Only SQL (:70) and REST (:94) use `SchemaResponse(..., SchemaShells.created(resp))`. BigQuery (:47-49), GCS (:55) and S3 (:61) return `StatusCodes.Created -> resp`, which is marshalled strictly by `createSourceResponseFormat`. All three services build the response with `CreateSourceEnvelope.build` (`SourceBigQueryOps`, `SourceGcsOps:62`, `SourceS3Ops:67`), whose success answer fills both `source.inferredSchema` and `inferredSchema.fields` (`CreateSourceEnvelope.answer`). So they send the list twice today and still would after this change.
- Which copy to drop (D1): sound. Across 152b27fdd, 95cec30cf, helio-mcp-v0.1.0 and HEAD, the helio-mcp create mapping is `source: raw.source`, `inferredSchema: raw.inferredSchema ?? null`; nothing reads `raw.source.inferredSchema`. `pagingNotice` comes from the envelope object. Dropping the source copy keeps deployed versions working.
- D2 (`[]`, not omitted): sound. `SourceDetailPanel.tsx:289` reads `.length` unguarded and `data-source.schema.json` requires the key.
- D3 placement: sound for the apply bodies. `ProposalResolveOps.handleInlineCreated` puts `csr.source` into `responseForClient`, so emptying in the service would break them.
- Web consumer rows: correct. `sourcesSlice.ts:331-336` stores the SQL and BigQuery create results; `finishCreate` dispatches `fetchSources()` at once; `EditSourceSettings` uses only `type` and the form rebase.
- The MODIFIED `source-config-edit` requirement keeps all existing text and scenarios (diffed against the current spec).
- Open branches: the described overlaps with HEL-583 and HEL-604 in `create-source-response.schema.json`, `apiTypes/sources.ts` and `SchemaShells.scala` match their diffs. HEL-604's edit of `SourceRoutes.scala` (a new branch directly after S3) is not mentioned.
- No migration is planned. For REST, SQL and config edit the body stays streamed.
- `prior-reports.sh`: `READY count=0`.

### Stated selection criterion

"Dropping the envelope's list would take the columns out of the field that a deployed helio-mcp documents to agents as the result of the read, and would leave `inferredSchema` as an object without its required `fields`. Dropping the source copy costs one client-side line in the web client, which ships with the backend."

### Verdict: REFUTE

### Change Requests

1. **Cover the BigQuery, GCS and S3 creates.** design.md Context bullet 1 is wrong, and D3 and task 2.1 rest on it. As planned, a successful create of any of these kinds still carries two copies. That fails the ticket's AC, contradicts the change's own spec delta ("The body of a `POST /api/sources` answer ... SHALL carry the source's column list at most once" and "SHALL be streamed with a `Content-Length`"), and produces bodies the new `if`/`then` in `create-source-response.schema.json` rejects.
   - Correct the Context fact and state in D3 how these three branches (`SourceRoutes.scala:47, 55, 61`) apply the rule. Add a backend task for it, and add `SourceRoutes.scala` to the proposal's Impact.
   - If they are routed through `SchemaResponse`/`SchemaShells.created`, say that they must run inside `schemaHold`: `SchemaResponse.apply` returns an EMPTY strict entity plus an attribute that only `schemaHold` turns into a body (`SchemaHold.scala`). If another route is chosen, the spec delta's streaming sentence must match it.
2. **Pin those kinds in the server-side proof.** Task 1.2 says only "`POST /api/sources` success", and the spec scenario only "a REST or SQL source", so the gap would pass every planned test. Task 1.3 would also give the GCS, S3 and BigQuery web clients a fixture shape their server does not send. Require a red-first route-level assertion on the raw JSON for each of BigQuery, GCS and S3 (`source.inferredSchema` is `[]`, `inferredSchema.fields` is full, the body validates against the schema). `S3SourceRoutesSpec` already drives a successful S3 create through the route. Widen the scenario to every kind `POST /api/sources` creates.
3. **Update the merge section for `SourceRoutes.scala`.** HEL-604 inserts its webhook branch directly after the S3 branch, next to the lines CR1 changes, and answers with the plain `StatusCodes.Created -> resp`. State the expected conflict and what the webhook branch should do after the merge.

### Non-blocking notes

- `StoredSchemaReadSiteSpec` pins an exact count of 5 matching lines for `SchemaShells.scala`; rewriting `created` may change it. Update the count deliberately if so.
- The comments at `SourceRoutes.scala:67` and `:91` ("the response carries the column list twice") become false; update them with the `created` doc comment.
- `SchemaJsonStreamSpec`'s marker-shaped-name test also compares a `created` envelope with a non-empty source list against plain `compactPrint`, so it needs the new expectation as well as the "BOTH arrays" case.
