## Context

`ProposalRestPaginationCarryoverSpec` (HEL-1900) boots embedded Postgres, a local page-style HTTP stub at
`/pages` (counted in `log`), and real `PipelineProposalService`/`PipelineRunService`. Every existing leg builds a
bare-url root (`rootJson` → `config.url`). `ProposalRestApiConfig` carries `connectorId`, `endpoint` and
`pagination`; `validateRestConfig` requires exactly one of `connectorId`/`url`/`newConnector` and runs
`paginationProblem` either way. `PipelineProposalRollbackConnectorSpec` already creates an explicit Connector with
`connectorRepo.create(...)` and applies a `connectorId` + `endpoint` root — the precedent for the new leg.

Client: `resolvePipelineConnectorRef` strips `newConnector`/`url` from the root config by rest-spread and sets
`connectorId`; every other key, including `pagination`, survives only because of that spread.

## Goals / Non-Goals

Goals: one backend leg and one frontend test, each a guard test proven failable by mutation.
Non-goals: production changes; restructuring the spec's existing legs; splitting large files (owner ruling).

## Decisions

1. **Backend leg shape.** Create a REST Connector for the spec owner whose base URL is the stub
   (`http://localhost:$port`), then apply a pipeline proposal whose root is
   `{"connectorId": <id>, "endpoint": "/pages", "method": "GET", "pagination": <paging>}`, and reuse
   `assertPagedEndToEnd` (stored `pagination` equals sent; apply rows 1..4; a separate real run makes 3 requests and
   returns 4 rows). Reusing the helper keeps the assertion identical to the bare-url legs. Alternative (a hand-rolled
   assertion) rejected: it would drift from the other legs. The executor confirms the Connector repository/create
   signature and the stub's response shape from the live files rather than this note.
2. **Frontend test.** In the existing `describe("resolvePipelineConnectorRef")`, resolve a `newConnector` root whose
   config also carries `pagination: {style: "page", pageSize: 2}` (a non-trivial nested object) and assert
   `config.pagination` deep-equals the input and `newConnector` is gone. Assert on value, not reference, so a mutation
   that rebuilds the config without `pagination` goes red.
3. **Mutations (C12).** Backend: prefer the narrowest branch-specific spot (design-gate note):
   `SourceService.validateRestCreate`'s `case (Some(_), None)` branch, `RestCreatePlan(restConfig.copy(pagination =
   None), ...)`; record which legs go red (the new leg must be among them). Frontend: add `pagination` to the destructured
   names stripped in `resolvePipelineConnectorRef`. Each mutation run (diff, red output, green re-run) is recorded to a committed
   `.txt` in the change dir — `mutation-backend-connectorid.txt` and `mutation-frontend-resolve.txt` — then the
   mutation is reverted and never committed; the final diff has no production change (verified by `git diff --stat` against base).
4. **Labelling.** Each new test's name or adjacent comment states it is a guard test (HEL-1906) for HEL-1900 behavior.

## Risks / Trade-offs

- [The `connectorId` path has a real defect] → stop and escalate; do not fix (scope).
- [Mutation lands in a shared mapper so the new leg is not uniquely red] → acceptable; the evidence records which
  legs went red. The new leg must be among them.
- [Shared dev DB] → the spec uses embedded Postgres; jest test is pure. No lane DB needed for these gates, but any
  commit-hook run that touches a DB uses the lane DB per C14.

## Planner Notes

- Self-approved: test-only, `skip_specs: true`, no new dependency.
