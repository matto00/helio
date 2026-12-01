## Standing Constraints

## 1. Tests (red first)

- [x] 1.1 Extend `InsightRefreshGrantRecheckSpec` race cases to assert the 404/403 `Left` answers (design D5); run the
  full spec file on the lane DB, record and commit the red run as `.txt` evidence before any production edit
- [x] 1.2 Add the in-flight-release, failed-re-check and (if reachable) route-level race cases; confirm they are red

### Backend

- [x] 2.1 Restructure the requester path in `InsightRenderService` so `refresh` answers from the render-start check
  (design D2, D3); verify the full `InsightRefreshGrantRecheckSpec` file is green
- [x] 2.2 Run every insight spec file (`backend/src/test/scala/com/helio/services/insights/*`, insight route specs) and
  confirm green
- [x] 2.3 Update `schemas/outputs/output-insight-refresh-response.schema.json` description and the CLAUDE.md endpoint
  text (design D4); verify schema-drift and format checks pass

### Tests

- [x] 3.1 Run the four mutations in design D5, each red against the new tests; record transcripts under
  `.concertino/runs/HEL-1897/evidence/mutations/`
- [x] 3.2 Run the frontend insight refresh tests (`npm --prefix frontend test -- --testPathPatterns=insight`) to confirm
  the client is unaffected
