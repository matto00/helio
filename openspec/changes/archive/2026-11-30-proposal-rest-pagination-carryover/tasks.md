## Standing Constraints

## 1. Red first (commit before any implementation)

Fixture for every run assertion (design Decision 6): a local stub serving `page` style, pages 1 and 2 of 2 rows each and an empty page 3; proposal root `pagination: {"style":"page","pageSize":2}`. Expected run: exactly 3 requests (pages 1, 2, 3), 4 rows in page order. The stub's request log is cleared after apply so only the run's requests are counted.

- [x] 1.1 Protocol round-trip test (extend `ProposalRestApiConfigSpec`): decoding an inline `rest_api` root with `pagination` and mapping through `toRestApiConfigPayload` keeps the identical `pagination` JsValue; re-serialising a `PipelineProposalSource` keeps it. Verify: red on main.
- [x] 1.2 Proposal-authored end-to-end (new embedded-Postgres spec, design Decision 6): apply a pipeline proposal and, separately, a combined proposal with the paged root through the real services; assert the stored source config's `pagination` equals the sent object; clear the log; a real `PipelineRunService` run makes exactly 3 requests and returns the 4 rows in order. Verify: red on main (no stored `pagination`; the run makes 1 request).
- [x] 1.3 Assistant-authored end-to-end, two parts:
  - (a) In `AssistantToolExecutorSpec`: `test_connection` with the paged config, then `propose_pipeline` and `propose_combined` with the exact same config are accepted as verified, and the emitted proposal JSON carries `pagination`. Negative case: `test_connection` without `pagination`, then propose with it, is refused as unverified. `pagination: null` on the tested side and absent on the proposed side is verified.
  - (b) In the 1.2 spec: drive the real `AssistantToolExecutor` (stub everything except proposal parse/verify/emit as needed) to produce the `propose_pipeline` tool result, take the emitted proposal JSON from it, apply it through the real `PipelineProposalService`, assert the stored `pagination`, clear the log, run, assert exactly 3 requests and 4 rows.
  Verify: (a) positive and (b) red on main.
- [x] 1.4 Validation: proposal validate, analyze (both the `connectorId` and the bare-`url` branch) and apply with `pagination: {"style":"offset"}` answer `400` with exactly `roots[0].config: pagination.limit is required`, and with `maxRequests: 101` exactly `roots[0].config: pagination.maxRequests must be an integer from 1 to 100` (use the actual full string if the combined path adds an outer prefix, and record it). Assert nothing was created (no source, connector, pipeline rows). Verify: red on main.
- [x] 1.5 Guards (expected green on main and after; labelled as guards): (i) a no-`pagination` proposal root stores no `pagination` and a run against the same paged stub makes exactly 1 request; (ii) proposal analyze and validate root-schema dry run with `pagination` set make exactly 1 request against the paged stub.
- [x] 1.6 Run the full spec files, save output as `.txt` under the change's `evidence/`, and commit the red run before any implementation code.

## 2. Implementation

- [x] 2.1 Add `pagination: Option[JsValue] = None` to `ProposalRestApiConfig`, switch its format to `jsonFormat12`, map it in `toRestApiConfigPayload`. Verify: 1.1, 1.2, 1.3 green.
- [x] 2.2 Validate `pagination` in `PipelineProposalService.validateRestConfig` and in `PipelineProposalAnalyze`'s REST branch before the connectorId/url split, via `RestApiConfigPayload.validatePagination`, message `s"$address.config: $msg"`. Verify: 1.4 green.
- [x] 2.3 Normalise `pagination: null` to absent on both sides of the assistant verified-config equality (design Decision 3). Verify: 1.3(a) null case green.
- [x] 2.4 Confirm the root-schema dry run stays single-request with `pagination` set (design Decision 4). Verify: 1.5 green.
- [x] 2.5 Update descriptions: `AssistantProposalToolSchemas` (proposal root config and `test_connection` config mention `pagination?`, and that the exact tested config must include it) and `schemas/pipelines/pipeline-proposal.schema.json`'s `config` description (also correct its stale `rest_api` shape); update any pinned description tests. Verify: `AssistantProposalToolSchemasSpec` full file green; schema-drift check green.

## 3. Mutation proof (all mandatory; record each red run as `.txt` evidence, then restore)

- [x] 3.1 (a) `toRestApiConfigPayload` drops `pagination` -> 1.2 proposal leg AND 1.3(b) assistant leg go red.
- [x] 3.2 (b) the JSON format ignores `pagination` -> 1.1 goes red.
- [x] 3.3 (c) `validateRestConfig` skips pagination validation -> 1.4 validate/apply go red; (c') analyze skips it -> 1.4 analyze goes red.
- [x] 3.4 (d) `requireVerifiedInlineRoot` compares with `pagination` stripped from both sides -> 1.3(a) negative case goes red.
- [x] 3.5 (e) guard 1.5(ii): route the proposal root-schema dry run's fetch through the paged path -> 1.5(ii) goes red.
- [x] 3.6 (f) guard 1.5(i): default a `pagination` in the mapper when absent -> 1.5(i) goes red.

## 4. Clients and full verification

- [x] 4.1 Confirm helio-mcp (`pipelineProposal.ts`, `proposalHandlers.ts`) and frontend (`unresolvedConnectorRefs.ts`, proposal apply services) pass `config.pagination` through unchanged; record file/line evidence in the PR. No code change expected; if one is needed, both sides change and a seam test is added.
- [x] 4.2 Run the full touched backend spec files (`ProposalRestApiConfigSpec`, the new spec, `AssistantToolExecutorSpec`, `AssistantProposalToolSchemasSpec`, `PipelineProposalServiceRestConfigSpec`, `CombinedProposalServiceValidateSpec`, `ProposalDryRunParitySpec`, `ProposalDryRunRestSchemaSpec`, `RestPaginatedRunSpec`) plus lint/format/schema-drift via the pre-commit hook. Verify: all green.
