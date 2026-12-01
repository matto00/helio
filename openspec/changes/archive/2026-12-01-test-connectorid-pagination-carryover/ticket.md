# HEL-1906: Test REST pagination carry-over for connectorId proposal roots and the client newConnector resolution

## Description

origin_kind: followup
origin_ticket: HEL-1900

HEL-1900 made proposal-authored REST sources keep their `pagination` config. Two paths it fixed have no test of
their own:

1. **A `connectorId` proposal root.** It goes through the same mapper as a bare-url root, but only bare-url roots
   have a paged-run test (`ProposalRestPaginationCarryoverSpec`). Add a leg for a `connectorId` root that checks the
   stored `pagination` and runs a multi-page fetch.
2. **The web client's `newConnector` resolution.** That `pagination` survives `resolvePipelineConnectorRef` is today
   checked only by reading `unresolvedConnectorRefs.ts`. Add a frontend unit test.

Each test must be red against a mutation that drops the field.

## Acceptance Criteria

- `ProposalRestPaginationCarryoverSpec` has a leg for a pipeline proposal whose REST root references an existing
  Connector by `connectorId` with a `pagination` config: the stored source config's `pagination` equals what was
  sent, and a later real run fetches every page from the local page-style stub (multiple requests, all rows).
- `unresolvedConnectorRefs.test.ts` has a test that `resolvePipelineConnectorRef` (resolving a `newConnector` root)
  keeps the root's `config.pagination` unchanged.
- Each new test is a GUARD test (production code already behaves correctly): each is labelled as such and is shown
  red against a recorded mutation that drops `pagination` on its path, then green with the mutation reverted.
- No production code change. A test that exposes a real defect stops the run with an escalation.

## Agent notes

- Spec to extend: `ProposalRestPaginationCarryoverSpec` (embedded Postgres, local page-style stub; legs proposal /
  combined / assistant propose_pipeline / propose_combined).
- Frontend: `unresolvedConnectorRefs.ts`, `resolvePipelineConnectorRef`.
- Owner ruled not to split `PipelineProposalService.scala` / `AssistantToolExecutorSpec.scala` here.
