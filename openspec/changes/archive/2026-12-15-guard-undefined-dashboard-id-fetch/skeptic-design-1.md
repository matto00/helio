## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/undefined-dashboard-id-fetch/HEL-2135`.
- Read ticket.md, proposal.md, design.md, tasks.md, specs/dashboard-scoped-request-guard/spec.md, plus the lane
  constraints file. HEAD at review: 3db06dcd602856f6dc233d4072b6b7894797aa77. The change dir is still untracked (planning
  artifacts only).
- **AC coverage:**
  - AC1 (find the path, record the steps): D1 and task 1.2. The steps and the root cause go into design.md, and the
    request log is saved as evidence.
  - AC2 (no fetch without a real id): D2 (the caller is gated) with task 2.4, and the `fetchPanels` `condition` with task 2.3.
  - AC3 (a red test asserting no undefined request): task 1.2 runs the spec red and task 1.3 commits the raw output.
    The spec scenario asserts both `undefined/` and `null/`, as the driver brief asks.
  - Driver-brief scope: the sweep plus the shared builder plus the static check (D3/D4). "Escalate if not reproduced,
    no speculative fix" is D1 and the Risks section.
- **Design sweep against the tree:** a grep for `dashboards/${` in non-test `frontend/src` files found exactly the files
  in design.md's Context table: panelStatusService, panelService, insightService, outputHistoryService,
  provenanceService, shareTokenService, publicDashboardService (the 6 paths), dashboardFolderService, dashboardService
  (PATCH, DELETE, update, layout/repair, duplicate, export) and askService. The other hits are router `Link`/`navigate`
  paths, not API requests. No string-concatenated `"/api/dashboards/" + id` exists. The table matches ground truth.
- **D3 rejection semantics:** every listed service function is `async` (checked with grep of `export async function`).
  A throw from the builder therefore becomes a rejection, as the spec scenario requires.
- **No placeholders or contradictions:** no TODO or TBD. The proposal, design, spec and tasks agree. HEL-2144 is
  excluded consistently.

### Verdict: CONFIRM

The design can be implemented as written. The notes below are non-blocking. The second note is a hazard the executor
must handle at task 3.1.

### Non-blocking notes

1. design.md says askService has "the board ask route". It does not: `askPath` in
   `features/ask/services/askService.ts:55-61` builds only the panel route and `/api/outputs/${id}/ask`. Task 1.1's
   re-derived table should fix this.
2. **D4 hazard (handle at task 3.1).** `eslint.config.cjs:138` already documents this. A later config block that sets
   `no-restricted-syntax` for overlapping files REPLACES the HEL-2117/HEL-2132 root-relative `/api` selectors; it does
   not merge with them. So D4's fallback, "add an ESLint `no-restricted-syntax` rule", must add the new selector to the
   existing selector array (around line 150) or use a different mechanism. It must not add a new block.
   `scripts/check-api-url-guard.mjs` would go red on an override, so the mistake would be caught, but plan for it.
   Also add the new `/api/dashboards/${...}` must-report and builder-exempt cases to `check-api-url-guard.mjs`. That
   keeps the mutation proof as a lasting regression check, not a one-time run.
3. Nine non-test files carry `eslint-disable no-restricted-syntax` regions, `askService.ts:54-61` among them. A
   selector that lives under `no-restricted-syntax` is blind inside those regions. When askService moves to the
   builder, remove its disable region (the builder makes it unnecessary for the panel path), or narrow it to the
   `/api/outputs` line. Otherwise the spec's "static check fails on a bypass" has a hole in that file.
4. D4 matches only template literals. The current tree has no string-concatenated dashboard path. Concatenation is an
   accepted gap, and the static-check task record should say so.
5. The spec requires the dashboard's panels to be "fetched once its real id is known". The e2e should assert that
   positive request, not only the absence of undefined/null requests. Otherwise a gate that suppresses the fetch
   entirely would pass.
