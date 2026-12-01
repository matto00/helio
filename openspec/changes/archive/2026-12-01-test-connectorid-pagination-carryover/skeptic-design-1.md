## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD c6dd7d03d51b748e946a9b2957be1ab3cacb36a8 (the planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- **Cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/test-connectorid-pagination-carryover/HEL-1906`.
- **AC coverage.** Every AC in ticket.md maps to a task. AC1 maps to 1.1 and 1.2, AC2 to 2.1 and 2.2, AC3 (guard label plus mutation red/green) to design D3/D4 and the tasks' mutation steps, and AC4 (no production change) to 3.1. Nothing is planned beyond the ticket.
- **Backend claims, checked against the source:**
  - `ProposalRestPaginationCarryoverSpec.scala` (304 lines) exists. It has the page-style stub (`handle`: pages 1 and 2 return 2 rows each, page 3 returns `[]`, and every request is logged), `paging = {"style":"page","pageSize":2}` and `assertPagedEndToEnd` (stored pagination, apply rows 1..4, a later run with 3 requests and 4 rows). Every paged leg uses a bare-url `rootJson`. The only `connectorId` coverage is the malformed-pagination analyze leg, which uses a fake id and never runs. So the gap the ticket describes is real.
  - `ProposalRestApiConfig.toRestApiConfigPayload` (PipelineProposalProtocol.scala:89-103) carries `pagination` for every root shape. `resolveRestSource` (PipelineProposalService.scala ~470) uses it for both connectorId and url roots.
  - After that point the two paths split. In `SourceService.validateRestCreate` (SourceService.scala:125-178), a `(Some(_), None)` connectorId root goes through `RestApiConfigPayload.toDomain`, which carries pagination at DataSourceProtocol.scala:591-602. A `(None, Some(url))` root builds `RestApiConfig` inline with `pagination = pagination` (line 175). This means the connectorId branch is real, separate code that the existing legs do not exercise. A leg for it is worth adding.
  - The precedent is real. `PipelineProposalRollbackConnectorSpec.scala:158-159` creates an explicit Connector with `connectorRepo.create(user.id, name, DataSourceKind.RestApi, baseUrl, ConnectorAuthShape.encode(ConnectorAuthShape(authType = "none")), "", credName)` and applies a `connectorId` + `endpoint` root. `ConnectorRepository.create`'s signature (line 60) matches.
  - The spec's `isBlocked` exempts host `localhost`, so a Connector whose base URL is `http://localhost:$port` reaches the stub.
- **Frontend claims, checked against the source:**
  - `resolvePipelineConnectorRef` (unresolvedConnectorRefs.ts) does `const { newConnector: _newConnector, url: _url, ...restConfig } = root.config ?? {}` and then `{ ...restConfig, connectorId }`. `pagination` survives only through the spread, as the design says. The planned mutation (add `pagination: _pagination` to the destructure) removes it from the result.
  - `unresolvedConnectorRefs.test.ts` already has `describe("resolvePipelineConnectorRef")` (line 119). `grep pagination` finds no hits in that file, so this coverage does not exist yet.
- **Placeholders and contradictions:** there are no TODO/TBD entries. Proposal, design and tasks agree with each other. `skip_specs: true` fits a test-only change because no contract changes.

### Verdict: CONFIRM

### Non-blocking notes

1. **Pick the narrowest backend mutation that exists.** The design says "e.g. set it to `None` when building the created source's config for a `connectorId` root", and its risks section accepts a mutation in a shared mapper. A branch-specific spot does exist: in `SourceService.validateRestCreate`'s `case (Some(_), None)` branch, change `RestCreatePlan(restConfig, ...)` to `RestCreatePlan(restConfig.copy(pagination = None), ...)`. That should turn red only the new leg (and possibly the malformed-pagination analyze leg, depending on the path). That is the strongest proof that the leg guards the connectorId path specifically. Prefer it over mutating `toRestApiConfigPayload`, which turns every paged leg red and proves less. Record which legs went red either way.
2. **Hoisting `connectorRepo`.** In the spec it is a local `val` inside `beforeAll`. The new leg needs it, or an equivalent, as a field. That changes the shared fixture and is within scope.
3. **Name the evidence files.** The design says only "a committed `.txt`". Name each one (for example in the change dir, `mutation-backend-connectorid.txt` / `mutation-frontend-resolve.txt`) so the final gate can find them. Each should contain the mutation diff, the red output and the green re-run.
4. **Mutation commit hygiene.** Never commit the mutation itself. Task 3.1's `git diff --stat` check against the live-resolved base should show zero `main/` or `frontend/src/**/*.ts` non-test paths.
