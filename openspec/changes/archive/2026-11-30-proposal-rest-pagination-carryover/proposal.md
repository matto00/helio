## Why

HEL-1013 taught REST sources to follow pagination, but the proposal authoring path (apply-proposal, combined proposal, and the workspace assistant's `propose_pipeline`/`propose_combined` tools) decodes an inline REST root into `ProposalRestApiConfig`, which has no `pagination` field, and maps it to the source create payload without one. A paged API authored by a proposal or by the assistant is therefore silently limited to its first page, the exact failure HEL-1013 closed for direct source creation.

## What Changes

- The proposal-side REST config carries an optional `pagination` object, unchanged, onto the created source's stored config (apply-proposal, combined-proposal apply, and the proposal the assistant emits).
- A malformed `pagination` on an inline proposal REST root is rejected with `400` at proposal validate, analyze and apply time, before anything is created. The rules are direct REST source create's; the message is direct create's message (for example `pagination.limit is required`) prefixed with the root's address, `roots[<i>].config: `, matching every other proposal root error.
- The assistant's "test_connection before finalizing" exact-equality check compares the full config including `pagination`, so a paged config the assistant verified is recognised as verified when proposed.
- The assistant tool descriptions and `schemas/pipelines/pipeline-proposal.schema.json` describe `pagination` as part of an inline `rest_api` root's config.
- No proposal or source without `pagination` changes behaviour. No migration.

## Capabilities

### New Capabilities

### Modified Capabilities
- `rest-source-pagination`: the agent-surface requirement is extended so proposal-authored and assistant-authored inline REST roots keep `pagination` end to end and reject a malformed one.

## Impact

- Backend: `PipelineProposalProtocol.scala` (`ProposalRestApiConfig`, its JSON format, `toRestApiConfigPayload`), `PipelineProposalService.validateRestConfig`, `AssistantProposalToolSchemas.scala` (descriptions only). `AssistantToolExecutor` and `PipelineProposalAnalyze` pick the field up through `toRestApiConfigPayload`.
- Contract: `schemas/pipelines/pipeline-proposal.schema.json` (description of the opaque `config`).
- Clients: helio-mcp and the frontend already pass the proposal `config` bag through untouched; no client shape change expected (verified in tasks).
