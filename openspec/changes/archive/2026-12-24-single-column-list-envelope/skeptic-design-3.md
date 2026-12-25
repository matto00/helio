## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed on HEAD c150c80cd8b7e280230e60391283bfe1d7315e38 (planning artifacts untracked). Paper review: no server, test or build was run.

### What I verified (with evidence)

- **The new `source-read-limits` delta is complete.** I extracted the live requirement from `openspec/specs/source-read-limits/spec.md` and diffed it against the delta. Every paragraph and scenario is present. The only differences are the byte-identity exception for the create envelope, four adjusted scenarios ("An ordinary wide reply", "A streamed response is byte-identical", "A save answers from what it wrote", the marker-shaped string) and one new scenario ("A streamed create envelope carries the list once"). Infer, refresh and the apply bodies stay byte-identical.
- **The `source-config-edit` delta** was diffed the same way: nothing is lost, and the three edits match D1.
- **`openspec validate single-column-list-envelope --strict`** prints "Change 'single-column-list-envelope' is valid".
- **No other live spec forbids the change.** I searched `openspec/specs` for byte-identity, "twice" and `inferredSchema`, and read the hits about source answers. One loose sentence is in the notes.
- **The envelope's six exits** are as design.md says: `SourceRoutes.scala` BigQuery, GCS and S3 answer `StatusCodes.Created -> resp`; SQL, REST and the config edit use `SchemaShells.created`.
- **D1 loses no data.** `CreateSourceEnvelope.answer` applies the field overrides to `inferredSchema.fields` too, so emptying the source copy drops no override. When the read or save fails, `inferredSchema` is `None` and the source keeps its list, which `PreviousListAnswerSpec` already pins.
- **The body stays streamed.** `SchemaHold.held` turns the `SchemaResponse` attribute into `HttpEntity.Default` with the counted length; a strict error answer closes the unit at once.
- **Deployed helio-mcp keeps working.** `git grep` at 152b27fdd, 95cec30cf, helio-mcp-v0.1.0 and HEAD: the mappings are `source: raw.source` and `inferredSchema: raw.inferredSchema ?? null`, and `raw.source.inferredSchema` is read nowhere.
- **Open branches.** `git diff main...<branch>` confirms the overlaps the merge section names. HEL-604 also edits `StoredSchemaReadSiteSpec.scala` (see notes).
- No migration is planned.

### Stated selection criterion

"Dropping the envelope's list would take the columns out of the field that a deployed helio-mcp documents to agents as the result of the read, and would leave `inferredSchema` as an object without its required `fields`. Dropping the source copy costs one client-side line in the web client, which ships with the backend."

### Prior change requests

- skeptic-design-1.md #1: "**Cover the BigQuery, GCS and S3 creates.** design.md Context bullet 1 is wrong, and D3 and task 2.1 rest on it. As planned, a successful create of any of these kinds still carries two copies. That fails the ticket's AC, contradicts the change's own spec delta ("The body of a `POST /api/sources` answer ... SHALL carry the source's column list at most once" and "SHALL be streamed with a `Content-Length`"), and produces bodies the new `if`/`then` in `create-source-response.schema.json` rejects."
  - "Correct the Context fact and state in D3 how these three branches (`SourceRoutes.scala:47, 55, 61`) apply the rule. Add a backend task for it, and add `SourceRoutes.scala` to the proposal's Impact." — RESOLVED (design.md Context bullet 1; D3 second paragraph; task 2.2; proposal Impact)
  - "If they are routed through `SchemaResponse`/`SchemaShells.created`, say that they must run inside `schemaHold`: `SchemaResponse.apply` returns an EMPTY strict entity plus an attribute that only `schemaHold` turns into a body (`SchemaHold.scala`). If another route is chosen, the spec delta's streaming sentence must match it." — RESOLVED (D3: "`SchemaResponse` must run inside `schemaHold`"; task 2.2)
- skeptic-design-1.md #2: "**Pin those kinds in the server-side proof.** Task 1.2 says only "`POST /api/sources` success", and the spec scenario only "a REST or SQL source", so the gap would pass every planned test. Task 1.3 would also give the GCS, S3 and BigQuery web clients a fixture shape their server does not send. Require a red-first route-level assertion on the raw JSON for each of BigQuery, GCS and S3 (`source.inferredSchema` is `[]`, `inferredSchema.fields` is full, the body validates against the schema). `S3SourceRoutesSpec` already drives a successful S3 create through the route. Widen the scenario to every kind `POST /api/sources` creates." — RESOLVED (task 1.2 "EACH of REST, SQL, BigQuery, GCS and S3 (red for each)"; D6 Server bullet; task 5.3's mutation; first scenario of the `fetch-error-envelope` delta)
- skeptic-design-1.md #3: "**Update the merge section for `SourceRoutes.scala`.** HEL-604 inserts its webhook branch directly after the S3 branch, next to the lines CR1 changes, and answers with the plain `StatusCodes.Created -> resp`. State the expected conflict and what the webhook branch should do after the merge." — RESOLVED (merge section, first HEL-604 bullet)
- skeptic-design-2.md #1: "**Add a `source-read-limits` delta. A live requirement forbids this change.** `openspec/specs/source-read-limits/spec.md`, requirement "REST schema inference charges its columns to the shared rows pool until its response is written" (line 717), says of a response that carries a column list: "its body SHALL be byte-identical to the body today's code writes for the same data". Its scenario "A streamed response is byte-identical" names this case: "WHEN a REST source ... is inferred, refreshed, created or edited, or applied in a proposal THEN the response body has the same bytes as the body today's code writes". After this change a created or edited body has different bytes by design. Archiving as planned would leave two live requirements that contradict each other. D5 says the spec deltas are the API contract and already fixes the same sentence in SKILL.md, but not here."
  - "Add `specs/source-read-limits/spec.md` with that requirement MODIFIED. Copy it whole, with every scenario. Except the create/config-edit envelope from the byte-identity sentence and from that scenario, and point to the once-only rule in `fetch-error-envelope`. Infer, refresh and the apply bodies stay byte-identical." — RESOLVED (the delta, checked by diff against the live requirement)
  - "Check three more scenarios of the same requirement and adjust them only where they become false for create or edit: "An ordinary wide reply" ("its response [is] the same as before"), "A save answers from what it wrote" ("the stored schema and the response are the same as before this change"), and "A user string shaped like the stream's marker"." — RESOLVED (all three adjusted in the delta)
  - "Add `source-read-limits` to the proposal's Modified Capabilities and to D5." — RESOLVED (proposal "Modified Capabilities", third bullet; D5)

### Criterion drift

Unchanged: D1's text is the same as the one rounds 1 and 2 recorded.

### Verdict: CONFIRM

### Non-blocking notes

- `source-read-limits`, requirement "Reading a source never loads its stored column list ...", says "A refresh or a config edit SHALL answer with the same column list as before." In context it is about the previous stored list, and the answer still carries the list, so it is not a contradiction.
- The merge section omits one overlap: HEL-604 also edits `StoredSchemaReadSiteSpec.scala`, where task 2.1 may change the pinned `SchemaShells.scala` count. Recount after the merge instead of taking either side.
- `SchemaJsonStreamSpec`'s heading "(BOTH arrays)" and its test name become false; rename them with the new expectation.
