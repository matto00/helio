## Why

HEL-1900 fixed `pagination` being dropped on proposal-authored REST sources, but two of the fixed paths have no
test: a proposal root that references an existing Connector by `connectorId`, and the web client's
`resolvePipelineConnectorRef` (which rewrites a `newConnector` root into a `connectorId` root). A regression on
either would ship silently.

## What Changes

- Backend test: a `connectorId`-root leg in `ProposalRestPaginationCarryoverSpec` (stored `pagination` equals what
  was sent; a real run pages through the local stub).
- Frontend test: `resolvePipelineConnectorRef` keeps `config.pagination` when resolving a `newConnector` root.
- Both are guard tests, each proven failable by a recorded mutation that drops the field.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only; no behavior changes (`skip_specs: true`).

## Impact

- `backend/src/test/scala/com/helio/services/pipelines/ProposalRestPaginationCarryoverSpec.scala`
- `frontend/src/features/proposals/utils/unresolvedConnectorRefs.test.ts`
- No production code, schema, migration or API change.

## Non-goals

- Splitting `PipelineProposalService.scala` or `AssistantToolExecutorSpec.scala` (owner ruling).
- Fixing any defect a new test exposes (that is scope; escalate instead).
