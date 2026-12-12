## Standing Constraints

## 1. Red first

- [x] 1.1 Write the failing specs/tests of group 5 first; record the red run as .txt evidence and commit it

### Backend

## 2. Backend

- [x] 2.1 DashboardService: one appearance check (PATCH decode + DashboardCanvasUploadGuard) usable before a write (D1)
- [x] 2.2 DashboardProposal protocol + dashboard-proposal.schema.json: optional `appearance` $ref (both colours required)
- [x] 2.3 DashboardProposalService.validate runs the check; apply persists appearance via update, rollback on failure
- [x] 2.4 CombinedProposalService runs the appearance check before its pipeline phase writes anything
- [x] 2.5 AssistantProposalDashboardSchemas.DashboardProposalSchema gains `appearance` (D2a, drift parity)
- [x] 2.6 Patch-set paths: confirm all three kinds apply/undo/refuse; fix only a proven gap (D5)

### helio-mcp

## 3. helio-mcp

- [x] 3.1 Shared canvas zod schema module mirroring $defs/canvas, never stricter than the server (D3, D6)
- [x] 3.2 update_dashboard: `appearance.canvas` (object | null | absent = keep) + paged list-record keep-read, fail closed
- [x] 3.3 update_dashboard description states set/clear/keep and the race
- [x] 3.4 Proposal/combined zod + proposeDashboardHandler, api.applyProposal, applyCombinedProposalHandler, apiTypes

### Frontend

## 4. Frontend

- [x] 4.1 types/proposal.ts gains optional `appearance`; dashboard + combined review accept forward it unchanged (D2b)
- [x] 4.2 Review shows one plain line "Includes a custom background" when present

### Tests

## 5. Tests

- [x] 5.1 Backend route specs: validate/apply-proposal for gradient, texture, own image; foreign + missing upload 400, nothing created
- [x] 5.2 Backend: malformed canvas or missing colour 400 naming the field; proposal without appearance unchanged
- [x] 5.3 Backend: combined proposal with a foreign image refuses before the pipeline is created
- [x] 5.4 Backend: assistant propose_dashboard with a foreign image is refused by the same validate
- [x] 5.5 Backend: patch-set preview/apply/undo end to end for each kind, foreign image refuses the set
- [x] 5.6 helio-mcp: set/clear/keep; keep found on page 2; not found sends no PATCH and errors; name-only no appearance
- [x] 5.7 helio-mcp seam test over shared-test-fixtures/dashboard-background/ + negative rows (uppercase stops accepted)
- [x] 5.8 Frontend jest: review accept forwards `appearance` byte-equal; no key when absent (dashboard + combined)
- [x] 5.9 Live probe: helio-mcp handler from source vs lane backend, foreign upload refused, colour-only keeps canvas
- [x] 5.10 Mutations: drop the guard call in proposal validate; drop the keep-read; drop review forwarding; each red
- [x] 5.11 Full gates: backend shards, helio-mcp tests, frontend jest/lint/typecheck, check-schema-drift (assistant parity)
- [x] 5.12 No file created or grown past ~400 lines
