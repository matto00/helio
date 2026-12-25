## Context

See proposal.md and ticket.md. Facts verified on base c150c80cd:

- The envelope reaches the wire from six places. Three go through `SchemaShells.created` (`backend/src/main/scala/com/helio/api/routes/SchemaShells.scala:94`) and are streamed: the SQL and REST creates (`SourceRoutes.scala:70, 94`) and the config edit (`SourceConfigEditRoutes.scala:46`). Three answer `StatusCodes.Created -> resp`, marshalled whole by the plain JSON format, and carry the list twice as well: the BigQuery, GCS and S3 creates (`SourceRoutes.scala:47, 55, 61`). All six get their value from `CreateSourceEnvelope` or `SourceConfigEditService`.
- The same `CreateSourceResponse` is also read in process: `ProposalResolveOps.handleInlineCreated` puts `csr.source`, with its list, into the `sources[]` of the apply bodies. Those bodies carry the list once.
- The two copies are not equal. `source.inferredSchema` is projected from the stored `SchemaField`s (`displayName` = `name`; `nullable` false for REST and SQL). `inferredSchema.fields` has the inferred `displayName` and `nullable`.

Consumers:

| Consumer | `source.inferredSchema` | `inferredSchema.fields` |
| --- | --- | --- |
| Web client: `createSqlSource` / `createBigQuerySource` thunks store `source` in the slice (`SourceDetailPanel`, `usePipelineDraftFrames` read its list) | yes, until the `fetchSources()` that `finishCreate` dispatches at once replaces it | no |
| Web client: REST, GCS, S3, Sheets forms, config edit | no (only `id`, `name`, `type`, `config`; then `fetchSources()`) | no |
| helio-mcp create tools and `update_data_source`, every version since the first hosted one (152b27fdd), and npm `helio-mcp-v0.1.0` | relayed inside `source`, never read | relayed; `null` is the documented "the read failed" signal; `pagingNotice` is read from the same object |
| Assistant and proposal apply | in process, not over this wire | no |

## Goals / Non-Goals

Goals: one list on the wire; every deployed helio-mcp keeps working; the body stays streamed.

