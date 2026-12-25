## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed on HEAD c150c80cd8b7e280230e60391283bfe1d7315e38 (planning artifacts untracked). Paper review: no server, test or build was run.

### What I verified (with evidence)

- **The envelope's six exits.** `SourceRoutes.scala:47, 55, 61` answer `StatusCodes.Created -> resp`; `:70, :94` and `SourceConfigEditRoutes.scala:46` use `SchemaShells.created`. design.md Context now says exactly this. `createSourceResponseFormat` has no other writer in `backend/src/main`.
- **D3's hold claim is right.** `SchemaUnits.open` only constructs a `SchemaUnit`; its claim, per-user slot and backstop start in `openedWith`, which the BigQuery, GCS and S3 services never call. `remainingOpen` of a never-opened unit is the whole `MaxOpen`, so a slow create does not shorten the send deadline (60 s). `held` sets the entity with a `Content-Length` from the counting pass.
- **D3 placement.** `ProposalResolveOps.handleInlineCreated` reads the envelope in process, so emptying the list in the service would change the apply bodies.
- **Deployed helio-mcp.** At 152b27fdd, 95cec30cf, helio-mcp-v0.1.0 and HEAD, every create mapping is `source: raw.source`, `inferredSchema: raw.inferredSchema ?? null`; none reads `raw.source.inferredSchema`. Dropping the source copy keeps them working.
- **Web services.** All five create services and `patchSourceConfig` return `response.data` directly, so one helper fits (D4). `SourceDetailPanel.tsx:289` reads `.length` unguarded, which supports D2.
- **Tests can be written as planned.** `S3SourceRoutesSpec` drives a successful S3 create through the route; the BigQuery and GCS drivers have the overridable base and token seams (`apiBase`, `storageBase`, `accessToken`) for the same. Schema validation uses networknt 1.0.87.
- **Open branches.** Their diffs against main match the merge section, including HEL-604's branch after S3 and its import-line edit.
- **Existing specs.** I searched `openspec/specs` for statements about this body. `source-read-limits` contradicts the change (CR1). `stored-schema-nullability` does not: it covers CSV sources, which `POST /api/sources` does not create.
- No migration is planned.

### Stated selection criterion

"Dropping the envelope's list would take the columns out of the field that a deployed helio-mcp documents to agents as the result of the read, and would leave `inferredSchema` as an object without its required `fields`. Dropping the source copy costs one client-side line in the web client, which ships with the backend."

### Prior change requests

- skeptic-design-1.md #1: "**Cover the BigQuery, GCS and S3 creates.** design.md Context bullet 1 is wrong, and D3 and task 2.1 rest on it. As planned, a successful create of any of these kinds still carries two copies. That fails the ticket's AC, contradicts the change's own spec delta ("The body of a `POST /api/sources` answer ... SHALL carry the source's column list at most once" and "SHALL be streamed with a `Content-Length`"), and produces bodies the new `if`/`then` in `create-source-response.schema.json` rejects."
  - "Correct the Context fact and state in D3 how these three branches (`SourceRoutes.scala:47, 55, 61`) apply the rule. Add a backend task for it, and add `SourceRoutes.scala` to the proposal's Impact." — RESOLVED (design.md Context bullet 1; D3 second paragraph; task 2.2; proposal Impact names `SourceRoutes`)
  - "If they are routed through `SchemaResponse`/`SchemaShells.created`, say that they must run inside `schemaHold`: `SchemaResponse.apply` returns an EMPTY strict entity plus an attribute that only `schemaHold` turns into a body (`SchemaHold.scala`). If another route is chosen, the spec delta's streaming sentence must match it." — RESOLVED (D3: "`SchemaResponse` must run inside `schemaHold`"; task 2.2)
- skeptic-design-1.md #2: "**Pin those kinds in the server-side proof.** Task 1.2 says only "`POST /api/sources` success", and the spec scenario only "a REST or SQL source", so the gap would pass every planned test. Task 1.3 would also give the GCS, S3 and BigQuery web clients a fixture shape their server does not send. Require a red-first route-level assertion on the raw JSON for each of BigQuery, GCS and S3 (`source.inferredSchema` is `[]`, `inferredSchema.fields` is full, the body validates against the schema). `S3SourceRoutesSpec` already drives a successful S3 create through the route. Widen the scenario to every kind `POST /api/sources` creates." — RESOLVED (task 1.2 "EACH of REST, SQL, BigQuery, GCS and S3 (red for each)"; D6 Server bullet; mutation in 5.3; the widened first scenario of the `fetch-error-envelope` delta)
- skeptic-design-1.md #3: "**Update the merge section for `SourceRoutes.scala`.** HEL-604 inserts its webhook branch directly after the S3 branch, next to the lines CR1 changes, and answers with the plain `StatusCodes.Created -> resp`. State the expected conflict and what the webhook branch should do after the merge." — RESOLVED (design.md merge section, first HEL-604 bullet)

### Criterion drift

Unchanged: the text in D1 is the same as the one round 1 recorded.

### Verdict: REFUTE

One gap, missed in round 1. The design itself is sound; only a contract update is missing.

### Change Requests

1. **Add a `source-read-limits` delta. A live requirement forbids this change.** `openspec/specs/source-read-limits/spec.md`, requirement "REST schema inference charges its columns to the shared rows pool until its response is written" (line 717), says of a response that carries a column list: "its body SHALL be byte-identical to the body today's code writes for the same data". Its scenario "A streamed response is byte-identical" names this case: "WHEN a REST source ... is inferred, refreshed, created or edited, or applied in a proposal THEN the response body has the same bytes as the body today's code writes". After this change a created or edited body has different bytes by design. Archiving as planned would leave two live requirements that contradict each other. D5 says the spec deltas are the API contract and already fixes the same sentence in SKILL.md, but not here.
   - Add `specs/source-read-limits/spec.md` with that requirement MODIFIED. Copy it whole, with every scenario. Except the create/config-edit envelope from the byte-identity sentence and from that scenario, and point to the once-only rule in `fetch-error-envelope`. Infer, refresh and the apply bodies stay byte-identical.
   - Check three more scenarios of the same requirement and adjust them only where they become false for create or edit: "An ordinary wide reply" ("its response [is] the same as before"), "A save answers from what it wrote" ("the stored schema and the response are the same as before this change"), and "A user string shaped like the stream's marker".
   - Add `source-read-limits` to the proposal's Modified Capabilities and to D5.

### Non-blocking notes

- `SourceConfigEditRoutes.scala:44` has the same "carries the column list twice" comment as the two in `SourceRoutes.scala`, and the `SchemaShellBuilder` doc comment (`SchemaShells.scala:43`) says "BOTH arrays". Task 2.1 lists neither.
- Task 5.4 lacks a comma: "hel2235 hel527".
- `SchemaJsonStreamSpec` has a create case with a non-empty source list and a present but EMPTY envelope list. Under D1 both lists are then `[]`. That is consistent with "a present `inferredSchema` is the list"; keep the case with the new expectation.
