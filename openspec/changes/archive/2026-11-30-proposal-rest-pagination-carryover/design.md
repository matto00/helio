## Context

See proposal.md (Why). The authoring paths that build a REST source config, and whether each drops `pagination` on main (e9969629a):

| Path | Where | Drops `pagination`? |
| --- | --- | --- |
| Direct source create (`POST /api/data-sources`, MCP `create_rest_data_source`) | `RestApiConfigPayload` | No (HEL-1013) |
| Inline pipeline REST root (`POST /api/pipelines`) | `RestApiConfigPayload` | No (HEL-1013) |
| Proposal inline REST root: decode | `PipelineProposalProtocol.proposalRestApiConfigFormat` (`jsonFormat11`) | **Yes** - unknown key silently ignored |
| Proposal apply (pipeline + combined) | `PipelineProposalService.resolveRestSource` via `ProposalRestApiConfig.toRestApiConfigPayload` | **Yes** |
| Proposal validate / root-schema analyze / dry run | `validateRestConfig`, `PipelineProposalAnalyze`, `PipelineRootDryRun.Spec.Rest` via `toRestApiConfigPayload` | **Yes** (never validated, never carried) |
| Assistant `propose_pipeline`/`propose_combined` | `AssistantToolExecutor` decodes `PipelineProposal`, re-serialises it, and checks `test_connection` exact-equality via `toRestApiConfigPayload` | **Yes** - field lost on decode; a paged verified config can never match |
| Assistant tool schema / proposal JSON Schema descriptions | `AssistantProposalToolSchemas`, `schemas/pipelines/pipeline-proposal.schema.json` | Not mentioned (model is never told it may send it) |
| Assistant `propose_patch_set` / refinement inline pipeline root | `PipelineProtocol.scala` `restConfig: Option[RestApiConfigPayload]`, `PatchSetPipelineResolvers` | No (typed `RestApiConfigPayload`); model not told about `pagination` there (out of scope) |
| helio-mcp `propose_pipeline`/`propose_combined` | `pipelineProposalSourceSchema.config: z.record(unknown)` | No - pass-through (the server dropped it) |
| helio-mcp `create_pipeline` inline root | `pipelinesHandlers.ts` | No (HEL-1013) |
| Frontend proposal review + apply | `resolvePipelineConnectorRef` spreads the config bag | No - pass-through |

So every dropping site is server-side and funnels through one type and one mapper. Clients do not change shape, so no client/server seam test is required; the end-to-end tests below start from the wire JSON a client sends.

## Goals / Non-Goals

**Goals:** carry `pagination` through every proposal path above; validate it with HEL-1013's rules; tell the model it exists.

**Non-Goals:** any change to paging semantics, limits or error text (HEL-1013 owner rulings stand); any helio-mcp or frontend code change (unless task 4.1 finds a dropping site, in which case it is reported in the PR); a migration (config is stored as JSON; V149 stays latest).

## Decisions

1. **Add `pagination: Option[JsValue] = None` to `ProposalRestApiConfig`, map it in `toRestApiConfigPayload`.** Same type as `RestApiConfigPayload.pagination`, so the value travels byte-for-byte and the existing `RestApiConfigPayload.validatePagination`/`toDomain` path does all parsing. Alternative (typed `RestPagination` on the proposal type) rejected: it would duplicate parsing and change error text versus direct create. `jsonFormat11` becomes `jsonFormat12` (spray supports up to 22).
2. **Validate at proposal validate and analyze time.** `validateRestConfig` additionally runs `RestApiConfigPayload.validatePagination(toRestApiConfigPayload(cfg))` and maps a `Left(msg)` to `ServiceError.BadRequest(s"$address.config: $msg")`, where `address` is the existing `PipelineService.rootAddress(idx)` (`roots[<i>]`) used by every other root error, so the message is direct create's text behind the root prefix (e.g. `roots[0].config: pagination.limit is required`). The combined proposal reuses the same path; if it adds its own outer prefix, the test asserts the actual full string. `PipelineProposalAnalyze`'s REST branch does not call `validateRestConfig` today and its bare-URL branch builds an `EphemeralRestConfig` that never sees `pagination`; it gains the same `validatePagination` check before branching, so analyze rejects a malformed `pagination` on both branches. Apply already re-validates through `SourceService.createRest`; validating earlier keeps "nothing created" true for a combined proposal and for multi-root proposals where an earlier root would otherwise be created first. A `null` pagination is treated as absent (same as direct create).
3. **Assistant exact-equality check now includes `pagination`, with `null` normalised to absent on both sides.** This is the intended meaning of "test this exact config" and fixes the case where a paged verified config never matched. `pagination: null` (Some(JsNull)) is normalised to `None` on the test_connection side and the proposal side before comparing, matching Decision 2's null-as-absent rule. Consequence: a config tested without `pagination` and proposed with it is (correctly) unverified, and this is tested and mutation-proven; the tool description says to test the exact config including `pagination`.
4. **Root-schema dry run stays single-request.** Carrying `pagination` into `PipelineProposalAnalyze`/`PipelineRootDryRun` must not make them page (HEL-1013 spec: root-schema dry run issues exactly one request). A test asserts one request against a paged stub with `pagination` set; if the code path would page, it must be forced single-request there.
5. **Descriptions only in schemas.** `pipeline-proposal.schema.json`'s `config` stays an opaque object (`check-schema-drift.mjs` compares property names only); its stale `rest_api -> {url, method?, auth?, headers?}` text is corrected to the connectorId/url/newConnector shape, and it (and the assistant tool schema descriptions for `propose_pipeline`/`propose_combined` roots and `test_connection`) gains `pagination?` with a pointer to the REST source schema's `RestPagination`.

6. **Test harness.** Both end-to-end legs run in one new embedded-Postgres spec modelled on `RestPaginatedRunSpec` (local Pekko stub, real `RestApiConnectorDriver`, no `fetchOverride`), through the real `PipelineProposalService` / `CombinedProposalService` apply and a real `PipelineRunService` run. The stub serves `page` style: pages 1 and 2 of 2 rows, page 3 empty, so a `pageSize: 2` run makes exactly 3 requests and returns 4 rows. Apply's own schema fetches hit the same stub, so the request log is cleared after apply and the run's requests are counted alone. The assistant leg takes the proposal JSON the real `AssistantToolExecutor` emits from its `propose_pipeline`/`propose_combined` tool result (not hand-written) and applies that. `AssistantToolExecutorSpec` (mock-based) keeps only the verified-check assertions.

## Risks / Trade-offs

- [The assistant tool-schema description is pinned by `AssistantProposalToolSchemasSpec` / examples decode tests] → update the pinned text in the same change; run the full spec files.
- [Description edits mention the word "credential"] → none planned; `CredentialSurfaceEnumerationSpec` only greps helio-mcp/src, which this change does not touch.
- [A stored proposal (conversation history) authored before this change replays without `pagination`] → unchanged behaviour by the no-config rule; nothing to migrate.

## Migration Plan

None. Rollback is a revert; sources already stored with `pagination` keep paging (HEL-1013 path).