Non-Goals: the shape of any other response; reducing the in-memory copy (HEL-2215's charges are left as they are); a helio-mcp behaviour change or deploy; reconciling the two projections of `displayName` and `nullable`.

## Decisions

**D1. Keep `inferredSchema.fields`; empty `source.inferredSchema` when the envelope is present.** Dropping the envelope's list would take the columns out of the field that a deployed helio-mcp documents to agents as the result of the read, and would leave `inferredSchema` as an object without its required `fields`. Dropping the source copy costs one client-side line in the web client, which ships with the backend. When `inferredSchema` is absent the source's list is the only copy and stays.

**D2. `[]`, not an omitted key.** `data-source.schema.json` requires `inferredSchema`, and a browser tab loaded before the release evaluates `source.inferredSchema.length`. An omitted key would crash that tab; `[]` shows an empty schema until the `fetchSources()` that follows each create. The rule is unambiguous on the wire: a present `inferredSchema` is the list.

**D3. The change is made in `SchemaShells.created`, not in `CreateSourceEnvelope`.** Emptying the list in the service would also empty the apply bodies' `sources[]` (see Context), which carry it once and must not change. In `created`, the source is written with an empty list and gets a marker only when `r.inferredSchema` is `None`. The envelope's list stays a splice, so the body is still streamed and `Content-Length` still comes from the counting pass. At most one marker exists per response.

The BigQuery, GCS and S3 creates move to the same path: `schemaHold(schemaUnits, user.id.value) { _ => ... SchemaResponse(StatusCodes.Created, SchemaShells.created(resp)) }`. `SchemaResponse` must run inside `schemaHold`, which turns its attribute into the body (outside it the body is empty). These services take no schema unit, so the hold's lazily opened unit is never charged and no new refusal can occur; the one new effect is the 60 s send deadline every other list-carrying response already has. A single private helper in `SourceRoutes` holds the `SchemaResponse(Created, SchemaShells.created(...))` step, so a create branch has one way to answer. `createSourceResponseFormat` stays: the shell is built from it, and no route marshals the envelope with it directly any more.

**D4. The web client restores the list in the service layer.** One helper in a new file `frontend/src/features/sources/services/createEnvelope.ts`, used by the REST, SQL, BigQuery, GCS and S3 create services and by `patchSourceConfig`: when the answer has `inferredSchema` and `source.inferredSchema` is empty, return the answer with `source.inferredSchema` set to `inferredSchema.fields`; otherwise return it unchanged (an older backend during a rollback still sends the source copy, which wins). Consequence, accepted: between a SQL or BigQuery create and the refetch, `nullable` is the inferred value where the old copy said the stored one. The refetch settles it as before.

**D5. The contract states and enforces the rule.** `create-source-response.schema.json` gets the rule in its description and an `if`/`then`: `inferredSchema` present implies `source.inferredSchema` has `maxItems: 0`. `data-source.schema.json` is unchanged. There is no OpenAPI file in this repo; the `openspec/specs` deltas are that contract, including `source-read-limits`, whose HEL-2215 requirement demanded byte-identical create and config-edit bodies; infer, refresh and the apply bodies stay byte-identical. SKILL.md: the config-PATCH entry's envelope sentence and the HEL-2215 "byte-identical to before" sentence.

**D6. Proof.**
- Server: `SchemaJsonStreamSpec` compares the streamed envelope with `compactPrint` of the same value with the source list emptied when the envelope is present. `SourceConfigEditRoutesSpec` regenerates `response-change-endpoint.json` through the production routes and validates it against the JSON schema; route cases on the raw JSON body pin a successful create of every kind that infers: REST, SQL, BigQuery, GCS and S3 (`source.inferredSchema` is `[]`, `inferredSchema.fields` is full, the body validates against the schema, a `Content-Length` is set).
- Client: `sourceConfigEditService.test.ts` reads the same fixture, and a create test uses the same envelope. helio-mcp's `updateDataSource.test.ts` reads it too and asserts that the tool result still holds the columns.
- Deployed helio-mcp: a one-off probe runs the `HelioApi` of 152b27fdd, 95cec30cf, `helio-mcp-v0.1.0` and the base commit, each in a detached worktree under the lane scratch directory, against a loopback server that answers the new and the old fixture. Which commit is deployed is not readable from here, so the probe covers the first hosted version, the last recorded one, the published one and today's; the mapping code did not change shape between them. The output is evidence, not a committed test.
- Bytes: `contentLength` of the envelope before and after, on a list of 656,710 columns with 10,721,855 name characters (the Sleeper shape from HEL-2215's measurements), written to `measurements.md`.

## Risks / Trade-offs

- An agent reading only `source.inferredSchema` from a deployed helio-mcp result sees `[]`. The sibling `inferredSchema.fields` is the documented field and is in the same result. Accepted.
- A third-party client that reads the source copy from a create answer loses it. The API has no external contract beyond these files; the rule is documented.
- Release order: none needed. Old web client with new backend: D2. New web client with old backend: D4.

## Merge with the two open branches

- HEL-583: `create-source-response.schema.json`. It adds `readNotice` inside `inferredSchema.properties`; this change edits `description` and appends `if`/`then` after the top-level `additionalProperties`. Keep both. Its edit of `helio-mcp/src/apiTypes/sources.ts` is in `InferredSchemaResponse`; ours is the comment on `CreateSourceResult`. Its `CreateSourceEnvelope.scala` and `DataSourceProtocol.scala` edits do not meet this change.
- HEL-604: `SourceRoutes.scala`. It inserts a webhook branch directly after the S3 branch and edits the request import line; expect a conflict around the S3 branch. Keep our S3 branch and their webhook branch. The webhook create answers with no `inferredSchema` and an empty list, so its plain `StatusCodes.Created -> resp` is already correct on the wire; whichever branch merges second routes it through the helper, so that every create answers one way.
- HEL-604: `SchemaShells.scala`. It adds one `case` to `withSchema`; this change edits `created`. Keep both. Its webhook create answers with `inferredSchema` absent and an empty list, which D1 leaves alone. Its SKILL.md edits are on other bullets. It also edits `StoredSchemaReadSiteSpec.scala`: recount the pinned `SchemaShells.scala` number after the merge instead of taking either side.
- After each merge: rerun `SchemaJsonStreamSpec`, `SourceConfigEditRoutesSpec`, the schema checks, and the frontend and helio-mcp seam tests.

## Migration Plan

No database migration. Rollback is a revert; D4 keeps the new web client working against the old backend.
